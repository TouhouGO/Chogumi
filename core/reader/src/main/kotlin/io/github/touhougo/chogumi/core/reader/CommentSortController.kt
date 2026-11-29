package io.github.touhougo.chogumi.core.reader

import io.github.touhougo.chogumi.core.model.CommentSortStore
import io.github.touhougo.chogumi.core.model.TopicSort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 一个评论区会话的排序控制（5 处带吸顶排序行的评论区共用）：
 * - 打开会话时取令牌（[newSession]），首屏取楼层的同时调 [resolveInitial]，在 `Load.Ready` 落进状态之前写好初始排序，
 *   骨架切真内容的第一帧就已经是配置的排序，不会先画一帧楼层顺序再跳变，锚点落楼也按最终排序一次到位；
 * - 用户在本次会话里手动点过排序（[select]）后，重拉与重试再次经过 [resolveInitial] 不会覆盖手选结果，同时记下选择供「记忆上次」使用；
 * - 复用实例切换目标（如动态详情面板点开另一条动态）时再次调 [newSession]，作废上一条在途读取并重置手选标记。
 */
class CommentSortController(
    private val scope: CoroutineScope,
    private val store: CommentSortStore,
    private val apply: (TopicSort) -> Unit,
) {
    private val lock = Any()
    private var session = 0L
    private var manualInSession = false

    fun newSession(): Long = synchronized(lock) {
        manualInSession = false
        ++session
    }

    suspend fun resolveInitial(token: Long) {
        val initial = store.initialSort()
        synchronized(lock) {
            if (session == token && !manualInSession) {
                apply(initial)
            }
        }
    }

    fun select(sort: TopicSort) {
        synchronized(lock) {
            manualInSession = true
            apply(sort)
        }
        scope.launch { store.recordSort(sort) }
    }
}
