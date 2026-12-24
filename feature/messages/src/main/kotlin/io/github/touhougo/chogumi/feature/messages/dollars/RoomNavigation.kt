package io.github.touhougo.chogumi.feature.messages.dollars

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ElevatedButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.draw.clip
import io.github.touhougo.chogumi.core.ui.theme.AppMotion
import io.github.touhougo.chogumi.core.ui.theme.raisedContainer
import androidx.compose.ui.unit.dp
import io.github.touhougo.chogumi.core.foundation.valueOrNull
import io.github.touhougo.chogumi.core.model.DollarsMessage
import io.github.touhougo.chogumi.core.res.R

/** 位置针对倒序列表的可见底边。保留其他可见行，避免首行被屏蔽或删除后无法返回。 */
internal data class RoomPosition(val key: String, val offset: Int)

internal sealed interface RoomMove {
    data class Find(val key: String, val source: String? = null) : RoomMove
    data object Return : RoomMove
    data object Latest : RoomMove
}

internal class RoomReader {
    private val stops = mutableStateListOf<List<RoomPosition>>()
    val depth get() = stops.size
    var target by mutableStateOf<RoomMove?>(null)
        private set
    var highlighted by mutableStateOf<String?>(null)
    var bottom by mutableStateOf(true)
    var first by mutableStateOf<String?>(null)
    fun jump(key: String) { target = RoomMove.Find(key) }
    fun follow(source: String, key: String) { target = RoomMove.Find(key, source) }
    fun back() { target = RoomMove.Return }
    fun latest() { target = RoomMove.Latest }

    fun reset() {
        stops.clear()
        target = null
        highlighted = null
    }

    fun rememberOrigin(visible: List<RoomPosition>) {
        if (visible.isEmpty() || stops.lastOrNull() == visible) return
        if (stops.size == 32) stops.removeAt(0)
        stops.add(visible)
    }

    fun takeOrigin(keys: Set<String>): RoomPosition? {
        while (stops.isNotEmpty()) {
            stops.removeAt(stops.lastIndex).firstOrNull { it.key in keys }?.let { return it }
        }
        return null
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
                    stops.clear()
                    highlighted = null
                    motion.scrollToItem(list, 0)
                }
                RoomMove.Return -> {
                    val origin = takeOrigin(keys.toSet()) ?: return
                    highlighted = null
                    scroll(origin.key, origin.offset)
                }
                is RoomMove.Find -> {
                    if (action.key !in keys) return
                    rememberOrigin(list.layoutInfo.visibleItemsInfo.mapNotNull { item ->
                        (item.key as? String)?.let { RoomPosition(it, -item.offset) }
                    }.sortedByDescending { it.key == action.source })
                    highlighted = null
                    scroll(action.key, null)
                    if (visible(action.key) != null) highlighted = action.key
                }
            }
        } finally {
            if (target == action) target = null
        }
    }
}

/** 一次点击沿引用返回一层，长按直达底部。回复时放在发送键上方，与预览共用同一行。 */
@Composable
internal fun RoomReturn(reader: RoomReader) {
    BadgedBox(badge = { Badge(containerColor = MaterialTheme.colorScheme.primary) { Text(reader.depth.toString()) } }) {
        Box(
            Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.raisedContainer)
                .combinedClickable(role = Role.Button, onClick = reader::back,
                    onLongClick = reader::latest, onLongClickLabel = stringResource(R.string.dollars_latest)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.arrow_downward_24), stringResource(R.string.dollars_return_point), tint = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
internal fun RoomNavigation(state: DollarsState, rows: List<DollarsMessage>, reader: RoomReader) {
    val history = state.history.valueOrNull() ?: return
    if (rows.isEmpty() || reader.bottom && reader.depth == 0) return
    val unread = remember(rows, state.notes.read) {
        val read = rows.indexOfFirst { it.key == state.notes.read }
        if (read < 0) emptyList() else rows.drop(read + 1).filterNot { it.mine }
    }
    val mentions = remember(unread, history, state.viewer) { unread.filter { it.addressedTo(state.viewer, history) } }
    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (mentions.isNotEmpty() && state.notes.alerts != 2 && !reader.bottom) {
            ElevatedButton(onClick = { reader.jump(mentions.first().key) }) {
                Text(stringResource(R.string.dollars_mention_count, mentions.size))
            }
        }
        if (reader.depth == 0 && !reader.bottom) {
            val count = if (state.notes.alerts == 0) unread.size else 0
            FilledTonalIconButton(onClick = reader::latest) {
                BadgedBox(badge = { if (count > 0) Badge { Text(count.toString(), style = MaterialTheme.typography.labelSmall) } }) {
                    Icon(painterResource(R.drawable.arrow_downward_24), if (count > 0) {
                        stringResource(R.string.dollars_unread, count)
                    } else stringResource(R.string.dollars_latest))
                }
            }
        }
    }
}
