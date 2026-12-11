package io.github.mangi.eta.agent.model.catalog

import org.json.JSONObject

/** 复用当前会话历史检索，conversation_id 由 Runtime 校验用户引用。 */
internal object AgentConversationToolCatalog {
    const val READ_HISTORY = "conversation_history"

    fun schema(): JSONObject = AgentToolSchema.function(
        name = READ_HISTORY,
        description = "检索或展开会话的完整脱敏历史（包含已被上下文压缩归档折叠的早期消息）。" +
            "省略 conversation_id 读取当前会话；用户消息以 [对话名](maplecode://conversation/ID) 引用其他会话时，" +
            "传该 ID 读取引用内容，不根据名称猜测内容。conversation_id 必须来自用户消息中的引用。" +
            "传 query 时按关键词检索并返回命中片段与 message_index、offset、total_chars；" +
            "省略 query 时按 message_index 和 offset 按需展开指定消息原文或顺序分页读取。沿 next_message_index 和 next_offset 继续，" +
            "续读固定同一份历史，从零开始可刷新；不要把分页片段误认为完整历史。敏感工具原文和瞬时图片不在持久历史中。",
        parameters = JSONObject().put("type", "object").put("properties", JSONObject()
            .put("conversation_id", JSONObject().put("type", "string").put("description", "用户引用的对话 ID；省略时为当前会话"))
            .put("query", JSONObject().put("type", "string").put("maxLength", 500))
            .put("message_index", JSONObject().put("type", "integer").put("minimum", 0))
            .put("offset", JSONObject().put("type", "integer").put("minimum", 0))
            .put("max_chars", JSONObject().put("type", "integer").put("minimum", 256).put("maximum", 8000))),
    )
}
