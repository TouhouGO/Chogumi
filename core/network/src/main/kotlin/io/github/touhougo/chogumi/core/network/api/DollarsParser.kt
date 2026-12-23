package io.github.touhougo.chogumi.core.network.api

import io.github.touhougo.chogumi.core.foundation.Failure
import io.github.touhougo.chogumi.core.foundation.FailureException
import io.github.touhougo.chogumi.core.network.model.web.DollarsRow
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** 无新消息是 JSON null。不能把登录页、畸形行当空批次并推进游标。 */
internal fun dollarsRowsOf(body: String): List<DollarsRow> {
    val data = try {
        Json.parseToJsonElement(body)
    } catch (_: SerializationException) {
        invalidDollarsResponse()
    }
    if (data == JsonNull) return emptyList()
    return (data as? JsonArray ?: invalidDollarsResponse()).map { element ->
        val row = element as? JsonObject ?: invalidDollarsResponse()
        fun field(name: String) = (row[name] as? JsonPrimitive)?.contentOrNull
        DollarsRow(
            id = field("id")?.takeIf { it.isNotBlank() } ?: invalidDollarsResponse(),
            // Bangumi娘使用 UID 0。缺失或损坏的 UID 仍是协议错误。
            uid = field("uid")?.toIntOrNull()?.takeIf { it >= 0 } ?: invalidDollarsResponse(),
            nickname = field("nickname").orEmpty(),
            avatar = field("avatar").orEmpty(),
            timestamp = field("timestamp")?.toLongOrNull()?.takeIf { it in 1..Long.MAX_VALUE / 1000 } ?: invalidDollarsResponse(),
            message = (row["msg"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: invalidDollarsResponse(),
            isHtml = field("is_html") in setOf("true", "1"),
        )
    }
}

private fun invalidDollarsResponse(): Nothing = throw FailureException(Failure.BadResponse)
