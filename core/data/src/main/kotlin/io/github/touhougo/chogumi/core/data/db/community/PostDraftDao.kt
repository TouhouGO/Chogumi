package io.github.touhougo.chogumi.core.data.db.community

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert

@Dao
interface PostDraftDao {

    @Query("SELECT * FROM post_drafts WHERE account_id = :accountId AND kind = :kind AND `key` = :key")
    suspend fun get(accountId: Int, kind: String, key: String): PostDraftEntity?

    @Upsert
    suspend fun upsert(draft: PostDraftEntity)

    @Query("DELETE FROM post_drafts WHERE account_id = :accountId AND kind = :kind AND `key` = :key")
    suspend fun delete(accountId: Int, kind: String, key: String)

    /** 新键优先。只迁移最近编辑的旧行，其他冲突稿仍留在各自的键下。 */
    @Transaction
    suspend fun getOrMigrate(accountId: Int, kind: String, key: String, legacyKeys: List<String>): PostDraftEntity? {
        get(accountId, kind, key)?.let { return it }
        val latest = legacyKeys.mapNotNull { get(accountId, kind, it) }.maxByOrNull { it.updatedAt } ?: return null
        val migrated = latest.copy(key = key)
        upsert(migrated)
        delete(accountId, kind, latest.key)
        return migrated
    }
}
