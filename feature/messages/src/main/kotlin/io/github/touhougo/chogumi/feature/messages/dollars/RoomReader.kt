package io.github.touhougo.chogumi.feature.messages.dollars

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.touhougo.chogumi.core.ui.theme.AppMotion

/** 位置针对倒序列表的可见底边。保留其他可见行，避免首行被屏蔽或删除后无法返回。 */
internal data class RoomPosition(val key: String, val offset: Int)

internal sealed interface RoomMove {
    data class Find(val key: String, val source: String? = null, val mention: Boolean = false) : RoomMove
    data object Return : RoomMove
    data object Latest : RoomMove
}

/** 一段连续的提及只记一次出发点，引用和搜索分别压栈。落点确实可见后才消费提及。
 * 从最新出发且没有新消息时，回到刚才和回到最新是同一处，只保留前者。
 */
internal class RoomReader {
    private data class Stop(val positions: List<RoomPosition>, val latest: String?, val mention: Boolean)
    private val stops = mutableStateListOf<Stop>()
    private val seenMentions = mutableStateMapOf<String, Unit>()
    fun visited(key: String) = key in seenMentions
    fun returnsToLatest(key: String?) = key != null && stops.singleOrNull()?.latest == key
    val depth get() = stops.size
    var target by mutableStateOf<RoomMove?>(null)
        private set
    var highlighted by mutableStateOf<String?>(null)
    var bottom by mutableStateOf(true)
    var first by mutableStateOf<String?>(null)
    fun jump(key: String) { target = RoomMove.Find(key) }
    fun nextMention(key: String) { target = RoomMove.Find(key, mention = true) }
    fun follow(source: String, key: String) { target = RoomMove.Find(key, source) }
    fun back() { target = RoomMove.Return }
    fun latest() { target = RoomMove.Latest }

    fun reset() {
        stops.clear()
        target = null
        highlighted = null
        seenMentions.clear()
    }

    fun rememberOrigin(visible: List<RoomPosition>, latest: String? = null, mention: Boolean = false) {
        if (visible.isEmpty() || stops.lastOrNull()?.positions == visible) return
        if (mention && stops.lastOrNull()?.mention == true) return
        if (stops.size == 32) stops.removeAt(0)
        stops.add(Stop(visible, latest, mention))
    }

    // 手指可打断滚动。停稳前不能丢失返回点，也不能在原按钮下提前换成另一个动作。
    suspend fun restoreOrigin(keys: Set<String>, restore: suspend (RoomPosition) -> Unit) {
        while (stops.isNotEmpty()) {
            val stop = stops.last()
            val origin = stop.positions.firstOrNull { it.key in keys }
            if (origin != null) restore(origin)
            if (stops.lastOrNull() === stop) stops.removeAt(stops.lastIndex)
            if (origin != null) return
        }
    }

    suspend fun move(action: RoomMove, list: LazyListState, motion: AppMotion, currentKeys: () -> List<String>) {
        val keys = currentKeys()
        fun visible(key: String) = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }
        // 等滚动到目标附近才有真实行高。其间列表也可能因新消息或回执换位，落点始终按键校准。
        suspend fun scroll(key: String, offset: Int?) {
            val index = keys.indexOf(key)
            if (index < 0) return
            val layout = list.layoutInfo
            val height = layout.viewportSize.height
            val estimate = visible(key)?.size ?: layout.visibleItemsInfo.map { it.size }.average().toInt()
            motion.scrollToItem(list, index, offset ?: (estimate - height) / 2)
            val now = currentKeys().indexOf(key)
            if (now < 0) return
            val item = visible(key)
            val actual = offset ?: ((item?.size ?: estimate) - list.layoutInfo.viewportSize.height) / 2
            if (now != index || item != null && -item.offset != actual && list.canScrollForward && list.canScrollBackward) {
                motion.scrollToItem(list, now, actual)
            }
        }
        try {
            when (action) {
                RoomMove.Latest -> {
                    highlighted = null
                    motion.scrollToItem(list, 0)
                    stops.clear()
                    seenMentions.clear()
                }
                RoomMove.Return -> restoreOrigin(keys.toSet()) { origin ->
                    highlighted = null
                    scroll(origin.key, origin.offset)
                }
                is RoomMove.Find -> {
                    if (action.key !in keys) return
                    val origin = list.layoutInfo.visibleItemsInfo.mapNotNull { item ->
                        (item.key as? String)?.let { RoomPosition(it, -item.offset) }
                    }.sortedByDescending { it.key == action.source }
                    val latest = keys.firstOrNull()?.takeUnless { list.canScrollBackward }
                    highlighted = null
                    if (list.canScrollForward || list.canScrollBackward) {
                        rememberOrigin(origin, latest, action.mention)
                        scroll(action.key, null)
                    }
                    if (visible(action.key) != null) {
                        highlighted = action.key
                        if (action.mention) seenMentions[action.key] = Unit
                    }
                }
            }
        } finally {
            if (target == action) target = null
        }
    }
}
