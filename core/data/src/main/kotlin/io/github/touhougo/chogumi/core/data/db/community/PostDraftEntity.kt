package io.github.touhougo.chogumi.core.data.db.community

import androidx.room.ColumnInfo
import androidx.room.Entity

/** 按账号、种类与对象保存的本机草稿。各类键见 core:model 的 PostDraft，清缓存时保留。 */
@Entity(tableName = "post_drafts", primaryKeys = ["account_id", "kind", "key"])
data class PostDraftEntity(
    @ColumnInfo(name = "account_id") val accountId: Int,
    val kind: String,
    val key: String,
    val title: String,
    val text: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)
