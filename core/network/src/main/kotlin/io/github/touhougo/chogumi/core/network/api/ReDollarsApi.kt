package io.github.touhougo.chogumi.core.network.api

import io.github.touhougo.chogumi.core.foundation.Failure
import io.github.touhougo.chogumi.core.foundation.FailureException
import io.github.touhougo.chogumi.core.network.model.web.DollarsRow
import io.github.touhougo.chogumi.core.network.OkHttpCustomizer
import io.ktor.client.HttpClient
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.get
import io.ktor.client.request.delete
import io.ktor.client.request.put
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.utils.io.readAvailable
import java.io.ByteArrayOutputStream
import java.net.URI
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** 无 Cookie、无自动认证、不跟随重定向的线路客户端。只接收本次显式授权的组件令牌。 */
class ReDollarsApi(private val client: HttpClient, customizers: List<OkHttpCustomizer> = emptyList()) {
    val presence = DollarsPresence(customizers)
    private val base = "https://rd.ry.mk/api/v1"

    private suspend fun HttpResponse.checked(): String {
        if (status.value !in 200..299) throw FailureException(Failure.Http(status.value))
        return bodyAsText()
    }

    suspend fun timeline(after: Long?, before: Long?): List<DollarsRow> {
        val response = client.get("$base/messages") {
            parameter("limit", 100)
            before?.let { parameter("before_id", it) }
            after?.let { parameter("since_db_id", it) }
        }
        return dollarsRowsOf(response.checked(), component = true)
    }

    /** 用授权弹窗的一次结果换取组件专用令牌。网页会话和图片上传都不使用弹窗返回的凭据。 */
    suspend fun exchange(token: String, viewer: Int): String {
        val response = client.post("$base/auth/token-login") {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("token", token) }.toString())
        }
        val result = roomJson(response.checked()) as? JsonObject ?: invalidRoom()
        if (result.scalar("status") != "true" || (result["user"] as? JsonObject)?.scalar("id")?.toIntOrNull() != viewer) invalidRoom()
        return result.scalar("token")?.takeIf { it.isNotBlank() && it.none(Char::isWhitespace) } ?: invalidRoom()
    }

    suspend fun authorize(token: String, viewer: Int): String {
        val result = roomJson(client.get("$base/auth/me") { bearerAuth(token) }.checked()) as? JsonObject ?: invalidRoom()
        val user = result["user"] as? JsonObject
        if (result.scalar("status") != "true" || user?.scalar("id")?.toIntOrNull() != viewer) invalidRoom()
        return user.scalar("nickname").orEmpty()
    }

    suspend fun edit(id: Long, content: String, token: String) {
        if (id <= 0 || content.isBlank()) invalidRoom()
        val response = client.put("$base/messages/$id") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("content", content.trim()) }.toString())
        }
        if ((roomJson(response.checked()) as? JsonObject)?.scalar("status") != "true") invalidRoom()
    }

    suspend fun withdraw(id: Long, token: String) {
        if (id <= 0) invalidRoom()
        val response = client.delete("$base/messages/$id") { bearerAuth(token) }
        if ((roomJson(response.checked()) as? JsonObject)?.scalar("status") != "true") invalidRoom()
    }

    suspend fun react(id: Long, viewer: Int, nickname: String, emoji: String, token: String) {
        val result = client.post("$base/messages/$id/reactions") {
            bearerAuth(token)
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("user_id", viewer)
                put("nickname", nickname)
                put("emoji", emoji)
            }.toString())
        }
        if ((roomJson(result.checked()) as? JsonObject)?.scalar("status") != "true") invalidRoom()
    }

    suspend fun voice(address: String): ByteArray {
        val url = URI(address)
        if (url.scheme != "https" || url.host !in setOf("rd.ry.mk", "up.ry.mk") ||
            url.userInfo != null || url.port != -1) invalidRoom()
        return client.prepareGet(address).execute { response ->
            if (response.status.value !in 200..299) invalidRoom()
            val channel = response.bodyAsChannel()
            val data = ByteArrayOutputStream()
            val buffer = ByteArray(32 * 1024)
            while (true) {
                val length = channel.readAvailable(buffer)
                if (length < 0) break
                if (data.size() + length > 4 * 1024 * 1024) invalidRoom()
                data.write(buffer, 0, length)
            }
            if (data.size() == 0) invalidRoom()
            data.toByteArray()
        }
    }

    suspend fun upload(bytes: ByteArray, audio: Boolean, token: String?): String {
        val host = "https://up.ry.mk"
        val field = if (audio) "file" else "image"
        val filename = if (audio) "voice.m4a" else "photo.jpg"
        val response = client.post("$host/api/upload" + if (audio) "/file" else "") {
            if (!audio && token != null && token.count { it == '.' } == 2) bearerAuth(token)
            setBody(MultiPartFormDataContent(formData {
                append(field, bytes, Headers.build {
                    append(HttpHeaders.ContentType, if (audio) "audio/mp4" else "image/jpeg")
                    append(HttpHeaders.ContentDisposition, "filename=\"$filename\"")
                })
            }))
        }
        val data = roomJson(response.checked()) as? JsonObject ?: invalidRoom()
        if (data.scalar("status") == "false") invalidRoom()
        val nested = data["data"] as? JsonObject
        val links = (nested?.get("links") ?: data["links"]) as? JsonObject
        val raw = data.scalar("url") ?: data.scalar("imageUrl") ?: data.scalar("fileUrl") ?: data.scalar("image_url")
            ?: nested?.scalar("url") ?: nested?.scalar("path") ?: links?.scalar("url") ?: invalidRoom()
        val url = if (raw.startsWith('/')) host + raw else raw
        if (!url.matches(Regex("""https://[^\s\[\]]+"""))) invalidRoom()
        val tag = if (audio) "audio" else "img"
        return "[$tag]$url[/$tag]"
    }
}
