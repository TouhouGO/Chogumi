package io.github.touhougo.chogumi.core.network.api

import io.github.touhougo.chogumi.core.foundation.Failure
import io.github.touhougo.chogumi.core.foundation.FailureException
import io.github.touhougo.chogumi.core.network.model.web.DollarsReactionRow
import io.github.touhougo.chogumi.core.network.model.web.DollarsRow
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal fun invalidRoom(): Nothing = throw FailureException(Failure.BadResponse)

internal fun JsonObject.scalar(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull

internal fun roomJson(text: String) = try {
    Json.parseToJsonElement(text)
} catch (_: SerializationException) {
    invalidRoom()
}

internal fun dollarsRowsOf(body: String, component: Boolean = false): List<DollarsRow> {
    val json = roomJson(body)
    if (!component && json == JsonNull) return emptyList()
    val records = if (component && json is JsonObject) json["messages"] else json
    return (records as? JsonArray ?: invalidRoom()).map {
        val obj = it as? JsonObject ?: invalidRoom()
        val room = if (component) (obj.scalar("db_id") ?: obj.scalar("id"))?.toLongOrNull()?.takeIf { n -> n > 0 } ?: invalidRoom() else null
        val raw = obj.scalar(if (component) "bangumi_id" else "id")
        val id = raw?.takeUnless(String::isBlank) ?: room?.let { n -> "rd-$n" } ?: invalidRoom()
        val deleted = component && obj.scalar("is_deleted") in listOf("true", "1")
        val text = obj[if (component) "message" else "msg"] as? JsonPrimitive
        val reactions = (obj["reactions"] as? JsonArray).orEmpty().mapNotNull { item ->
            val r = item as? JsonObject ?: return@mapNotNull null
            val user = r.scalar("user_id")?.toIntOrNull() ?: return@mapNotNull null
            val emoji = r.scalar("emoji")?.takeIf { value -> value.length in 1..40 } ?: return@mapNotNull null
            user to DollarsReactionRow(emoji, r.scalar("nickname").orEmpty(), r.scalar("avatar").orEmpty())
        }.toMap()
        DollarsRow(
            id, obj.scalar("uid")?.toIntOrNull()?.takeIf { n -> n >= 0 } ?: invalidRoom(),
            obj.scalar("nickname").orEmpty(), obj.scalar("avatar").orEmpty(),
            obj.scalar("timestamp")?.toLongOrNull()?.takeIf { n -> n in 1..Long.MAX_VALUE / 1000 } ?: invalidRoom(),
            if (deleted) "" else text?.takeIf { value -> value.isString }?.content ?: invalidRoom(),
            obj.scalar("is_html") in listOf("true", "1"), room, obj.scalar("reply_to_id")?.toLongOrNull(), reactions, deleted,
            edited = component && !deleted && !obj.scalar("edited_at").isNullOrBlank(),
        )
    }
}
