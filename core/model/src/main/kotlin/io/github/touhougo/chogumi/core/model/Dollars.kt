package io.github.touhougo.chogumi.core.model

import java.security.MessageDigest

data class DollarsReaction(val code: String, val nickname: String = "", val avatar: String? = null)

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
    val reactions: Map<Int, DollarsReaction> = emptyMap(),
    val removed: Boolean = false,
    val edited: Boolean = false,
) {
    val key: String = MessageDigest.getInstance("SHA-256")
        .digest("$timestamp:$uid:${id.length}:$id:$body".toByteArray()).toHexString()
    val name: String get() = userDisplayNameOf(username = "", nickname = nickname, uid = uid)
    val userKey: String? get() = userKeyOrNull(username = null, uid = uid)
    val replyTo = parent ?: quotedId(body)
    val content = contentOf(body)
    val masked = hasMask(content)
    val media = attachment.containsMatchIn(content)
    val audioUrl = if (masked) null else audio.find(content)?.groupValues?.get(1)
    val displayBody = if (audioUrl == null) content else content.replaceFirst(audio, "").trim()
    val subject = if (masked) null else subjectLink.find(content)?.groupValues?.get(1)?.toIntOrNull()
    val preview: String get() = if (removed) "消息已移除" else previewOf(content)

    fun mentions(viewer: Int): Boolean = viewer > 0 && content.contains("[user=$viewer]", ignoreCase = true)

    companion object {
        fun quotedId(body: String) = quote.find(body)?.groupValues?.get(1)?.toLongOrNull()
        fun pendingPreview(wire: String): String = previewOf(contentOf(wire))

        private fun contentOf(body: String) = body.replaceFirst(quote, "").trim()

        private fun hasMask(content: String) = content.contains("[mask]", ignoreCase = true)

        private fun previewOf(content: String) = if (hasMask(content)) "[剧透内容已隐藏]"
            else userTag.replace(attachment.replace(content, "[媒体]")) { "@" + it.groupValues[1] }.take(160)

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
    private val deletedKeys: Map<Long, String> = emptyMap(),
) {
    val since: Long get() = ((messages.lastOrNull()?.timestamp ?: 0L) - 1).coerceAtLeast(0)
    val cursor: Long? get() = messages.mapNotNull { it.roomId }.maxOrNull()

    fun resolve(id: Long): DollarsMessage? = messages.firstOrNull { it.roomId == id }?.takeUnless { it.removed }

    fun merge(batch: List<DollarsMessage>, older: Boolean = false): DollarsHistory {
        if (batch.isEmpty()) return this
        val rows = messages.toMutableList()
        val deleted = deletedKeys.toMutableMap()
        val byKey = rows.withIndex().filterNot { it.value.removed }.associateTo(mutableMapOf()) { it.value.key to it.index }
        val byRoom = rows.withIndex().mapNotNull { (i, row) -> row.roomId?.let { it to i } }.toMap().toMutableMap()
        for (row in batch) {
            val room = row.roomId
            val i = room?.let(byRoom::get) ?: if (row.removed) null else byKey[row.key]
            if (i != null && room == null) continue
            if (i != null && !rows[i].removed) {
                val previous = rows[i]
                byKey.remove(previous.key)
                // 只从未编辑的旧消息记原文。两次轮询之间可能已改回原文，只留下编辑标记。
                if (room != null && !previous.edited && (row.edited || row.removed || row.body != previous.body)) {
                    deleted.putIfAbsent(room, previous.key)
                }
            }
            val index = i ?: rows.size
            if (room != null) {
                byRoom[room] = index
                if (!row.edited && !row.removed && row.key == deleted[room]) deleted.remove(room)
            }
            if (!row.removed) byKey[row.key] = index
            if (i == null) rows.add(row) else rows[i] = row
        }
        // 编辑或撤回后，已知原文时只遮住对应摘要，否则按来源遮住原站副本。保留有独立组件编号的消息。
        val hidden = deleted.values.toSet()
        val unmapped = rows.filter { (it.removed || it.edited) && it.roomId !in deleted }.mapTo(mutableSetOf()) {
            Triple(it.id, it.uid, it.timestamp)
        }
        val sorted = rows.filterNot {
            it.roomId == null && (it.key in hidden || unmapped.isNotEmpty() && Triple(it.id, it.uid, it.timestamp) in unmapped)
        }.sortedBy { it.timestamp }
        val next = if (older) sorted else sorted.takeLast(maxOf(500, messages.size))
        if (deleted.isNotEmpty()) deleted.keys.retainAll(next.mapNotNull { it.roomId }.toSet())
        // 最早一条一旦被挤出窗口，用户就可以重新向前翻。重叠批次去重不算裁剪。
        val reached = oldestReached && next.size == sorted.size
        if (next == messages && deleted == deletedKeys && reached == oldestReached) return this
        return copy(messages = next, deletedKeys = deleted, oldestReached = reached)
    }

    private fun DollarsMessage.matchesPost(wire: String) = mine && !removed && body.trim() == wire

    fun seenPosts(wire: String): Set<String> = messages.mapNotNullTo(mutableSetOf()) {
        if (it.matchesPost(wire)) it.key else null
    }

    fun confirmation(seen: Set<String>, wire: String, fromSecond: Long? = null, afterRoomId: Long? = null) =
        messages.firstOrNull { row ->
            (fromSecond == null || row.timestamp >= fromSecond) &&
                (afterRoomId == null || row.roomId == null || row.roomId > afterRoomId) &&
                row.matchesPost(wire) && row.key !in seen
        }?.key
}
