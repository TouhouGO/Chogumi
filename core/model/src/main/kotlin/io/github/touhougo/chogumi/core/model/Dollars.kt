package io.github.touhougo.chogumi.core.model

import java.security.MessageDigest

/** id 是原站编号。roomId 是 Re:Dollars 的记录号，回复、回应只能使用后者。 */
data class DollarsMessage(
    val id: String,
    val uid: Int,
    val nickname: String,
    val avatar: String?,
    val timestamp: Long,
    val body: String,
    val mine: Boolean,
    val roomId: Long? = null,
    val parent: Long? = null,
    val reactions: Map<Int, String> = emptyMap(),
    val removed: Boolean = false,
) {
    val key: String = MessageDigest.getInstance("SHA-256")
        .digest("$timestamp:$uid:${id.length}:$id:$body".toByteArray()).toHexString()
    val name: String get() = userDisplayNameOf(username = "", nickname = nickname, uid = uid)
    val userKey: String? get() = userKeyOrNull(username = null, uid = uid)
    val replyTo = parent ?: quote.find(body)?.groupValues?.get(1)?.toLongOrNull()
    val content = body.replaceFirst(quote, "").trim()
    val masked = content.contains("[mask]", ignoreCase = true)
    val media = attachment.containsMatchIn(content)
    val audioUrl = if (masked) null else audio.find(content)?.groupValues?.get(1)
    val displayBody = if (audioUrl == null) content else content.replaceFirst(audio, "").trim()
    val subject = if (masked) null else subjectLink.find(content)?.groupValues?.get(1)?.toIntOrNull()
    val preview: String get() = when {
        removed -> "消息已移除"
        masked -> "[剧透内容已隐藏]"
        else -> userTag.replace(attachment.replace(content, "[媒体]")) { "@" + it.groupValues[1] }.take(160)
    }

    fun mentions(viewer: Int): Boolean = viewer > 0 && content.contains("[user=$viewer]", ignoreCase = true)

    companion object {
        private val userTag = Regex("""\[user=[^\]]+]([\s\S]*?)\[/user]""", RegexOption.IGNORE_CASE)
        private val quote = Regex("""^\s*\[quote=(\d+)]\[/quote]""", RegexOption.IGNORE_CASE)
        private val audio = Regex("""\[audio](https://[^\s\[\]]+)\[/audio]""", RegexOption.IGNORE_CASE)
        private val attachment = Regex("""\[(img|photo|audio|video|sticker|emoji)(?:=[^\]]+)?][\s\S]*?\[/\1]""", RegexOption.IGNORE_CASE)
        private val subjectLink = Regex("""(?:https?://(?:bgm\.tv|bangumi\.tv|chii\.in)/subject/|\[subject(?:=|]))(\d+)""")
    }
}

data class DollarsHistory(
    val messages: List<DollarsMessage> = emptyList(),
    val connected: Boolean = false,
    val oldestReached: Boolean = false,
) {
    val since: Long get() = ((messages.lastOrNull()?.timestamp ?: 0L) - 1).coerceAtLeast(0)
    val cursor: Long? get() = messages.mapNotNull { it.roomId }.maxOrNull()

    fun resolve(id: Long): DollarsMessage? = messages.firstOrNull { it.roomId == id }?.takeUnless { it.removed }

    fun merge(batch: List<DollarsMessage>, older: Boolean = false): DollarsHistory {
        if (batch.isEmpty()) return this
        val rows = messages.toMutableList()
        val byKey = rows.withIndex().associateTo(mutableMapOf()) { it.value.key to it.index }
        val byRoom = rows.withIndex().mapNotNull { (i, row) -> row.roomId?.let { it to i } }.toMap().toMutableMap()
        for (row in batch) {
            val i = row.roomId?.let(byRoom::get) ?: byKey[row.key]
            if (i == null) {
                byKey[row.key] = rows.size
                row.roomId?.let { byRoom[it] = rows.size }
                rows.add(row)
            } else if (row.roomId != null) {
                byKey.remove(rows[i].key)
                rows[i] = row
                byKey[row.key] = i
                byRoom[row.roomId] = i
            }
        }
        val sorted = rows.sortedBy { it.timestamp }
        val next = if (older) sorted else sorted.takeLast(maxOf(500, messages.size))
        return if (next == messages) this else copy(messages = next)
    }

    fun confirms(previous: DollarsHistory, text: String): Boolean {
        val known = previous.messages.mapTo(mutableSetOf()) { it.key }
        return messages.any { it.mine && !it.removed && it.body.trim() == text.trim() && it.key !in known }
    }
}
