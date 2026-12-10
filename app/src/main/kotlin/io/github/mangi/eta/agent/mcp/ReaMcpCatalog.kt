package io.github.mangi.eta.agent.mcp

import io.github.mangi.eta.data.model.McpServerSetting
import io.github.mangi.eta.data.model.McpToolDefinition
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

internal enum class McpRunOperation { DIRECT, CATALOG_SEARCH, CATALOG_CALL }

/** 将大目录保留在本机，模型只接收检索和调用入口；两者都使用本次运行冻结的权限。 */
internal object ReaMcpCatalog {
    const val SEARCH = "rea_search_tools"
    const val CALL = "rea_call_tool"
    private const val MAX_RESULTS = 8
    private const val MAX_RESULT_BYTES = 48 * 1024

    fun project(server: McpServerSetting, bearerToken: String?): List<McpRunTool> {
        if (server.activeTools.isEmpty()) return emptyList()
        return listOf(
            McpRunTool(
                SEARCH, server,
                McpToolDefinition(
                    name = SEARCH,
                    description = "Search enabled local analysis tools by name or English keywords before calling rea_call_tool. Returns exact tool names and input schemas. An empty query lists the catalog; offset pages through results. Only enabled tools are searchable.",
                    inputSchemaJson = """{"type":"object","properties":{"query":{"type":"string","maxLength":512},"limit":{"type":"integer","minimum":1,"maximum":8},"offset":{"type":"integer","minimum":0}},"additionalProperties":false}""",
                ),
                bearerToken, McpRunOperation.CATALOG_SEARCH,
            ),
            McpRunTool(
                CALL, server,
                McpToolDefinition(
                    name = CALL,
                    description = "Call one enabled local analysis tool using its exact name and JSON object arguments from rea_search_tools. Disabled or unknown tools are rejected. Paths refer to the Linux environment, including /workspace.",
                    inputSchemaJson = """{"type":"object","properties":{"name":{"type":"string","minLength":1},"arguments":{"type":"object"}},"required":["name","arguments"],"additionalProperties":false}""",
                ),
                bearerToken, McpRunOperation.CATALOG_CALL,
            ),
        )
    }

    fun search(server: McpServerSetting, arguments: JSONObject): JSONObject {
        val query = arguments.optString("query").also { require(it.length <= 512) { "query exceeds 512 characters" } }
        val limit = arguments.optInt("limit", 5).also { require(it in 1..MAX_RESULTS) { "limit must be 1..8" } }
        val offset = arguments.optInt("offset", 0).also { require(it >= 0) { "offset must be nonnegative" } }
        val normalized = query.lowercase(Locale.ROOT).trim()
        val terms = normalized.split(Regex("[^\\p{L}\\p{N}_-]+")).filter(String::isNotBlank)
        val matches = server.activeTools.mapNotNull { tool ->
            val name = tool.name.lowercase(Locale.ROOT)
            val text = "$name ${tool.title} ${tool.description}".lowercase(Locale.ROOT)
            if (terms.any { it !in text }) return@mapNotNull null
            val score = when {
                normalized.isNotEmpty() && name == normalized -> 3
                normalized.isNotEmpty() && normalized in name -> 2
                else -> 1
            }
            tool to score
        }.sortedWith(compareByDescending<Pair<McpToolDefinition, Int>> { it.second }.thenBy { it.first.name })
        val results = JSONArray()
        var bytes = 0
        for ((tool) in matches.drop(offset).take(limit)) {
            val item = JSONObject()
                .put("name", tool.name)
                .put("title", tool.title)
                .put("description", tool.description)
                .put("input_schema", JSONObject(tool.inputSchemaJson))
            val size = item.toString().toByteArray().size
            if (bytes + size > MAX_RESULT_BYTES && results.length() > 0) break
            require(size <= MAX_RESULT_BYTES) { "tool schema exceeds the catalog response budget" }
            results.put(item)
            bytes += size
        }
        val next = offset + results.length()
        return JSONObject().put("ok", true).put("total", matches.size).put("tools", results).apply {
            if (next < matches.size) put("next_offset", next)
        }
    }

    fun resolveCall(tool: McpRunTool, arguments: JSONObject): Pair<McpRunTool, JSONObject> {
        val name = arguments.optString("name")
        val definition = requireNotNull(tool.server.activeTools.firstOrNull { it.name == name }) {
            "Tool is not enabled in this run: $name"
        }
        val input = requireNotNull(arguments.optJSONObject("arguments")) { "arguments must be a JSON object" }
        return McpRunTool(name, tool.server, definition, tool.bearerToken) to input
    }
}
