package io.github.mangi.eta.agent.terminal.files

import android.content.SharedPreferences
import io.github.mangi.eta.config.Prefs
import org.json.JSONArray

/**
 * 用户设置的“AI 禁止访问的路径”。规则是 Android 侧绝对路径，命中规则本身或其下任意子路径即拒绝。
 *
 * - 规则与被检查的路径都先做词法归一化（合并 `//`、去掉 `.`、按层回退 `..`），
 *   文件工具另外用后端解析出的规范路径（跟随符号链接）再查一次。
 * - 共享存储的几种等价入口（/sdcard、/storage/emulated/0 等）互相展开，且按不区分大小写比较，
 *   与 Android 共享存储的文件系统语义一致。
 */
internal class BlockedPathPolicy(rules: List<String>) {
    private data class Variant(val rule: String, val prefix: String, val ignoreCase: Boolean)

    private val variants: List<Variant> = rules.mapNotNull(BlockedPaths::normalize)
        .filter { it != "/" }
        .distinct()
        .flatMap { rule -> BlockedPaths.expandAliases(rule).map { (prefix, shared) -> Variant(rule, prefix, shared) } }

    val isEmpty: Boolean get() = variants.isEmpty()

    /** 返回命中的规则（用户填写的归一化形态），未命中返回 null。相对路径不在此判断。 */
    fun match(path: String): String? {
        val candidate = BlockedPaths.normalize(path) ?: return null
        return variants.firstOrNull { variant ->
            candidate.equals(variant.prefix, ignoreCase = variant.ignoreCase) ||
                candidate.startsWith(variant.prefix + "/", ignoreCase = variant.ignoreCase)
        }?.rule
    }

    companion object {
        val EMPTY = BlockedPathPolicy(emptyList())
    }
}

internal object BlockedPaths {
    const val PREFS_KEY = Prefs.Keys.AGENT_BLOCKED_PATHS_JSON
    const val MAX_RULES = 64
    const val MAX_RULE_CHARS = 1_024

    /** 共享存储在 Android 上的等价入口；规则落在其中任何一个下面时，展开到全部入口。 */
    val SHARED_STORAGE_ALIASES: List<String> = listOf(
        "/storage/emulated/0",
        "/sdcard",
        "/storage/self/primary",
        "/mnt/sdcard",
        "/mnt/user/0/emulated/0",
        "/data/media/0",
    )

    enum class RuleError { INVALID_PATH, WHOLE_FILESYSTEM, DUPLICATE, TOO_MANY }

    /**
     * 词法归一化：必须是绝对路径；`.` 与空段去掉，`..` 回退一层（到根为止），去掉结尾斜杠。
     * 不访问文件系统，不解析符号链接。根目录返回 "/"。
     */
    fun normalize(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith("/")) return null
        if (trimmed.any { it == '\u0000' || it == '\n' || it == '\r' }) return null
        val segments = ArrayList<String>()
        trimmed.split('/').forEach { segment ->
            when (segment) {
                "", "." -> Unit
                ".." -> if (segments.isNotEmpty()) segments.removeAt(segments.lastIndex)
                else -> segments += segment
            }
        }
        return "/" + segments.joinToString("/")
    }

    /** 规则在各共享存储入口下的等价前缀；第二项表示按不区分大小写比较。 */
    fun expandAliases(rule: String): List<Pair<String, Boolean>> {
        val alias = SHARED_STORAGE_ALIASES.firstOrNull { rule.equals(it, ignoreCase = true) || rule.startsWith("$it/", ignoreCase = true) }
            ?: return listOf(rule to false)
        val rest = rule.substring(alias.length)
        return SHARED_STORAGE_ALIASES.map { (it + rest) to true }
    }

    fun validate(raw: String, existing: List<String>): RuleError? {
        if (raw.length > MAX_RULE_CHARS) return RuleError.INVALID_PATH
        val normalized = normalize(raw) ?: return RuleError.INVALID_PATH
        if (normalized == "/") return RuleError.WHOLE_FILESYSTEM
        if (existing.any { it.equals(normalized, ignoreCase = isSharedStorage(normalized)) }) return RuleError.DUPLICATE
        if (existing.size >= MAX_RULES) return RuleError.TOO_MANY
        return null
    }

    fun isSharedStorage(path: String): Boolean = SHARED_STORAGE_ALIASES.any {
        path.equals(it, ignoreCase = true) || path.startsWith("$it/", ignoreCase = true)
    }

    fun encode(rules: List<String>): String = JSONArray().also { array -> rules.forEach { array.put(it) } }.toString()

    /** 解码时跳过非法条目与重复项；整体损坏返回空列表。 */
    fun decode(json: String?): List<String> {
        if (json.isNullOrBlank()) return emptyList()
        val array = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        val rules = ArrayList<String>()
        for (index in 0 until array.length()) {
            val rule = array.optString(index).takeIf { it.length <= MAX_RULE_CHARS }?.let(::normalize) ?: continue
            if (rule == "/" || rules.any { it.equals(rule, ignoreCase = isSharedStorage(rule)) }) continue
            rules += rule
        }
        return rules.take(MAX_RULES)
    }

    fun current(preferences: SharedPreferences? = Prefs.localAgentPreferences()): List<String> =
        decode(runCatching { preferences?.getString(PREFS_KEY, null) }.getOrNull())

    fun save(rules: List<String>, preferences: SharedPreferences? = Prefs.localAgentPreferences()): Boolean {
        val prefs = preferences ?: return false
        return runCatching { prefs.edit().putString(PREFS_KEY, encode(rules)).commit() }.getOrDefault(false)
    }

    fun policy(preferences: SharedPreferences? = Prefs.localAgentPreferences()): BlockedPathPolicy {
        val rules = current(preferences)
        return if (rules.isEmpty()) BlockedPathPolicy.EMPTY else BlockedPathPolicy(rules)
    }

    /** 给模型的拒绝说明：点名命中的规则，告诉它这是用户设置、不要绕行。 */
    fun blockedMessage(path: String, rule: String): String =
        "路径 $path 命中用户设置的禁止访问规则 $rule，本次未执行。不要尝试其他路径或方式访问它；" +
            "如确实需要，请用户在 设置 › 工具与运行环境 › AI 禁止访问的路径 中调整。"
}
