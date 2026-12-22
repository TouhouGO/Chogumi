package io.github.touhougo.chogumi.core.network.model.web

/** 与网页的聊天 JSON 一致。id 不作整数运算。 */
data class DollarsRow(
    val id: String,
    val uid: Int,
    val nickname: String,
    val avatar: String,
    val timestamp: Long,
    val message: String,
    val isHtml: Boolean,
)
