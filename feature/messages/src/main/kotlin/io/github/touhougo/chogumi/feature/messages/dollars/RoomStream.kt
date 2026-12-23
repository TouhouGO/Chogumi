package io.github.touhougo.chogumi.feature.messages.dollars

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.touhougo.chogumi.core.foundation.valueOrNull
import io.github.touhougo.chogumi.core.model.DollarsHistory
import io.github.touhougo.chogumi.core.model.DollarsMessage
import io.github.touhougo.chogumi.core.model.SubjectType
import io.github.touhougo.chogumi.core.model.UserCollectionBo
import io.github.touhougo.chogumi.core.model.displayNameOf
import io.github.touhougo.chogumi.core.res.R
import io.github.touhougo.chogumi.core.ui.common.ReaderTypography
import io.github.touhougo.chogumi.core.ui.composables.CircleAvatar
import io.github.touhougo.chogumi.core.ui.composables.MetaText
import io.github.touhougo.chogumi.core.ui.composables.SelectableChip
import io.github.touhougo.chogumi.core.ui.composables.SubjectPoster
import io.github.touhougo.chogumi.core.ui.composables.relativeTimeText
import io.github.touhougo.chogumi.feature.messages.chat.AvatarSize
import io.github.touhougo.chogumi.feature.messages.chat.BubbleFrame
import io.github.touhougo.chogumi.feature.messages.chat.BubbleRowFrame
import io.github.touhougo.chogumi.feature.messages.chat.ChatBody
import io.github.touhougo.chogumi.feature.messages.chat.RunGap
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

@Composable
private fun RoomSubject(id: Int, collection: UserCollectionBo?, open: () -> Unit) {
    val subject = collection?.subject
    Row(
        modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainerLow, MaterialTheme.shapes.medium)
            .clickable(role = Role.Button, onClick = open).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (subject?.coverUrl != null) SubjectPoster(url = subject.coverUrl, modifier = Modifier.width(40.dp))
        Column {
            Text(subject?.let { displayNameOf(it) } ?: stringResource(R.string.dollars_subject, id),
                style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val total = subject?.totalEpisodes?.takeIf { it > 0 } ?: subject?.eps?.takeIf { it > 0 }
            val label = if (collection != null && collection.subjectType in listOf(SubjectType.ANIME, SubjectType.REAL)) {
                stringResource(R.string.dollars_progress, collection.epStatus.toString() + (total?.let { " / $it" } ?: ""))
            } else stringResource(R.string.dollars_view_subject)
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
    }
}

internal class RoomReader {
    var target by mutableStateOf<String?>(null)
    var returning by mutableStateOf<String?>(null)
    var highlighted by mutableStateOf<String?>(null)
    var bottom by mutableStateOf(true)
    var edge by mutableStateOf<String?>(null)
    var first by mutableStateOf<String?>(null)
    fun jump(key: String) {
        returning = edge
        target = key
    }
}

@Composable
internal fun RoomStrip(text: String, label: String, action: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        TextButton(onClick = action) { Text(label) }
    }
}

@Composable
internal fun RoomStatus(state: DollarsState, rows: List<DollarsMessage>, reader: RoomReader, event: (ChatEvent) -> Unit) {
    val history = state.history.valueOrNull() ?: return
    if (!state.connected && state.notes.enhanced == true) {
        RoomStrip(stringResource(R.string.dollars_offline), stringResource(R.string.dollars_reconnect)) { event(ChatEvent.Check) }
    }
    if (!state.sending && state.notes.pending != null) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp)) {
            val rejected = state.notes.rejected
            Text(if (rejected) stringResource(R.string.dollars_rejected) else stringResource(R.string.dollars_unconfirmed), Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { event(if (rejected) ChatEvent.Retry else ChatEvent.Check) }) {
                Text(if (rejected) stringResource(R.string.dollars_resend) else stringResource(R.string.dollars_check_receipt))
            }
            TextButton(onClick = { event(ChatEvent.Dismiss) }) { Text(stringResource(R.string.dollars_dismiss_receipt)) }
        }
    }
    val end = rows.lastOrNull()?.key ?: return
    if (reader.returning != null || !reader.bottom) {
        val unread = rows.drop(rows.indexOfFirst { it.key == state.notes.read } + 1).filterNot { it.mine }
        val mentions = unread.filter { it.addressedTo(state.viewer, history) }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.SpaceEvenly) {
            reader.returning?.let { key ->
                TextButton(onClick = { reader.target = key; reader.returning = null }) { Text(stringResource(R.string.dollars_return_point)) }
            }
            if (mentions.isNotEmpty() && state.notes.alerts != 2) {
                TextButton(onClick = { reader.jump(mentions.first().key) }) { Text(stringResource(R.string.dollars_mention_count, mentions.size)) }
            }
            if (!reader.bottom) {
                TextButton(onClick = { reader.returning = null; reader.target = end }) {
                    Text(if (unread.isEmpty() || state.notes.alerts != 0) stringResource(R.string.dollars_latest) else stringResource(R.string.dollars_unread, unread.size))
                }
            }
        }
    }
}

@Composable
internal fun RoomStream(
    state: DollarsState,
    rows: List<DollarsMessage>,
    history: DollarsHistory,
    reader: RoomReader,
    event: (ChatEvent) -> Unit,
    onUserClick: (String) -> Unit,
    onSubject: (Int) -> Unit,
    onAudio: @Composable (String) -> Unit,
    onAuthor: (DollarsMessage) -> Unit,
    onMention: (DollarsMessage) -> Unit,
    onReply: (DollarsMessage) -> Unit,
    onActions: (DollarsMessage) -> Unit,
) {
    val initial = remember { rows.indexOfFirst { it.key == state.notes.read } }
    val start = remember { rows.lastIndex - state.notes.resumeIndex(rows) }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = start)
    val last = rows.last().key
    val currentRows by rememberUpdatedState(rows)
    var initialized by remember { mutableStateOf(false) }
    var priorSent by remember { mutableIntStateOf(state.sent) }
    LaunchedEffect(list) {
        if (initial >= 0) reader.first = rows.getOrNull(initial + 1)?.key
        snapshotFlow { Triple(list.canScrollBackward, list.firstVisibleItemIndex, list.isScrollInProgress) }
            .collect { (back, index, moving) ->
                reader.bottom = !back
                reader.edge = currentRows.asReversed().getOrNull(index)?.key
                if (!moving) {
                    val edge = reader.edge
                    if (!back) {
                        val key = currentRows.lastOrNull()?.key
                        event(ChatEvent.Edit { it.copy(read = key, anchor = null) })
                    } else if (edge != null) event(ChatEvent.Edit { it.copy(anchor = edge) })
                }
            }
    }
    val wasPinned = reader.bottom
    LaunchedEffect(last, state.sent) {
        if (priorSent != state.sent || wasPinned && (initialized || start == 0) && !list.isScrollInProgress) {
            list.scrollToItem(0)
            event(ChatEvent.Edit { it.copy(read = last, anchor = null) })
        }
        initialized = true
        priorSent = state.sent
    }
    LaunchedEffect(reader.target) {
        val key = reader.target ?: return@LaunchedEffect
        val index = rows.asReversed().indexOfFirst { it.key == key }
        if (index >= 0) {
            list.scrollToItem(index)
            reader.highlighted = key
        }
        if (key == reader.target) reader.target = null
    }
    LaunchedEffect(reader.highlighted) {
        delay(1_600)
        reader.highlighted = null
    }
    LazyColumn(state = list, reverseLayout = true, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 8.dp)) {
        items(rows.asReversed(), key = { it.key }) { row ->
            if (reader.first == row.key) {
                HorizontalDivider()
                Text(stringResource(R.string.dollars_new_messages), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.primary)
            }
            val parent = row.replyTo?.let(history::resolve)?.takeUnless { it.uid in state.notes.blocked }
            val highlight = reader.highlighted == row.key || row.addressedTo(state.viewer, history)
            val canReply = state.connected && row.roomId != null
            BubbleRowFrame(
                mine = row.mine, top = RunGap,
                avatar = {
                    val tap = if (row.userKey == null) Modifier else Modifier.clip(CircleShape).combinedClickable(
                        role = Role.Button, onClick = { onAuthor(row) },
                        onLongClickLabel = stringResource(R.string.dollars_mention, row.name),
                        onLongClick = { onMention(row) },
                    )
                    Box(tap) { CircleAvatar(row.avatar, row.name, AvatarSize) }
                },
            ) {
                MetaText(
                    parts = listOfNotNull(row.name.takeUnless { row.mine }, relativeTimeText(row.timestamp * 1000),
                        if (row.key in state.notes.saved) stringResource(R.string.dollars_saved_label) else null),
                    style = ReaderTypography.meta,
                    color = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp, start = 4.dp, end = 4.dp),
                )
                val threshold = with(LocalDensity.current) { 48.dp.toPx() }
                var shift by remember { mutableStateOf(0f) }
                val swipe = if (!canReply) Modifier else Modifier.pointerInput(row.key, threshold) {
                    detectHorizontalDragGestures(
                        onDragCancel = { shift = 0f },
                        onDragEnd = { if (shift >= threshold) onReply(row); shift = 0f },
                    ) { _, dx -> shift = (shift + dx).coerceIn(0f, threshold * 1.5f) }
                }
                val mark = if (highlight) Modifier.background(MaterialTheme.colorScheme.primary, MaterialTheme.shapes.large).padding(2.dp) else Modifier
                BubbleFrame(
                    mine = row.mine,
                    modifier = Modifier.offset { IntOffset(shift.roundToInt(), 0) }.then(swipe).then(mark)
                        .combinedClickable(onLongClick = { onActions(row) }, onClick = { onActions(row) }),
                ) {
                    Column {
                        if (row.replyTo != null) {
                            Text(
                                parent?.let { "┃ ${it.name}　${it.preview}" } ?: stringResource(R.string.dollars_parent_unavailable),
                                modifier = Modifier.clickable(enabled = parent != null) { parent?.let { reader.jump(it.key) } }.padding(bottom = 4.dp),
                                color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall,
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (row.displayBody.isNotBlank()) ChatBody(row.displayBody, onUserClick)
                        row.subject?.let { id ->
                            val requested = id in state.progress
                            LaunchedEffect(id, requested) { if (!requested) event(ChatEvent.Subject(id)) }
                            RoomSubject(id, state.progress[id]) { onSubject(id) }
                        }
                        row.audioUrl?.let { onAudio(it) }
                    }
                }
                if (row.reactions.isNotEmpty()) {
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        row.reactions.values.groupingBy { it }.eachCount().forEach { (emoji, count) ->
                            SelectableChip(selected = row.reactions[state.viewer] == emoji,
                                onClick = {
                                    if (state.authorized && canReply) event(ChatEvent.Reaction(requireNotNull(row.roomId), emoji))
                                    else onActions(row)
                                }, label = "$emoji $count")
                        }
                    }
                }
            }
        }
        if (state.connected && !history.oldestReached && rows.size < 2_000) {
            item { TextButton(onClick = { event(ChatEvent.Older) }, enabled = !state.working, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.dollars_load_older)) } }
        }
    }
}
