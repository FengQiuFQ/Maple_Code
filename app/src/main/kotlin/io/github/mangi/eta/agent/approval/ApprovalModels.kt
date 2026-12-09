package io.github.mangi.eta.agent.approval

/** 需要确认的动作属于哪一类；界面按类显示标题，策略按类决定是否询问。 */
internal enum class ApprovalCategory { PHONE, ANDROID_SHELL, FILE_WRITE, TERMINAL, MCP }

/** 用户选择的确认方式。 */
internal enum class ApprovalMode(val wire: String) {
    /** 进新应用、发送、删除、付款等关键步骤先问。 */
    ASK_EACH_TIME("ask"),

    /** 每轮只问一次，同意后本轮剩下的步骤直接做。 */
    NO_CONFIRM_THIS_TASK("task"),

    /** 不询问；硬规则与“不碰”名单仍然生效。 */
    NEVER_ASK("never");

    companion object {
        fun fromWire(value: String?): ApprovalMode = entries.firstOrNull { it.wire == value } ?: ASK_EACH_TIME
    }
}

/** 单个应用的规则。 */
internal enum class AppRule(val wire: String) {
    DONT_TOUCH("dont_touch"),
    CONFIRM_EVERY_STEP("every_step"),
    NORMAL("normal");

    companion object {
        fun fromWire(value: String?): AppRule? = entries.firstOrNull { it.wire == value }
    }
}

/** 默认交还用户、可以在“解除限制”里单独开启的三类硬规则。 */
internal enum class LiftableRestriction(val wire: String) {
    SYSTEM_SETTINGS("system_settings"),
    SECRETS("secrets"),
    MAPLE_CODE("maple_code");

    companion object {
        fun fromWire(value: String?): LiftableRestriction? = entries.firstOrNull { it.wire == value }
    }
}

/** 确认卡上固定的三个选择；30 秒无人选择按 [CANCEL] 处理。 */
internal enum class ApprovalChoice { ALLOW_ONCE, ALLOW_ROUND, CANCEL }

/** 手机动作的抽象种类；操作记录与技能草稿只记这一层，不含屏幕内容。 */
internal enum class PhoneActionKind(val wire: String) {
    OBSERVE("observe"),
    OPEN_APP("open_app"),
    TAP("tap"),
    SCROLL("scroll"),
    INPUT("input"),
    KEY("key"),
    SYSTEM_PANEL("system_panel"),
    WAIT("wait");

    /** 会改变界面或数据的动作；观察、等待与滚动不算。 */
    val mutates: Boolean get() = this == OPEN_APP || this == TAP || this == INPUT || this == KEY || this == SYSTEM_PANEL

    companion object {
        fun fromWire(value: String?): PhoneActionKind? = entries.firstOrNull { it.wire == value }
    }
}

/** 为什么这一步要问用户；确认卡标题据此给出。 */
internal enum class ApprovalReason {
    NEW_APP,
    SENSITIVE_STEP,
    EVERY_STEP_APP,
    FIRST_IN_TASK,
    SHELL_COMMAND,
    FILE_CHANGE,
    TERMINAL_COMMAND,
    MCP_CALL,
}

/** 为什么这一步交还给用户；“需要你来操作”卡的标题据此给出。 */
internal enum class HandbackReason {
    SYSTEM_SETTINGS,
    SECRETS,
    MAPLE_CODE,
    DONT_TOUCH_APP,
}

/** 交给策略判断的一次动作。所有字段都来自工具参数或当前屏幕的真实状态。 */
internal data class ApprovalAction(
    val category: ApprovalCategory,
    val toolName: String,
    val phoneKind: PhoneActionKind? = null,
    /** 手机动作作用的应用包名；打开应用时是目标应用，其余是当前前台应用。 */
    val targetPackage: String? = null,
    /** 输入目标是密码框或验证码框。 */
    val secretField: Boolean = false,
    /** 发送、删除、付款这类不可撤回的一步。 */
    val sensitiveStep: Boolean = false,
    /** 定时任务：用户在任务里预先开放了能力，普通确认不再询问。 */
    val scheduled: Boolean = false,
)

/** 用户在手机操控页里设定的确认规则。 */
internal data class ApprovalSettings(
    val mode: ApprovalMode = ApprovalMode.ASK_EACH_TIME,
    /**
     * 完全访问权限：命令、文件修改、MCP 调用、Android Shell 与手机操作都直接执行，不再询问，
     * 优先于确认方式、分类开关与应用规则。硬规则与“不碰”名单照常交还用户（各自在“解除限制”里开放）。
     */
    val fullAccess: Boolean = false,
    val confirmFileChanges: Boolean = true,
    val confirmTerminal: Boolean = true,
    val confirmMcp: Boolean = true,
    /** 用户改过的应用规则；没改过的应用用 [ApprovalPolicy.defaultRule]。 */
    val appRules: Map<String, AppRule> = emptyMap(),
    val alwaysAllowEnabled: Boolean = false,
    val alwaysAllow: Set<String> = emptySet(),
    val lifted: Set<LiftableRestriction> = emptySet(),
)

/** 策略的判断结果。 */
internal sealed interface ApprovalVerdict {
    data object Allow : ApprovalVerdict

    /**
     * 需要问用户。选“本轮允许”时记下 [roundKey]；
     * 无论选“允许一次”还是“本轮允许”都会记下 [onAnyAllowKeys]（例如进入某个应用这件事本身已被同意）。
     */
    data class Ask(
        val reason: ApprovalReason,
        val roundKey: String,
        val onAnyAllowKeys: Set<String> = emptySet(),
    ) : ApprovalVerdict

    /** 硬规则或“不碰”名单：这一步交还用户。 */
    data class HandBack(val reason: HandbackReason) : ApprovalVerdict
}

/** 一轮（一次 run）内用户已经给出的同意；新一轮从空白开始。 */
internal class RoundGrants {
    private val keys = linkedSetOf<String>()

    @Synchronized
    fun has(key: String): Boolean = key in keys

    @Synchronized
    fun apply(verdict: ApprovalVerdict.Ask, choice: ApprovalChoice) {
        when (choice) {
            ApprovalChoice.ALLOW_ONCE -> keys += verdict.onAnyAllowKeys
            ApprovalChoice.ALLOW_ROUND -> {
                keys += verdict.onAnyAllowKeys
                keys += verdict.roundKey
            }
            ApprovalChoice.CANCEL -> Unit
        }
    }

    @Synchronized
    fun snapshot(): Set<String> = keys.toSet()
}
