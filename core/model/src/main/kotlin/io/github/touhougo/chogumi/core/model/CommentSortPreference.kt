package io.github.touhougo.chogumi.core.model

/**
 * 「评论排序」偏好档位（设置 › 评分与社区 › 社区；声明顺序即单选分段顺序）。
 */
enum class CommentSortPreference {
    FLOOR,
    HOT,
    LATEST,
    REMEMBER,
    ;

    companion object {
        val DEFAULT = FLOOR
    }
}

/**
 * 进入评论区时的初始楼层排序（唯一判定）：固定档位直接返回对应排序，[CommentSortPreference.REMEMBER] 取上次手选记录。
 */
fun initialCommentSort(
    preference: CommentSortPreference,
    remembered: TopicSort = TopicSort.FLOOR,
): TopicSort = when (preference) {
    CommentSortPreference.FLOOR -> TopicSort.FLOOR
    CommentSortPreference.HOT -> TopicSort.HOT
    CommentSortPreference.LATEST -> TopicSort.LATEST
    CommentSortPreference.REMEMBER -> remembered
}

/**
 * 评论区初始排序与上次手选记录的读写通路（实现在数据层 `PreferencesRepository`）。
 */
interface CommentSortStore {
    /** 进入一个评论区时的初始排序（按当前「评论排序」偏好与上次手选记录算出）。 */
    suspend fun initialSort(): TopicSort

    /** 用户在评论区手动切换了排序：记下这次选择，供「记忆上次」档位在下次进入评论区时使用。 */
    suspend fun recordSort(sort: TopicSort)

    companion object {
        val DEFAULT: CommentSortStore = object : CommentSortStore {
            override suspend fun initialSort(): TopicSort = TopicSort.FLOOR
            override suspend fun recordSort(sort: TopicSort) = Unit
        }
    }
}
