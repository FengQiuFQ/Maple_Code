package io.github.mangi.eta.agent.approval

import java.util.Locale

/**
 * 确认规则的纯函数核心：给定一次动作、用户设置与本轮已有的同意，判断直接做、先问还是交还用户。
 *
 * 判断顺序固定：
 * 0. 完全访问权限：除第 2 条的交还外一律直接做，不再询问。
 * 1. Android Shell 每条都问，只有“本轮允许”能让本轮剩下的命令不再问；确认方式与始终允许都不适用。
 * 2. 手机动作先过硬规则（系统设置与权限页、密码和验证码、Maple_Code 自身）和“不碰”名单，命中即交还用户。
 * 3. 定时任务在任务里预先开放了能力，普通确认不再询问。
 * 4. 应用规则“每一步都确认”优先于始终允许与确认方式。
 * 5. 始终允许名单、确认方式依次生效。
 */
internal object ApprovalPolicy {

    const val TASK_KEY = "task"
    const val SHELL_KEY = "shell"

    fun evaluate(
        action: ApprovalAction,
        settings: ApprovalSettings,
        grants: RoundGrants,
        selfPackage: String,
    ): ApprovalVerdict = when (action.category) {
        ApprovalCategory.ANDROID_SHELL ->
            if (settings.fullAccess || grants.has(SHELL_KEY)) ApprovalVerdict.Allow
            else ApprovalVerdict.Ask(ApprovalReason.SHELL_COMMAND, roundKey = SHELL_KEY)
        ApprovalCategory.PHONE -> evaluatePhone(action, settings, grants, selfPackage)
        ApprovalCategory.FILE_WRITE,
        ApprovalCategory.TERMINAL,
        ApprovalCategory.MCP ->
            if (settings.fullAccess) ApprovalVerdict.Allow else evaluateGeneral(action, settings, grants)
    }

    private fun evaluateGeneral(
        action: ApprovalAction,
        settings: ApprovalSettings,
        grants: RoundGrants,
    ): ApprovalVerdict {
        val enabled = when (action.category) {
            ApprovalCategory.FILE_WRITE -> settings.confirmFileChanges
            ApprovalCategory.TERMINAL -> settings.confirmTerminal
            ApprovalCategory.MCP -> settings.confirmMcp
            else -> true
        }
        if (!enabled || action.scheduled) return ApprovalVerdict.Allow
        val reason = when (action.category) {
            ApprovalCategory.FILE_WRITE -> ApprovalReason.FILE_CHANGE
            ApprovalCategory.TERMINAL -> ApprovalReason.TERMINAL_COMMAND
            else -> ApprovalReason.MCP_CALL
        }
        return when (settings.mode) {
            ApprovalMode.NEVER_ASK -> ApprovalVerdict.Allow
            ApprovalMode.NO_CONFIRM_THIS_TASK ->
                if (grants.has(TASK_KEY)) ApprovalVerdict.Allow
                else ApprovalVerdict.Ask(reason, roundKey = TASK_KEY, onAnyAllowKeys = setOf(TASK_KEY))
            ApprovalMode.ASK_EACH_TIME -> {
                val key = "category:${action.category.name.lowercase(Locale.ROOT)}"
                if (grants.has(key)) ApprovalVerdict.Allow else ApprovalVerdict.Ask(reason, roundKey = key)
            }
        }
    }

    private fun evaluatePhone(
        action: ApprovalAction,
        settings: ApprovalSettings,
        grants: RoundGrants,
        selfPackage: String,
    ): ApprovalVerdict {
        val kind = action.phoneKind ?: PhoneActionKind.TAP
        val pkg = action.targetPackage?.takeIf(String::isNotBlank)
        handBackReason(kind, pkg, action.secretField, settings, selfPackage)?.let { return ApprovalVerdict.HandBack(it) }
        if (!kind.mutates || action.scheduled || settings.fullAccess) return ApprovalVerdict.Allow
        val pkgKey = pkg ?: UNKNOWN_PACKAGE
        val rule = pkg?.let { effectiveRule(it, settings) } ?: AppRule.NORMAL
        if (rule == AppRule.CONFIRM_EVERY_STEP) {
            val key = "phone:$pkgKey:every"
            return if (grants.has(key)) {
                ApprovalVerdict.Allow
            } else {
                ApprovalVerdict.Ask(ApprovalReason.EVERY_STEP_APP, roundKey = key, onAnyAllowKeys = setOf(appKey(pkgKey)))
            }
        }
        if (pkg != null && settings.alwaysAllowEnabled && pkg in settings.alwaysAllow) return ApprovalVerdict.Allow
        return when (settings.mode) {
            ApprovalMode.NEVER_ASK -> ApprovalVerdict.Allow
            ApprovalMode.NO_CONFIRM_THIS_TASK ->
                if (grants.has(TASK_KEY)) ApprovalVerdict.Allow
                else ApprovalVerdict.Ask(
                    ApprovalReason.FIRST_IN_TASK,
                    roundKey = TASK_KEY,
                    onAnyAllowKeys = setOf(TASK_KEY, appKey(pkgKey)),
                )
            ApprovalMode.ASK_EACH_TIME -> askEachTime(kind, pkgKey, action.sensitiveStep, grants)
        }
    }

    private fun askEachTime(
        kind: PhoneActionKind,
        pkgKey: String,
        sensitiveStep: Boolean,
        grants: RoundGrants,
    ): ApprovalVerdict {
        val enteredKey = appKey(pkgKey)
        val roundAppKey = "phone:$pkgKey:round"
        if (grants.has(roundAppKey)) {
            // 本轮已允许这个应用的同类动作：普通步骤与关键步骤都不再问。
            return ApprovalVerdict.Allow
        }
        if (!grants.has(enteredKey)) {
            return ApprovalVerdict.Ask(ApprovalReason.NEW_APP, roundKey = roundAppKey, onAnyAllowKeys = setOf(enteredKey))
        }
        if (sensitiveStep && kind != PhoneActionKind.OPEN_APP) {
            val key = "phone:$pkgKey:sensitive"
            return if (grants.has(key)) ApprovalVerdict.Allow
            else ApprovalVerdict.Ask(ApprovalReason.SENSITIVE_STEP, roundKey = key)
        }
        return ApprovalVerdict.Allow
    }

    /** 硬规则与“不碰”名单；返回 null 表示不交还。 */
    internal fun handBackReason(
        kind: PhoneActionKind,
        pkg: String?,
        secretField: Boolean,
        settings: ApprovalSettings,
        selfPackage: String,
    ): HandbackReason? {
        val lifted = settings.lifted
        if (kind == PhoneActionKind.SYSTEM_PANEL && LiftableRestriction.SYSTEM_SETTINGS !in lifted) {
            return HandbackReason.SYSTEM_SETTINGS
        }
        if (pkg != null && effectiveRule(pkg, settings) == AppRule.DONT_TOUCH && pkg != selfPackage) {
            return HandbackReason.DONT_TOUCH_APP
        }
        val operates = kind == PhoneActionKind.TAP || kind == PhoneActionKind.INPUT ||
            kind == PhoneActionKind.KEY || kind == PhoneActionKind.SCROLL
        if (operates && pkg == selfPackage && LiftableRestriction.MAPLE_CODE !in lifted) {
            return HandbackReason.MAPLE_CODE
        }
        if (operates && pkg != null && isSystemSurface(pkg) && LiftableRestriction.SYSTEM_SETTINGS !in lifted) {
            return HandbackReason.SYSTEM_SETTINGS
        }
        if (kind == PhoneActionKind.INPUT && secretField && LiftableRestriction.SECRETS !in lifted) {
            return HandbackReason.SECRETS
        }
        return null
    }

    fun effectiveRule(pkg: String, settings: ApprovalSettings): AppRule =
        settings.appRules[pkg] ?: defaultRule(pkg)

    fun defaultRule(pkg: String): AppRule = when {
        pkg in DONT_TOUCH_DEFAULTS -> AppRule.DONT_TOUCH
        pkg in EVERY_STEP_DEFAULTS -> AppRule.CONFIRM_EVERY_STEP
        else -> AppRule.NORMAL
    }

    /** 系统设置、权限页、安装器、安全中心与系统界面。 */
    fun isSystemSurface(pkg: String): Boolean = pkg in SYSTEM_SURFACES

    /** 按下后不可撤回的一步：发送、发布、删除、付款、转账、下单。只看控件自己的文字与说明。 */
    fun isSensitiveLabel(label: String): Boolean {
        val normalized = label.trim().lowercase(Locale.ROOT)
        if (normalized.isBlank() || normalized.length > 24) return false
        return SENSITIVE_LABELS.any { keyword -> normalized.contains(keyword) }
    }

    private fun appKey(pkgKey: String) = "phone:$pkgKey:entered"

    private const val UNKNOWN_PACKAGE = "?"

    /** 支付、银行、券商类应用默认“不碰”。 */
    val DONT_TOUCH_DEFAULTS: Set<String> = setOf(
        "com.eg.android.AlipayGphone",
        "com.unionpay",
        "com.chinamworld.main",
        "com.chinamworld.bocmbci",
        "com.icbc",
        "com.android.bankabc",
        "cmb.pb",
        "com.bankcomm.Bankcomm",
        "com.ecitic.bank.mobile",
        "cn.com.spdb.mobilebank.per",
        "com.pingan.paces.ccms",
        "com.cib.cibmb",
        "com.mybank.android.phone",
        "com.webank.wemoney",
        "com.paypal.android.p2pmobile",
        "com.venmo",
        "com.squareup.cash",
        "com.google.android.apps.walletnfcrel",
        "com.samsung.android.spay",
        "com.hexin.plat.android",
        "com.eastmoney.android.berlin",
        "cn.futu.trader",
        "com.tigerbrokers.stock",
        "org.dayup.stocks",
        "com.robinhood.android",
        "com.schwab.mobile",
        "com.etrade.mobilepro.activity",
        "com.fidelity.android",
        "com.lphtsccft",
    )

    /** 聊天类应用默认“每一步都确认”。 */
    val EVERY_STEP_DEFAULTS: Set<String> = setOf(
        "com.tencent.mm",
        "com.tencent.mobileqq",
        "com.tencent.tim",
        "com.tencent.wework",
        "com.alibaba.android.rimet",
        "com.ss.android.lark",
        "org.telegram.messenger",
        "com.whatsapp",
        "com.facebook.orca",
        "jp.naver.line.android",
        "com.discord",
        "com.Slack",
        "org.thoughtcrime.securesms",
        "com.viber.voip",
        "com.kakao.talk",
        "com.google.android.apps.messaging",
        "com.android.mms",
        "com.samsung.android.messaging",
    )

    val SYSTEM_SURFACES: Set<String> = setOf(
        "com.android.settings",
        "com.android.systemui",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.miui.securitycenter",
        "com.miui.securitycore",
        "com.coloros.safecenter",
        "com.oplus.safecenter",
        "com.coloros.securitypermission",
        "com.oplus.securitypermission",
        "com.huawei.systemmanager",
        "com.hihonor.systemmanager",
        "com.iqoo.secure",
        "com.vivo.permissionmanager",
        "com.samsung.android.lool",
        "com.samsung.android.sm",
    )

    private val SENSITIVE_LABELS = listOf(
        "发送", "發送", "发布", "發佈", "发表", "發表", "提交订单", "提交訂單", "支付", "付款", "转账", "轉帳",
        "购买", "購買", "下单", "下單", "删除", "刪除", "移除", "清空", "卸载", "解除安裝", "注销", "註銷",
        "send", "post", "publish", "pay", "purchase", "buy", "checkout", "transfer", "delete", "remove", "uninstall",
    )
}
