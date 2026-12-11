package io.github.mangi.eta.agent.phone.skills

import io.github.mangi.eta.agent.skill.SkillParser

/**
 * 手机技能的文件格式：一份标准 SKILL.md，frontmatter 写名称与说明，metadata 写手机技能专有字段，
 * 正文固定五节：入口、步骤、易错点、完成条件、交还条件。导入、草稿与编辑都按同一套规则校验。
 *
 * ```
 * ---
 * name: phone-<小写字母、数字与连字符>
 * description: 一句话说明
 * metadata:
 *   type: phone
 *   title: 标题
 *   trigger: 什么时候用
 *   packages: com.example.app, com.example.other
 * ---
 * ## Entry
 * ## Steps
 * ## Pitfalls
 * ## Done when
 * ## Hand back when
 * ```
 */
internal data class PhoneSkill(
    val name: String,
    val title: String,
    val description: String,
    val trigger: String,
    val packages: List<String>,
    val entry: String,
    val steps: List<String>,
    val pitfalls: String,
    val doneWhen: String,
    val handBackWhen: String,
)

internal object PhoneSkillFormat {
    const val MAX_BYTES = 64 * 1024
    const val TYPE = "phone"

    /** 导入失败的具体原因，界面按它给出说明。 */
    enum class Problem {
        TOO_LARGE, NO_FRONTMATTER, BAD_NAME, MISSING_TITLE, MISSING_DESCRIPTION, MISSING_TRIGGER,
        BAD_PACKAGES, MISSING_ENTRY, MISSING_STEPS, MISSING_PITFALLS, MISSING_DONE_WHEN, MISSING_HAND_BACK_WHEN,
    }

    sealed interface Parsed {
        data class Ok(val skill: PhoneSkill) : Parsed
        data class Invalid(val problem: Problem) : Parsed
    }

    private val NAME = Regex("^phone-[a-z0-9]+(?:-[a-z0-9]+)*$")
    private val PACKAGE = Regex("^[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+$")

    private enum class Section { ENTRY, STEPS, PITFALLS, DONE_WHEN, HAND_BACK_WHEN }

    private val HEADINGS: Map<String, Section> = mapOf(
        "entry" to Section.ENTRY, "入口" to Section.ENTRY,
        "steps" to Section.STEPS, "步骤" to Section.STEPS, "步驟" to Section.STEPS,
        "pitfalls" to Section.PITFALLS, "易错点" to Section.PITFALLS, "易錯點" to Section.PITFALLS,
        "done when" to Section.DONE_WHEN, "完成条件" to Section.DONE_WHEN, "完成條件" to Section.DONE_WHEN,
        "hand back when" to Section.HAND_BACK_WHEN, "交还条件" to Section.HAND_BACK_WHEN, "交還條件" to Section.HAND_BACK_WHEN,
    )

    fun isValidName(name: String): Boolean = name.length in 7..64 && NAME.matches(name)

    fun parse(text: String): Parsed {
        if (text.toByteArray(Charsets.UTF_8).size > MAX_BYTES) return Parsed.Invalid(Problem.TOO_LARGE)
        val normalized = text.replace("\r\n", "\n").trimStart('\uFEFF')
        if (!normalized.startsWith("---")) return Parsed.Invalid(Problem.NO_FRONTMATTER)
        val end = normalized.indexOf("\n---", startIndex = 3)
        if (end <= 0) return Parsed.Invalid(Problem.NO_FRONTMATTER)
        val front = SkillParser.parseSimpleFrontmatter(normalized.substring(3, end).trim('\n'))
        val body = normalized.substring(end + 4)
        val metadata = SkillParser.parseIndentedBlock(front["metadata"].orEmpty())
        fun field(key: String): String = (metadata[key] ?: front[key]).orEmpty().trim()

        val name = front["name"].orEmpty().trim()
        if (!isValidName(name)) return Parsed.Invalid(Problem.BAD_NAME)
        val title = field("title").ifBlank { return Parsed.Invalid(Problem.MISSING_TITLE) }
        val description = front["description"].orEmpty().trim().ifBlank { return Parsed.Invalid(Problem.MISSING_DESCRIPTION) }
        val trigger = field("trigger").ifBlank { return Parsed.Invalid(Problem.MISSING_TRIGGER) }
        val packages = field("packages").split(',', ' ', '\n').map(String::trim).filter(String::isNotBlank).distinct()
        if (packages.isEmpty() || packages.any { !PACKAGE.matches(it) }) return Parsed.Invalid(Problem.BAD_PACKAGES)

        val sections = splitSections(body)
        val entry = sections[Section.ENTRY].orEmpty().ifBlank { return Parsed.Invalid(Problem.MISSING_ENTRY) }
        val steps = sections[Section.STEPS].orEmpty().lines()
            .map { it.trim().replace(Regex("^(?:\\d+[.)、]|[-*])\\s*"), "").trim() }
            .filter(String::isNotBlank)
        if (steps.isEmpty()) return Parsed.Invalid(Problem.MISSING_STEPS)
        val pitfalls = sections[Section.PITFALLS].orEmpty().ifBlank { return Parsed.Invalid(Problem.MISSING_PITFALLS) }
        val done = sections[Section.DONE_WHEN].orEmpty().ifBlank { return Parsed.Invalid(Problem.MISSING_DONE_WHEN) }
        val handBack = sections[Section.HAND_BACK_WHEN].orEmpty()
            .ifBlank { return Parsed.Invalid(Problem.MISSING_HAND_BACK_WHEN) }
        return Parsed.Ok(PhoneSkill(name, title, description, trigger, packages, entry, steps, pitfalls, done, handBack))
    }

    private fun splitSections(body: String): Map<Section, String> {
        val result = linkedMapOf<Section, StringBuilder>()
        var current: Section? = null
        body.lines().forEach { line ->
            val heading = Regex("^#{1,3}\\s+(.+?)\\s*$").find(line)?.groupValues?.get(1)
            val section = heading?.let { HEADINGS[it.trim().trimEnd(':', '：').lowercase()] }
            if (heading != null) {
                current = section
                if (section != null) result.getOrPut(section) { StringBuilder() }
            } else {
                current?.let { result.getValue(it).appendLine(line) }
            }
        }
        return result.mapValues { it.value.toString().trim() }
    }

    fun render(skill: PhoneSkill): String = buildString {
        appendLine("---")
        appendLine("name: ${skill.name}")
        appendLine("description: ${oneLine(skill.description)}")
        appendLine("metadata:")
        appendLine("  type: $TYPE")
        appendLine("  title: ${oneLine(skill.title)}")
        appendLine("  trigger: ${oneLine(skill.trigger)}")
        appendLine("  packages: ${skill.packages.joinToString(", ")}")
        appendLine("---")
        appendLine()
        appendLine("## Entry")
        appendLine(skill.entry.trim())
        appendLine()
        appendLine("## Steps")
        skill.steps.forEachIndexed { index, step -> appendLine("${index + 1}. ${step.trim()}") }
        appendLine()
        appendLine("## Pitfalls")
        appendLine(skill.pitfalls.trim())
        appendLine()
        appendLine("## Done when")
        appendLine(skill.doneWhen.trim())
        appendLine()
        appendLine("## Hand back when")
        appendLine(skill.handBackWhen.trim())
    }

    private fun oneLine(value: String): String = value.replace(Regex("\\s+"), " ").trim()

    /** 把字符串转成合法的技能名；用于草稿的默认名称。 */
    fun slug(seed: String): String {
        val ascii = seed.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).trim('-')
        return if (ascii.isBlank()) "phone-task" else "phone-$ascii"
    }

    /**
     * 草稿兜底的去标识：把剩下的 3 位以上数字串（金额、号码、数量）换成占位符。
     * 已是 `{{…}}` 的占位符保持不变。
     */
    fun maskNumbers(text: String): String =
        Regex("\\{\\{[^}]*\\}\\}|[0-9][0-9.,:]{2,}").replace(text) { match ->
            if (match.value.startsWith("{{")) match.value else "{{number}}"
        }
}
