package io.github.mangi.eta.agent.lore

import io.github.mangi.eta.data.lore.RegexRule
import java.util.regex.Pattern

/**
 * 编译好的一组正则替换规则。规则按列表顺序依次作用，前一条的结果是后一条的输入。
 *
 * 替换串沿用 Java 写法（`$1` 引用分组），另外接受 SillyTavern 的 `{{match}}` 表示整段匹配。
 * 表达式写错、替换串引用不存在的分组或执行超时的规则会被跳过，原文保持不变。
 */
internal class RegexRuleEngine private constructor(private val rules: List<Compiled>) {
    enum class Target { PROMPT, DISPLAY }

    /** 编辑页校验结果：表达式本身写错（附系统给出的原因），或替换串引用了不存在的分组。 */
    sealed interface Problem {
        data class Syntax(val reason: String) : Problem
        data class MissingGroup(val group: Int, val available: Int) : Problem
    }

    private class Compiled(
        val pattern: Pattern,
        val replacement: String,
        val user: Boolean,
        val assistant: Boolean,
        val prompt: Boolean,
        val display: Boolean,
    )

    val isEmpty: Boolean get() = rules.isEmpty()

    fun hasRules(target: Target, assistant: Boolean): Boolean = rules.any { it.applies(target, assistant) }

    fun apply(text: String, assistant: Boolean, target: Target): String {
        if (text.isEmpty() || rules.isEmpty()) return text
        var current = text
        rules.forEach { rule ->
            if (!rule.applies(target, assistant)) return@forEach
            current = try {
                TimedRegex.replaceAll(rule.pattern, current, rule.replacement)
            } catch (_: RegexTimeout) {
                current
            } catch (_: RuntimeException) {
                current
            }
        }
        return current
    }

    private fun Compiled.applies(target: Target, assistant: Boolean): Boolean =
        (if (assistant) this.assistant else user) && (if (target == Target.PROMPT) prompt else display)

    companion object {
        val EMPTY = RegexRuleEngine(emptyList())

        fun compile(rules: List<RegexRule>): RegexRuleEngine {
            val compiled = rules.mapNotNull { rule ->
                if (!rule.enabled || rule.pattern.isEmpty()) return@mapNotNull null
                if (!rule.affectsUser && !rule.affectsAssistant) return@mapNotNull null
                if (!rule.applyToPrompt && !rule.applyToDisplay) return@mapNotNull null
                val pattern = LoreKeyMatcher.compile(rule.pattern, rule.caseSensitive) ?: return@mapNotNull null
                Compiled(
                    pattern = pattern,
                    replacement = normalizeReplacement(rule.replacement),
                    user = rule.affectsUser,
                    assistant = rule.affectsAssistant,
                    prompt = rule.applyToPrompt,
                    display = rule.applyToDisplay,
                )
            }
            return if (compiled.isEmpty()) EMPTY else RegexRuleEngine(compiled)
        }

        /** 编辑页校验：返回 null 表示可用（空表达式由界面另行拦截）。 */
        fun validate(pattern: String, replacement: String, caseSensitive: Boolean): Problem? {
            if (pattern.isEmpty()) return null
            val compiled = try {
                LoreKeyMatcher.compileOrThrow(pattern, caseSensitive)
            } catch (failure: RuntimeException) {
                return Problem.Syntax(failure.message ?: failure.javaClass.simpleName)
            }
            val groups = compiled.matcher("").groupCount()
            GROUP_REFERENCE.findAll(replacement).map { it.groupValues[1].toInt() }
                .firstOrNull { it > groups }
                ?.let { return Problem.MissingGroup(group = it, available = groups) }
            return try {
                compiled.matcher("").replaceAll(normalizeReplacement(replacement))
                null
            } catch (failure: RuntimeException) {
                Problem.Syntax(failure.message ?: failure.javaClass.simpleName)
            }
        }

        /** 试运行：编辑页实时预览替换结果。 */
        fun preview(pattern: String, replacement: String, caseSensitive: Boolean, sample: String): String? {
            val compiled = LoreKeyMatcher.compile(pattern, caseSensitive) ?: return null
            return try {
                TimedRegex.replaceAll(compiled, sample, normalizeReplacement(replacement))
            } catch (_: RuntimeException) {
                null
            }
        }

        private fun normalizeReplacement(replacement: String): String =
            replacement.replace("{{match}}", "\$0")

        private val GROUP_REFERENCE = Regex("""(?<!\\)\$(\d+)""")
    }
}
