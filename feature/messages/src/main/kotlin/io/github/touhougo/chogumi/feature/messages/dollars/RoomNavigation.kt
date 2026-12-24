package io.github.touhougo.chogumi.feature.messages.dollars

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ElevatedButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextOverflow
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
    val origin get() = stops.lastOrNull()?.firstOrNull()?.key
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

    suspend fun move(action: RoomMove, list: LazyListState, rows: List<DollarsMessage>) {
        val keys = rows.asReversed().map { it.key }
        try {
            when (action) {
                RoomMove.Latest -> {
                    stops.clear()
                    highlighted = null
                    list.scrollToItem(0)
                }
                RoomMove.Return -> {
                    val origin = takeOrigin(keys.toSet()) ?: return
                    highlighted = null
                    list.scrollToItem(keys.indexOf(origin.key), origin.offset)
                }
                is RoomMove.Find -> {
                    val index = keys.indexOf(action.key)
                    if (index < 0) return
                    rememberOrigin(list.layoutInfo.visibleItemsInfo.mapNotNull { item ->
                        (item.key as? String)?.let { RoomPosition(it, -item.offset) }
                    }.sortedByDescending { it.key == action.source })
                    val height = list.layoutInfo.viewportSize.height
                    list.scrollToItem(index, -height / 2)
                    val size = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == action.key }?.size
                    if (size != null) list.scrollToItem(index, (size - height) / 2)
                    highlighted = action.key
                }
            }
        } finally {
            if (target == action) target = null
        }
    }
}

/** 跳转期间给返回入口独立留位，避免悬浮按钮挡住右侧消息或与引用草稿争抢点击。 */
@Composable
internal fun RoomReturn(rows: List<DollarsMessage>, reader: RoomReader) {
    if (reader.depth == 0) return
    val origin = reader.origin
    val preview = remember(rows, origin) { rows.lastOrNull { it.key == origin }?.preview }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = reader::back, modifier = Modifier.weight(1f)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(painterResource(R.drawable.undo_24), contentDescription = null)
                Text(stringResource(R.string.dollars_return_point))
                if (reader.depth > 1) Badge { Text(reader.depth.toString()) }
                if (!preview.isNullOrBlank()) {
                    Text(preview, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        IconButton(onClick = reader::latest) {
            Icon(painterResource(R.drawable.arrow_downward_24), stringResource(R.string.dollars_latest))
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
