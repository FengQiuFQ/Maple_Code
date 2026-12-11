package io.github.mangi.eta.agent.lore

import io.github.mangi.eta.agent.roleplay.CharacterCardCodec
import io.github.mangi.eta.agent.roleplay.CharacterCardPng
import io.github.mangi.eta.data.lore.ContextExtensionsRepository
import io.github.mangi.eta.data.lore.LoreBook
import io.github.mangi.eta.data.lore.LoreEntry
import io.github.mangi.eta.data.lore.LorePosition
import io.github.mangi.eta.data.lore.LoreRole
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/**
 * 世界书的导入与导出。
 *
 * 导入接受：SillyTavern 世界书文件（entries 是以编号为键的对象）、角色卡里的 character_book
 * （entries 是数组，也接受整张角色卡 JSON 或 PNG），以及本应用导出的文件。
 * 导出为 SillyTavern 世界书格式，额外字段（优先级、正则开关）放在条目里，其他应用会忽略它们。
 */
internal object LoreBookCodec {
    const val MAX_IMPORT_BYTES = 8 * 1024 * 1024
    private const val FORMAT = "maple-lorebook"

    enum class Problem { EMPTY, TOO_LARGE, NOT_JSON, NO_BOOK, NO_ENTRIES, TOO_MANY_ENTRIES }

    class ImportException(val problem: Problem) : IllegalArgumentException(problem.name)

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val prettyJson = Json { prettyPrint = true }

    fun decode(bytes: ByteArray, fallbackName: String): LoreBook {
        if (bytes.isEmpty()) throw ImportException(Problem.EMPTY)
        if (bytes.size > MAX_IMPORT_BYTES) throw ImportException(Problem.TOO_LARGE)
        if (CharacterCardPng.isPng(bytes)) {
            val card = runCatching { CharacterCardCodec.decodeBytes(bytes) }.getOrElse { throw ImportException(Problem.NO_BOOK) }
            val book = card.characterBook ?: throw ImportException(Problem.NO_BOOK)
            return fromObject(book, book.text("name").ifBlank { card.name.ifBlank { fallbackName } })
        }
        val text = bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")
        if (text.isBlank()) throw ImportException(Problem.EMPTY)
        val root = runCatching { json.parseToJsonElement(text) }.getOrNull() as? JsonObject
            ?: throw ImportException(Problem.NOT_JSON)
        val book = locateBook(root) ?: throw ImportException(Problem.NO_BOOK)
        val name = book.text("name").ifBlank { cardName(root).ifBlank { fallbackName } }
        return fromObject(book, name)
    }

    /** 整张角色卡（V2/V3）或直接的世界书对象。 */
    private fun locateBook(root: JsonObject): JsonObject? {
        if (root["entries"] != null) return root
        val data = root["data"] as? JsonObject
        (data?.get("character_book") as? JsonObject)?.let { return it }
        (root["character_book"] as? JsonObject)?.let { return it }
        return null
    }

    private fun cardName(root: JsonObject): String =
        (root["data"] as? JsonObject)?.text("name").orEmpty().ifBlank { root.text("name") }

    private fun fromObject(book: JsonObject, name: String): LoreBook {
        val rawEntries: List<JsonObject> = when (val entries = book["entries"]) {
            is JsonArray -> entries.mapNotNull { it as? JsonObject }
            is JsonObject -> entries.entries
                .sortedWith(compareBy({ it.key.toIntOrNull() ?: Int.MAX_VALUE }, { it.key }))
                .mapNotNull { it.value as? JsonObject }
            else -> emptyList()
        }
        if (rawEntries.isEmpty()) throw ImportException(Problem.NO_ENTRIES)
        if (rawEntries.size > ContextExtensionsRepository.MAX_ENTRIES_PER_BOOK) throw ImportException(Problem.TOO_MANY_ENTRIES)
        val entries = rawEntries.mapNotNull(::entryFrom)
        if (entries.isEmpty()) throw ImportException(Problem.NO_ENTRIES)
        val extensions = book["extensions"] as? JsonObject
        return LoreBook(
            id = UUID.randomUUID().toString(),
            name = name.take(MAX_NAME_CHARS),
            description = book.text("description").take(MAX_DESCRIPTION_CHARS),
            enabled = true,
            scanDepth = (book.int("scan_depth") ?: extensions?.int("scan_depth") ?: LoreBook.DEFAULT_SCAN_DEPTH)
                .coerceIn(0, LoreBook.MAX_SCAN_DEPTH),
            tokenBudget = (book.int("token_budget") ?: 0).coerceAtLeast(0),
            recursive = book.bool("recursive_scanning") ?: false,
            entries = entries,
        )
    }

    private fun entryFrom(raw: JsonObject): LoreEntry? {
        val extensions = raw["extensions"] as? JsonObject ?: JsonObject(emptyMap())
        val content = raw.text("content")
        val keys = raw.strings("keys").ifEmpty { raw.strings("key") }
        val secondary = raw.strings("secondary_keys").ifEmpty { raw.strings("keysecondary") }
        val constant = raw.bool("constant") ?: false
        if (content.isBlank() && keys.isEmpty() && !constant) return null
        // SillyTavern 用 disable，角色卡用 enabled。
        val enabled = raw.bool("enabled") ?: raw.bool("disable")?.not() ?: true
        val caseSensitive = raw.bool("case_sensitive") ?: raw.bool("caseSensitive")
            ?: extensions.bool("case_sensitive") ?: false
        val explicitRegex = raw.bool("useRegex") ?: raw.bool("use_regex")
        val slashedKeys = (keys + secondary).any(::isSlashedRegex)
        val (position, depth, role) = positionOf(raw, extensions)
        return LoreEntry(
            id = UUID.randomUUID().toString(),
            name = raw.text("comment").ifBlank { raw.text("name") }.take(MAX_NAME_CHARS),
            keys = keys.map(String::trim).filter(String::isNotEmpty),
            secondaryKeys = secondary.map(String::trim).filter(String::isNotEmpty),
            selective = (raw.bool("selective") ?: false) && secondary.isNotEmpty(),
            content = content.take(ContextExtensionsRepository.MAX_ENTRY_CHARS),
            enabled = enabled,
            constant = constant,
            useRegex = explicitRegex == true || (explicitRegex != false && slashedKeys),
            caseSensitive = caseSensitive,
            position = position,
            depth = depth,
            role = role,
            priority = raw.int("priority") ?: 0,
            order = raw.int("insertion_order") ?: raw.int("order") ?: LoreEntry.DEFAULT_ORDER,
            scanDepth = (raw.int("scanDepth") ?: extensions.int("scan_depth"))?.coerceIn(0, LoreBook.MAX_SCAN_DEPTH),
        )
    }

    /**
     * SillyTavern 的数字位置：0 角色设定前、1 角色设定后、2/3 作者注释前后、4 按深度、5/6 示例对话前后。
     * 本应用没有作者注释与示例对话区，2/3 按默认深度插入对话，5/6 放到系统提示之后。
     */
    private fun positionOf(raw: JsonObject, extensions: JsonObject): Triple<LorePosition, Int, LoreRole> {
        val depth = (raw.int("depth") ?: extensions.int("depth") ?: LoreEntry.DEFAULT_DEPTH).coerceIn(0, LoreEntry.MAX_DEPTH)
        val role = when (raw.int("role") ?: extensions.int("role")) {
            1 -> LoreRole.USER
            2 -> LoreRole.ASSISTANT
            else -> LoreRole.SYSTEM
        }
        (raw["position"] as? JsonPrimitive)?.contentOrNull?.let { text ->
            LorePosition.entries.firstOrNull { it.name == text }?.let { return Triple(it, depth, role) }
            when (text) {
                "before_char" -> return Triple(LorePosition.SYSTEM_START, depth, role)
                "after_char" -> return Triple(LorePosition.SYSTEM_END, depth, role)
            }
        }
        val numeric = raw.int("position") ?: extensions.int("position")
        return when (numeric) {
            0 -> Triple(LorePosition.SYSTEM_START, depth, role)
            2, 3 -> Triple(LorePosition.AT_DEPTH, depth, LoreRole.SYSTEM)
            4 -> Triple(LorePosition.AT_DEPTH, depth, role)
            else -> Triple(LorePosition.SYSTEM_END, depth, role)
        }
    }

    fun encode(book: LoreBook): String {
        val root = buildJsonObject {
            put("format", FORMAT)
            put("name", book.name)
            put("description", book.description)
            put("scan_depth", book.scanDepth)
            put("token_budget", book.tokenBudget)
            put("recursive_scanning", book.recursive)
            put("entries", buildJsonObject {
                book.entries.forEachIndexed { index, entry ->
                    put(index.toString(), encodeEntry(index, entry))
                }
            })
        }
        return prettyJson.encodeToString(JsonObject.serializer(), root)
    }

    private fun encodeEntry(index: Int, entry: LoreEntry): JsonObject = buildJsonObject {
        fun exportKey(key: String) = if (entry.useRegex && !isSlashedRegex(key)) {
            "/$key/" + if (entry.caseSensitive) "" else "i"
        } else {
            key
        }
        put("uid", index)
        put("comment", entry.name)
        put("key", buildJsonArray { entry.keys.forEach { add(JsonPrimitive(exportKey(it))) } })
        put("keysecondary", buildJsonArray { entry.secondaryKeys.forEach { add(JsonPrimitive(exportKey(it))) } })
        put("selective", entry.selective)
        put("content", entry.content)
        put("constant", entry.constant)
        put("disable", !entry.enabled)
        put("order", entry.order)
        put("priority", entry.priority)
        put("position", when (entry.position) {
            LorePosition.SYSTEM_START -> 0
            LorePosition.SYSTEM_END -> 1
            LorePosition.AT_DEPTH -> 4
        })
        put("depth", entry.depth)
        put("role", when (entry.role) {
            LoreRole.SYSTEM -> 0
            LoreRole.USER -> 1
            LoreRole.ASSISTANT -> 2
        })
        put("caseSensitive", entry.caseSensitive)
        put("useRegex", entry.useRegex)
        val entryScanDepth = entry.scanDepth
        if (entryScanDepth != null) put("scanDepth", entryScanDepth) else put("scanDepth", JsonNull)
    }

    fun suggestedFileName(book: LoreBook): String =
        book.name.replace(UNSAFE_FILE_CHARS, "_").trim('_', ' ').ifBlank { "lorebook" }.take(64) + ".json"

    private fun isSlashedRegex(key: String): Boolean {
        val trimmed = key.trim()
        val slash = trimmed.lastIndexOf('/')
        return trimmed.length > 2 && trimmed.startsWith('/') && slash > 0 &&
            trimmed.substring(slash + 1).all { it in "gimsuy" }
    }

    private fun JsonObject.text(key: String): String = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.int(key: String): Int? = (get(key) as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toDoubleOrNull()?.toInt() }
    private fun JsonObject.bool(key: String): Boolean? = (get(key) as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.strings(key: String): List<String> = when (val value: JsonElement? = get(key)) {
        is JsonArray -> value.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        is JsonPrimitive -> value.contentOrNull?.split(',')?.map(String::trim)?.filter(String::isNotEmpty).orEmpty()
        else -> emptyList()
    }

    private const val MAX_NAME_CHARS = 120
    private const val MAX_DESCRIPTION_CHARS = 2_000
    private val UNSAFE_FILE_CHARS = Regex("""[\\/:*?"<>|\s]+""")
}
