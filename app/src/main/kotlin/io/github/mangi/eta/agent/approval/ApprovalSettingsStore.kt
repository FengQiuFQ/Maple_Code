package io.github.mangi.eta.agent.approval

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * 确认规则的持久化。界面写、Runtime 读，二者在同一进程，状态以 [settings] 为准；
 * 每次写入同步落盘，Runtime 在下一次判断时就能看到新规则。
 */
internal object ApprovalSettingsStore {
    private const val FILE = "maple_approval"
    private const val KEY_MODE = "mode"
    private const val KEY_FULL_ACCESS = "full_access"
    private const val KEY_FILES = "confirm_files"
    private const val KEY_TERMINAL = "confirm_terminal"
    private const val KEY_MCP = "confirm_mcp"
    private const val KEY_APP_RULES = "app_rules"
    private const val KEY_ALWAYS_ALLOW_ENABLED = "always_allow_enabled"
    private const val KEY_ALWAYS_ALLOW = "always_allow"
    private const val KEY_LIFTED = "lifted"

    @Volatile
    private var preferences: SharedPreferences? = null
    private val state = MutableStateFlow(ApprovalSettings())
    val settings: StateFlow<ApprovalSettings> = state.asStateFlow()

    fun init(context: Context) {
        if (preferences != null) return
        synchronized(this) {
            if (preferences != null) return
            val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            state.value = read(prefs)
            preferences = prefs
        }
    }

    fun current(context: Context): ApprovalSettings {
        init(context)
        return state.value
    }

    fun setMode(context: Context, mode: ApprovalMode) = update(context) { it.copy(mode = mode) }

    /** 聊天输入栏的访问权限与手机操控页的确认规则写同一处；运行中的任务在下一次判断时生效。 */
    fun setFullAccess(context: Context, enabled: Boolean) = update(context) { it.copy(fullAccess = enabled) }

    fun setCategoryConfirm(context: Context, category: ApprovalCategory, enabled: Boolean) = update(context) {
        when (category) {
            ApprovalCategory.FILE_WRITE -> it.copy(confirmFileChanges = enabled)
            ApprovalCategory.TERMINAL -> it.copy(confirmTerminal = enabled)
            ApprovalCategory.MCP -> it.copy(confirmMcp = enabled)
            else -> it
        }
    }

    fun setAppRule(context: Context, packageName: String, rule: AppRule?) = update(context) { current ->
        val rules = current.appRules.toMutableMap()
        if (rule == null || rule == ApprovalPolicy.defaultRule(packageName)) {
            rules.remove(packageName)
        } else {
            rules[packageName] = rule
        }
        current.copy(appRules = rules)
    }

    fun setAlwaysAllowEnabled(context: Context, enabled: Boolean) =
        update(context) { it.copy(alwaysAllowEnabled = enabled) }

    fun addAlwaysAllow(context: Context, packageName: String) =
        update(context) { it.copy(alwaysAllow = it.alwaysAllow + packageName.trim()) }

    fun removeAlwaysAllow(context: Context, packageName: String) =
        update(context) { it.copy(alwaysAllow = it.alwaysAllow - packageName) }

    /** 解除限制只能在没有任务运行时开启；关闭随时可以。返回是否已生效。 */
    fun setLifted(
        context: Context,
        restriction: LiftableRestriction,
        lifted: Boolean,
        taskRunning: Boolean,
    ): Boolean {
        if (lifted && taskRunning) return false
        update(context) {
            it.copy(lifted = if (lifted) it.lifted + restriction else it.lifted - restriction)
        }
        return true
    }

    private fun update(context: Context, transform: (ApprovalSettings) -> ApprovalSettings) {
        init(context)
        val prefs = preferences ?: return
        synchronized(this) {
            val next = transform(state.value)
            write(prefs, next)
            state.value = next
        }
    }

    private fun read(prefs: SharedPreferences): ApprovalSettings {
        val rules = runCatching {
            val raw = JSONObject(prefs.getString(KEY_APP_RULES, null) ?: "{}")
            buildMap {
                raw.keys().forEach { pkg -> AppRule.fromWire(raw.optString(pkg))?.let { put(pkg, it) } }
            }
        }.getOrDefault(emptyMap())
        return ApprovalSettings(
            mode = ApprovalMode.fromWire(prefs.getString(KEY_MODE, null)),
            fullAccess = prefs.getBoolean(KEY_FULL_ACCESS, false),
            confirmFileChanges = prefs.getBoolean(KEY_FILES, true),
            confirmTerminal = prefs.getBoolean(KEY_TERMINAL, true),
            confirmMcp = prefs.getBoolean(KEY_MCP, true),
            appRules = rules,
            alwaysAllowEnabled = prefs.getBoolean(KEY_ALWAYS_ALLOW_ENABLED, false),
            alwaysAllow = readSet(prefs, KEY_ALWAYS_ALLOW),
            lifted = readSet(prefs, KEY_LIFTED).mapNotNull(LiftableRestriction::fromWire).toSet(),
        )
    }

    private fun write(prefs: SharedPreferences, settings: ApprovalSettings) {
        val rules = JSONObject().also { json -> settings.appRules.forEach { (pkg, rule) -> json.put(pkg, rule.wire) } }
        prefs.edit()
            .putString(KEY_MODE, settings.mode.wire)
            .putBoolean(KEY_FULL_ACCESS, settings.fullAccess)
            .putBoolean(KEY_FILES, settings.confirmFileChanges)
            .putBoolean(KEY_TERMINAL, settings.confirmTerminal)
            .putBoolean(KEY_MCP, settings.confirmMcp)
            .putString(KEY_APP_RULES, rules.toString())
            .putBoolean(KEY_ALWAYS_ALLOW_ENABLED, settings.alwaysAllowEnabled)
            .putString(KEY_ALWAYS_ALLOW, JSONArray(settings.alwaysAllow.sorted()).toString())
            .putString(KEY_LIFTED, JSONArray(settings.lifted.map { it.wire }.sorted()).toString())
            .commit()
    }

    private fun readSet(prefs: SharedPreferences, key: String): Set<String> = runCatching {
        val array = JSONArray(prefs.getString(key, null) ?: "[]")
        buildSet { for (i in 0 until array.length()) array.optString(i).trim().takeIf(String::isNotEmpty)?.let(::add) }
    }.getOrDefault(emptySet())
}
