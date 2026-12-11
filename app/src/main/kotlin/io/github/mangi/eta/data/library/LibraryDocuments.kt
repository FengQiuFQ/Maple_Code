package io.github.mangi.eta.data.library

import androidx.annotation.StringRes
import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import java.security.MessageDigest

/** 格式不合规；message 直接展示给用户，规则与仓库里的 scripts/library.py 一致。 */
internal class LibraryFormatException(message: String) : Exception(message)

internal data class PromptDraft(
    val name: String,
    val scenario: LibraryScenario,
    val description: String,
    val tags: List<String>,
    val language: String = DEFAULT_LIBRARY_LANGUAGE,
    val body: String,
)

/** 提示词文件：--- 包起来的头信息（name / scenario / description / tags / language）加正文。 */
internal object PromptDocument {
    const val NAME_MAX = 40
    const val DESCRIPTION_MAX = 200
    const val BODY_MAX = 12_000
    const val TAGS_MAX = 5
    const val TAG_MAX = 16

    private val Keys = setOf("name", "scenario", "description", "tags", "language")

    fun parse(text: String): PromptDraft {
        val (header, body) = splitDocument(text)
        val meta = linkedMapOf<String, String>()
        header.forEach { raw ->
            if (raw.isBlank()) return@forEach
            val colon = raw.indexOf(':')
            if (colon < 0) fail(R.string.maple_library_err_header_line, "头信息这一行缺少冒号：%1\$s", raw.trim().take(40))
            val key = raw.substring(0, colon).trim()
            if (key !in Keys) fail(R.string.maple_library_err_header_key, "不认识的头信息字段：%1\$s", key)
            if (key in meta) fail(R.string.maple_library_err_header_duplicate, "头信息字段重复：%1\$s", key)
            meta[key] = raw.substring(colon + 1).trim()
        }
        val draft = PromptDraft(
            name = meta["name"].orEmpty(),
            scenario = LibraryScenario.entries.firstOrNull { it.key == meta["scenario"] }
                ?: fail(R.string.maple_library_err_scenario, "场景不在可选范围内"),
            description = meta["description"].orEmpty(),
            tags = splitTags(meta["tags"].orEmpty()),
            language = meta["language"]?.takeIf { it.isNotBlank() } ?: DEFAULT_LIBRARY_LANGUAGE,
            body = body,
        )
        validate(draft)?.let { throw LibraryFormatException(it) }
        return draft
    }

    /** 只取正文，不校验头信息；用于核对下载内容的 SHA-256。 */
    fun bodyOf(text: String): String = splitDocument(text).second

    fun render(draft: PromptDraft): String = buildString {
        append("---\n")
        append("name: ").append(oneLine(draft.name)).append('\n')
        append("scenario: ").append(draft.scenario.key).append('\n')
        append("description: ").append(oneLine(draft.description)).append('\n')
        val tags = draft.tags.map(::oneLine).filter { it.isNotEmpty() }
        if (tags.isNotEmpty()) append("tags: ").append(tags.joinToString(", ")).append('\n')
        if (draft.language != DEFAULT_LIBRARY_LANGUAGE) append("language: ").append(draft.language).append('\n')
        append("---\n\n")
        append(normalizeBody(draft.body))
        append('\n')
    }

    /** 第一个问题的说明；没有问题时返回 null。 */
    fun validate(draft: PromptDraft): String? {
        val name = oneLine(draft.name)
        val description = oneLine(draft.description)
        val body = normalizeBody(draft.body)
        return when {
            name.isEmpty() -> text(R.string.maple_library_err_name_missing, "请填写名称")
            name.length > NAME_MAX -> text(R.string.maple_library_err_name_too_long, "名称不能超过 %1\$d 个字", NAME_MAX)
            description.isEmpty() -> text(R.string.maple_library_err_description_missing, "请填写说明")
            description.length > DESCRIPTION_MAX ->
                text(R.string.maple_library_err_description_too_long, "说明不能超过 %1\$d 个字", DESCRIPTION_MAX)
            body.isEmpty() -> text(R.string.maple_library_err_body_missing, "提示词正文是空的")
            body.length > BODY_MAX ->
                text(R.string.maple_library_err_body_too_long, "正文不能超过 %1\$d 个字（现在 %2\$d 个）", BODY_MAX, body.length)
            else -> tagsIssue(draft.tags)
                ?: languageIssue(draft.language)
                ?: controlIssue(name, description, body)
        }
    }

    fun normalizeBody(raw: String): String = normalizeText(raw).trim(' ', '\t', '\n')

    fun sha256(body: String): String = sha256Hex(body.toByteArray(Charsets.UTF_8))
}

/** SKILL.md 的头信息子集与 Skill 目录的上传规则，和仓库脚本保持一致。 */
internal object SkillDocument {
    const val FILE_NAME = "SKILL.md"
    const val NAME_MAX = 64
    const val DESCRIPTION_MAX = 1_024
    const val FILES_MAX = 50
    const val FILE_BYTES_MAX = 512L * 1024
    const val TOTAL_BYTES_MAX = 2L * 1024 * 1024
    const val SKILL_MD_BYTES_MAX = 64L * 1024
    const val DEPTH_MAX = 6

    private val NameRegex = Regex("^[a-z0-9]+(?:-[a-z0-9]+)*$")
    private val SegmentRegex = Regex("^[A-Za-z0-9_][A-Za-z0-9._-]{0,127}$")
    private val KeyRegex = Regex("^([A-Za-z0-9_-]+):\\s*(.*)$")
    private val SubKeyRegex = Regex("^\\s+([A-Za-z0-9_-]+):\\s*(.*)$")
    private val BlockScalar = Regex("^[>|][+-]?$")
    private val LibraryMetadataKeys = setOf("title", "scenario", "tags")

    data class Header(
        val name: String,
        val description: String,
        val title: String?,
        val scenario: String?,
        val tags: List<String>,
    )

    data class UploadFile(val path: String, val bytes: ByteArray) {
        override fun equals(other: Any?): Boolean =
            other is UploadFile && other.path == path && other.bytes.contentEquals(bytes)

        override fun hashCode(): Int = 31 * path.hashCode() + bytes.contentHashCode()
    }

    data class LibraryMetadata(
        val title: String,
        val scenario: LibraryScenario,
        val tags: List<String>,
    )

    fun parseHeader(text: String): Header {
        val (lines, body) = splitDocument(text)
        val top = linkedMapOf<String, String>()
        val meta = linkedMapOf<String, String>()
        var index = 0
        while (index < lines.size) {
            val raw = lines[index]
            if (raw.isBlank() || raw.trimStart().startsWith("#")) {
                index++
                continue
            }
            if (raw.first() == ' ' || raw.first() == '\t') {
                fail(R.string.maple_library_err_header_indent, "头信息缩进不对：%1\$s", raw.trim().take(40))
            }
            val match = KeyRegex.find(raw)
                ?: fail(R.string.maple_library_err_header_line, "头信息这一行缺少冒号：%1\$s", raw.trim().take(40))
            val key = match.groupValues[1]
            val value = match.groupValues[2].trim()
            index++
            val block = mutableListOf<String>()
            while (index < lines.size && (lines[index].startsWith(" ") || lines[index].startsWith("\t") || lines[index].isBlank())) {
                block += lines[index]
                index++
            }
            if (key in top || (key == "metadata" && meta.isNotEmpty())) {
                fail(R.string.maple_library_err_header_duplicate, "头信息字段重复：%1\$s", key)
            }
            when {
                key == "metadata" -> {
                    if (value.isNotEmpty()) fail(R.string.maple_library_err_skill_metadata, "metadata 要写成下一行开始的缩进子项")
                    block.filter { it.isNotBlank() }.forEach { sub ->
                        val subMatch = SubKeyRegex.find(sub)
                            ?: fail(R.string.maple_library_err_skill_metadata, "metadata 要写成下一行开始的缩进子项")
                        meta[subMatch.groupValues[1]] = unquote(subMatch.groupValues[2])
                    }
                }
                BlockScalar.matches(value) -> {
                    val separator = if (value.startsWith("|")) "\n" else " "
                    top[key] = block.map { it.trim() }.filter { it.isNotEmpty() }.joinToString(separator).trim()
                }
                else -> {
                    if (key in setOf("name", "description") && block.any { it.isNotBlank() }) {
                        fail(R.string.maple_library_err_skill_single_line, "%1\$s 的值要写在同一行，或使用 > / | 多行块", key)
                    }
                    top[key] = unquote(value)
                }
            }
        }
        if (body.isEmpty()) fail(R.string.maple_library_err_skill_body_missing, "SKILL.md 正文是空的")
        return Header(
            name = top["name"].orEmpty(),
            description = top["description"].orEmpty(),
            title = meta["title"]?.takeIf { it.isNotBlank() },
            scenario = meta["scenario"]?.takeIf { it.isNotBlank() },
            tags = splitTags(meta["tags"].orEmpty()),
        )
    }

    /**
     * 上传副本里写入库需要的 metadata（title / scenario / tags），保留 metadata 里的其他子项；
     * 本地安装的 SKILL.md 不改动。
     */
    fun withLibraryMetadata(text: String, metadata: LibraryMetadata): String {
        val lines = normalizeText(text).split('\n')
        if (lines.isEmpty() || lines.first().trim() != "---") {
            fail(R.string.maple_library_err_frontmatter_start, "文件要以单独一行 --- 开始头信息")
        }
        val end = (1 until lines.size).firstOrNull { lines[it].trim() == "---" }
            ?: fail(R.string.maple_library_err_frontmatter_end, "头信息缺少结束的 --- 行")
        val header = lines.subList(1, end)
        val kept = mutableListOf<String>()
        val keptMetadata = mutableListOf<String>()
        var index = 0
        while (index < header.size) {
            val line = header[index]
            if (line.startsWith("metadata:")) {
                index++
                while (index < header.size && (header[index].startsWith(" ") || header[index].startsWith("\t") || header[index].isBlank())) {
                    val sub = header[index]
                    val key = SubKeyRegex.find(sub)?.groupValues?.get(1)
                    if (sub.isNotBlank() && key !in LibraryMetadataKeys) keptMetadata += sub
                    index++
                }
                continue
            }
            kept += line
            index++
        }
        while (kept.isNotEmpty() && kept.last().isBlank()) kept.removeAt(kept.lastIndex)
        val metadataLines = buildList {
            add("metadata:")
            addAll(keptMetadata)
            add("  title: ${oneLine(metadata.title)}")
            add("  scenario: ${metadata.scenario.key}")
            val tags = metadata.tags.map(::oneLine).filter { it.isNotEmpty() }
            if (tags.isNotEmpty()) add("  tags: ${tags.joinToString(", ")}")
        }
        return (listOf("---") + kept + metadataLines + lines.subList(end, lines.size)).joinToString("\n")
    }

    /** Skill 目录（相对路径 + 内容）的第一个问题；[slug] 是目录名，也是 SKILL.md 的 name。 */
    fun validatePackage(slug: String, files: List<UploadFile>): String? {
        if (files.size > FILES_MAX) {
            return text(R.string.maple_library_err_skill_too_many_files, "一个 Skill 最多 %1\$d 个文件（现在 %2\$d 个）", FILES_MAX, files.size)
        }
        var total = 0L
        files.forEach { file ->
            val segments = file.path.split('/')
            if (segments.size > DEPTH_MAX || !segments.all { SegmentRegex.matches(it) }) {
                return text(
                    R.string.maple_library_err_skill_file_name,
                    "文件名 %1\$s 不合规：只用字母、数字、点、下划线和连字符，不以点开头，目录不超过 %2\$d 层",
                    file.path,
                    DEPTH_MAX,
                )
            }
            if (file.bytes.size > FILE_BYTES_MAX) {
                return text(R.string.maple_library_err_skill_file_too_large, "%1\$s 超过 %2\$d KB", file.path, FILE_BYTES_MAX / 1024)
            }
            total += file.bytes.size
        }
        if (total > TOTAL_BYTES_MAX) {
            return text(R.string.maple_library_err_skill_total_too_large, "Skill 总大小超过 %1\$d MB", TOTAL_BYTES_MAX / 1024 / 1024)
        }
        val skillMd = files.firstOrNull { it.path == FILE_NAME }
            ?: return text(R.string.maple_library_err_skill_md_missing, "目录里缺少 SKILL.md")
        if (skillMd.bytes.size > SKILL_MD_BYTES_MAX) {
            return text(R.string.maple_library_err_skill_md_too_large, "SKILL.md 超过 %1\$d KB", SKILL_MD_BYTES_MAX / 1024)
        }
        val header = try {
            parseHeader(decodeUtf8(skillMd.bytes))
        } catch (error: LibraryFormatException) {
            return error.message
        }
        return when {
            header.name.isEmpty() -> text(R.string.maple_library_err_skill_name_missing, "SKILL.md 缺少 name")
            header.name.length > NAME_MAX || !NameRegex.matches(header.name) ->
                text(R.string.maple_library_err_skill_name_invalid, "name 只能用小写字母、数字和单个连字符，不超过 %1\$d 个字符", NAME_MAX)
            header.name != slug ->
                text(R.string.maple_library_err_skill_name_mismatch, "name（%1\$s）要和目录名（%2\$s）一致", header.name, slug)
            header.description.isEmpty() -> text(R.string.maple_library_err_skill_description_missing, "SKILL.md 缺少 description")
            header.description.length > DESCRIPTION_MAX ->
                text(R.string.maple_library_err_skill_description_too_long, "description 不能超过 %1\$d 个字", DESCRIPTION_MAX)
            (header.title ?: header.name).length > PromptDocument.NAME_MAX ->
                text(R.string.maple_library_err_name_too_long, "名称不能超过 %1\$d 个字", PromptDocument.NAME_MAX)
            LibraryScenario.entries.none { it.key == header.scenario } ->
                text(R.string.maple_library_err_scenario, "场景不在可选范围内")
            else -> tagsIssue(header.tags) ?: controlIssue(header.title ?: header.name, header.description)
        }
    }

    fun isValidName(name: String): Boolean = name.length <= NAME_MAX && NameRegex.matches(name)

    fun decodeUtf8(bytes: ByteArray): String {
        val decoder = Charsets.UTF_8.newDecoder()
        return try {
            decoder.decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        } catch (_: java.nio.charset.CharacterCodingException) {
            fail(R.string.maple_library_err_not_utf8, "SKILL.md 要用 UTF-8 编码")
        }
    }
}

internal fun splitTags(value: String): List<String> =
    value.split(',', '，', '、').map { it.trim() }.filter { it.isNotEmpty() }

internal fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

private val ControlRegex = Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F]")
private val LanguageRegex = Regex("^[a-z]{2,3}(-[A-Za-z0-9]{2,8})*$")

private fun normalizeText(text: String): String =
    text.replace("\r\n", "\n").replace('\r', '\n').removePrefix("\uFEFF")

/** 拆成头信息行与正文：结束分隔线之后的内容，统一换行并去掉首尾空白。 */
private fun splitDocument(text: String): Pair<List<String>, String> {
    val lines = normalizeText(text).split('\n')
    if (lines.isEmpty() || lines.first().trim() != "---") {
        fail(R.string.maple_library_err_frontmatter_start, "文件要以单独一行 --- 开始头信息")
    }
    val end = (1 until lines.size).firstOrNull { lines[it].trim() == "---" }
        ?: fail(R.string.maple_library_err_frontmatter_end, "头信息缺少结束的 --- 行")
    val body = lines.subList(end + 1, lines.size).joinToString("\n").trim(' ', '\t', '\n')
    return lines.subList(1, end) to body
}

private fun unquote(raw: String): String {
    val value = raw.trim()
    if (value.length >= 2 && value.first() == value.last() && (value.first() == '"' || value.first() == '\'')) {
        return value.substring(1, value.lastIndex)
    }
    return value
}

private fun oneLine(value: String): String = value.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")

private fun tagsIssue(tags: List<String>): String? {
    if (tags.size > PromptDocument.TAGS_MAX) {
        return text(R.string.maple_library_err_tags_too_many, "标签最多 %1\$d 个", PromptDocument.TAGS_MAX)
    }
    val long = tags.firstOrNull { it.length > PromptDocument.TAG_MAX } ?: return null
    return text(R.string.maple_library_err_tag_too_long, "标签“%1\$s”超过 %2\$d 个字", long.take(20), PromptDocument.TAG_MAX)
}

private fun languageIssue(language: String): String? =
    if (LanguageRegex.matches(language)) null else text(R.string.maple_library_err_language, "语言格式不对：%1\$s", language)

private fun controlIssue(vararg values: String): String? =
    if (values.any { ControlRegex.containsMatchIn(it) }) {
        text(R.string.maple_library_err_control_chars, "内容里有不可见的控制字符")
    } else {
        null
    }

private fun text(@StringRes resId: Int, fallback: String, vararg args: Any): String = AppStrings.get(resId, fallback, *args)

private fun fail(@StringRes resId: Int, fallback: String, vararg args: Any): Nothing =
    throw LibraryFormatException(text(resId, fallback, *args))
