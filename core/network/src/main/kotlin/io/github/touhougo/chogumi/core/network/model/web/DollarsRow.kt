package io.github.touhougo.chogumi.core.network.model.web

data class DollarsReactionRow(val code: String, val nickname: String, val avatar: String)

/** 与网页的聊天 JSON 一致。id 不作整数运算。 */
data class DollarsRow(
    val id: String,
    val uid: Int,
    val nickname: String,
    val avatar: String,
    val timestamp: Long,
    val message: String,
    val isHtml: Boolean,
    val roomId: Long? = null,
    val replyTo: Long? = null,
    val reactions: Map<Int, DollarsReactionRow> = emptyMap(),
    val removed: Boolean = false,
    val edited: Boolean = false,
)
