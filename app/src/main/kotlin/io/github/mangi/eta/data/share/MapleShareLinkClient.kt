package io.github.mangi.eta.data.share

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

@Serializable
data class MapleShareLink(
    val id: String,
    val url: String,
    val title: String = "",
    @SerialName("created_at")
    val createdAt: Long = 0L,
    @SerialName("expires_at")
    val expiresAt: Long = 0L,
    val views: Long = 0L,
)

@Serializable
private data class PublishShareRequest(
    val title: String,
    val format: String,
    val messages: List<SharedChatMessage>,
    @SerialName("expires_in")
    val expiresIn: Long,
)

/** 有效期选项，与 docs/MAPLE_AI_BACKEND.md §3.7 一致；0 表示永久。 */
enum class MapleShareExpiry(val seconds: Long) {
    DAY(86_400L),
    WEEK(604_800L),
    MONTH(2_592_000L),
    NEVER(0L),
}

/** Maple_AI 会话分享链接（§3.7）。服务端没有提供该接口时返回 [MapleAppResult.Unavailable]。 */
object MapleShareLinkClient {
    suspend fun publish(document: SharedChatDocument, expiry: MapleShareExpiry): MapleAppResult<MapleShareLink> {
        val body = MapleAppApi.json.encodeToString(
            PublishShareRequest.serializer(),
            PublishShareRequest(document.title, ConversationShareCodec.FORMAT, document.messages, expiry.seconds),
        )
        return MapleAppApi.call("POST", "/api/app/share", body) { data -> decodeLink(data) }
    }

    suspend fun list(): MapleAppResult<List<MapleShareLink>> =
        MapleAppApi.call("GET", "/api/app/share") { data ->
            val array = when (data) {
                is JsonArray -> data
                is JsonObject -> data["items"] as? JsonArray ?: JsonArray(emptyList())
                else -> JsonArray(emptyList())
            }
            MapleAppApi.json.decodeFromJsonElement(ListSerializer(MapleShareLink.serializer()), array)
        }

    suspend fun revoke(id: String): MapleAppResult<Unit> =
        MapleAppApi.call("DELETE", "/api/app/share/$id") { }

    private fun decodeLink(data: JsonElement?): MapleShareLink =
        MapleAppApi.json.decodeFromJsonElement(MapleShareLink.serializer(), requireNotNull(data) { "data=null" })
}
