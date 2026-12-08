package io.github.mangi.eta.data.share

import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.account.MapleAccountMessages
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl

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
        val body = publishBody(document, expiry)
        return MapleAppApi.call("POST", "/api/app/share", body) { data -> decodeLink(data) }
    }

    internal fun publishBody(document: SharedChatDocument, expiry: MapleShareExpiry): String {
        val title = document.title.trim().ifBlank { AppStrings.get(R.string.action_new_conversation, "新对话") }
        val boundedTitle = title.substring(0, title.offsetByCodePoints(0, minOf(200, title.codePointCount(0, title.length))))
        return MapleAppApi.json.encodeToString(
            PublishShareRequest.serializer(),
            PublishShareRequest(boundedTitle, ConversationShareCodec.FORMAT, document.messages, expiry.seconds),
        )
    }

    suspend fun list(): MapleAppResult<List<MapleShareLink>> =
        MapleAppApi.call("GET", "/api/app/share") { data ->
            val array = when (data) {
                is JsonArray -> data
                is JsonObject -> data["items"] as? JsonArray ?: JsonArray(emptyList())
                else -> JsonArray(emptyList())
            }
            array.map(::decodeLink)
        }

    suspend fun revoke(id: String): MapleAppResult<Unit> =
        MapleAppApi.call("DELETE", "/api/app/share/$id") { }

    internal fun decodeLink(data: JsonElement?): MapleShareLink {
        val link = MapleAppApi.json.decodeFromJsonElement(MapleShareLink.serializer(), requireNotNull(data) { MapleAccountMessages.invalidResponse(200) })
        val base = MapleBrand.ACCOUNT_BASE_URL.toHttpUrl()
        val resolved = requireNotNull(base.resolve(link.url)) { MapleAccountMessages.invalidResponse(200) }
        require(resolved.scheme == base.scheme && resolved.host == base.host && resolved.port == base.port && resolved.encodedPath.startsWith("/s/")) {
            MapleAccountMessages.invalidResponse(200)
        }
        return link.copy(url = resolved.toString())
    }
}
