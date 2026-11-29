package io.github.touhougo.chogumi.core.data.repository

import io.github.touhougo.chogumi.core.model.CommentSortStore
import io.github.touhougo.chogumi.core.model.TopicSort
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 页面 ViewModel 与评论区操作单测里的评论排序存储：默认以楼层顺序（[initial]）就绪，
 * 用户手选切换的排序记进线程安全的 [recorded]，各测试共用这一份替身。
 */
class StillCommentSortStore(@Volatile var initial: TopicSort = TopicSort.FLOOR) : CommentSortStore {
    val recorded: MutableList<TopicSort> = CopyOnWriteArrayList()

    override suspend fun initialSort(): TopicSort = initial

    override suspend fun recordSort(sort: TopicSort) {
        recorded += sort
    }
}
