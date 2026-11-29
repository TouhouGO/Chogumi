package io.github.touhougo.chogumi.core.reader

import io.github.touhougo.chogumi.core.model.CommentSortStore
import io.github.touhougo.chogumi.core.model.TopicSort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 一个评论区会话的排序控制（5 处带吸顶排序行的评论区共用）：
 * - 打开会话时取令牌（[newSession]），首屏取楼层的同时调 [resolveInitial]，在 `Load.Ready` 落进状态之前写好初始排序，
 *   骨架切真内容的第一帧就已经是配置的排序，不会先画一帧楼层顺序再跳变，锚点落楼也按最终排序一次到位；
 * - 本次会话一旦定下排序（[resolveInitial] 成功落定，或用户经 [select] 手动切换），会话内后续重拉直接沿用，
 *   不再重读存储、也不被别处刚改过的记忆排序翻动；若首屏读取中途取消或失败而未落定，重试仍照常解析初始排序；
 * - 复用实例切换目标（如动态详情面板点开另一条动态）时再次调 [newSession]，作废上一条在途读取并重置落定状态。
 */
class CommentSortController(
    private val scope: CoroutineScope,
    private val store: CommentSortStore,
    private val apply: (TopicSort) -> Unit,
) {
    private val lock = Any()
    private var session = 0L
    private var settledInSession = false

    fun newSession(): Long = synchronized(lock) {
        settledInSession = false
        ++session
    }

    suspend fun resolveInitial(token: Long) {
        synchronized(lock) {
            if (session != token || settledInSession) return
        }
        val initial = store.initialSort()
        synchronized(lock) {
            if (session == token && !settledInSession) {
                settledInSession = true
                apply(initial)
            }
        }
    }

    fun select(sort: TopicSort) {
        synchronized(lock) {
            settledInSession = true
            apply(sort)
        }
        scope.launch { store.recordSort(sort) }
    }
}
