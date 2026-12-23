package io.github.touhougo.chogumi.core.model

import java.security.MessageDigest

/** 公共聊天室只保留本次打开的消息。站点的 id 是字符串，同一 id 可能对应不同正文。 */
data class DollarsMessage(
    val id: String,
    val uid: Int,
    val nickname: String,
    val avatar: String?,
    val timestamp: Long,
    val body: String,
    val mine: Boolean,
) {
    // 懒列表会保存这个键。正文参与去重，存档只保留定长摘要，编号的长度区分字段边界。
    val key: String = MessageDigest.getInstance("SHA-256")
        .digest("$timestamp:$uid:${id.length}:$id:$body".toByteArray())
        .toHexString()

    val name: String get() = userDisplayNameOf(username = "", nickname = nickname, uid = uid)
    val userKey: String? get() = userKeyOrNull(username = null, uid = uid)
}

/** 增量查询不含游标所在秒，重叠一秒再按完整身份合并。同秒内沿用服务器顺序。 */
data class DollarsHistory(val messages: List<DollarsMessage> = emptyList()) {
    val since: Long get() = ((messages.lastOrNull()?.timestamp ?: 0L) - 1).coerceAtLeast(0)

    fun merge(batch: List<DollarsMessage>): DollarsHistory {
        if (batch.isEmpty() || messages.takeLast(batch.size) == batch) return this
        val ordered = (messages + batch).distinctBy { it.key }.sortedBy { it.timestamp }.takeLast(500)
        return if (ordered == messages) this else DollarsHistory(ordered)
    }

    fun confirms(previous: DollarsHistory, text: String): Boolean {
        val known = previous.messages.mapTo(mutableSetOf()) { it.key }
        return messages.any { it.mine && it.body.trim() == text.trim() && it.key !in known }
    }
}
