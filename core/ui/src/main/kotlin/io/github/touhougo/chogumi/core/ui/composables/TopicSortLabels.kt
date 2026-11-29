package io.github.touhougo.chogumi.core.ui.composables

import androidx.annotation.StringRes
import io.github.touhougo.chogumi.core.model.CommentSortPreference
import io.github.touhougo.chogumi.core.model.TopicSort
import io.github.touhougo.chogumi.core.res.R

/** 楼层排序 → 显示名资源（全项目唯一一份，评论区吸顶排序行与设置页复用）。 */
@StringRes
fun TopicSort.labelRes(): Int = when (this) {
    TopicSort.FLOOR -> R.string.topic_sort_floor
    TopicSort.HOT -> R.string.topic_sort_hot
    TopicSort.LATEST -> R.string.topic_sort_latest
}

/** 评论排序偏好 → 显示名资源：前三档与评论区吸顶排序行共用 [TopicSort.labelRes]，不重复映射。 */
@StringRes
fun CommentSortPreference.labelRes(): Int = when (this) {
    CommentSortPreference.FLOOR -> TopicSort.FLOOR.labelRes()
    CommentSortPreference.HOT -> TopicSort.HOT.labelRes()
    CommentSortPreference.LATEST -> TopicSort.LATEST.labelRes()
    CommentSortPreference.REMEMBER -> R.string.comment_sort_remember
}
