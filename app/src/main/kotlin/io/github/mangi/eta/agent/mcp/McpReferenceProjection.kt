package io.github.mangi.eta.agent.mcp

import org.json.JSONArray
import org.json.JSONObject

/** 服务器引用只解析本轮输入；以冻结目录解析精确 ID，不改变全局启用项或执行权限。 */
internal class McpReferenceProjection(private val snapshot: McpRunSnapshot) {
    private val additions = mutableMapOf<String, String>()

    fun requestedTools(text: String): Set<String> {
        val ids = serverIds(text)
        return snapshot.tools.filter { it.server.id in ids }.mapTo(linkedSetOf()) { it.modelName }
    }

    fun bind(messageId: String, text: String) {
        val ids = serverIds(text)
        if (ids.isEmpty()) return
        additions[messageId] = buildString {
            for (id in ids) {
                val tools = snapshot.tools.filter { it.server.id == id }
                if (tools.isEmpty()) {
                    appendLine("本轮引用的 MCP 服务器 $id 没有可用工具；不要编造调用结果。")
                } else {
                    appendLine("本轮用户指定 MCP 服务器「${tools.first().server.name}」（ID: $id）。按请求调用以下已启用工具：")
                    for (tool in tools) appendLine("${tool.modelName}: ${tool.definition.description.take(240)}")
                    appendLine("未直接声明的工具先用 tool_search(names=[精确工具名]) 获取参数，再用 tool_invoke 调用。")
                }
            }
        }.take(24_000)
    }

    fun project(source: JSONArray): JSONArray {
        if (additions.isEmpty()) return source
        return JSONArray().also { out ->
            for (i in 0 until source.length()) {
                val original = source.getJSONObject(i)
                val extra = additions[original.optString("_eta_message_id")]
                if (extra == null || original.optString("role") != "user") {
                    out.put(original)
                    continue
                }
                val message = JSONObject(original.toString())
                val parts = message.optJSONArray("content")
                if (parts == null) message.put("content", message.optString("content") + "\n\n" + extra)
                else parts.put(JSONObject().put("type", "text").put("text", extra))
                out.put(message)
            }
        }
    }

    companion object {
        private val marker = Regex("""(?<!\S)\[mcp:([^\[\]\r\n]{1,255})]""")
        private val slash = Regex("""(?<!\S)/mcp:([\p{L}\p{N}_-]+)(?=\s|$)""")
        fun serverIds(text: String): Set<String> =
            (marker.findAll(text) + slash.findAll(text)).map { it.groupValues[1] }.take(16).toSet()
        fun reference(id: String) = "[mcp:$id]"
    }
}
