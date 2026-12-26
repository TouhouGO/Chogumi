package io.github.touhougo.chogumi.feature.messages.dollars

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.touhougo.chogumi.core.foundation.displayZone
import io.github.touhougo.chogumi.core.model.BgmWeb
import io.github.touhougo.chogumi.core.model.DollarsHistory
import io.github.touhougo.chogumi.core.model.DollarsMessage
import io.github.touhougo.chogumi.core.model.SubjectType
import io.github.touhougo.chogumi.core.model.UserCollectionBo
import io.github.touhougo.chogumi.core.model.displayNameOf
import io.github.touhougo.chogumi.core.res.R
import io.github.touhougo.chogumi.core.ui.composables.LocalNow
import io.github.touhougo.chogumi.core.ui.composables.PressArea
import io.github.touhougo.chogumi.core.ui.composables.SubjectPoster
import io.github.touhougo.chogumi.core.ui.composables.formatPastDate
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import io.github.touhougo.chogumi.core.ui.theme.ChogumiDimens
import io.github.touhougo.chogumi.core.ui.theme.LocalAppMotion
import io.github.touhougo.chogumi.core.ui.theme.raisedContainer
import kotlinx.coroutines.delay

@Composable
internal fun RoomSubject(id: Int, collection: UserCollectionBo?, open: () -> Unit) {
    val subject = collection?.subject
    PressArea(onClick = open, role = Role.Button, shape = MaterialTheme.shapes.small) {
        Row(
            modifier = Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f), MaterialTheme.shapes.small)
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (subject?.coverUrl != null) SubjectPoster(url = subject.coverUrl, modifier = Modifier.width(40.dp))
            else Icon(painterResource(R.drawable.tv_24), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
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
}

@Composable
internal fun RoomStrip(text: String, label: String, action: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = ChogumiDimens.ScreenPadding, vertical = 4.dp)
            .background(MaterialTheme.colorScheme.raisedContainer, MaterialTheme.shapes.large)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        TextButton(onClick = action) { Text(label) }
    }
}

@Composable
internal fun RoomStatus(state: DollarsState, event: (ChatEvent) -> Unit) {
    if (!state.connected && state.notes.enhanced == true) {
        RoomStrip(stringResource(R.string.dollars_offline), stringResource(R.string.dollars_reconnect)) { event(ChatEvent.Check) }
    }
}

internal data class RoomLine(
    val message: DollarsMessage,
    val parent: DollarsMessage?,
    val starts: Boolean,
    val ends: Boolean,
    val day: Boolean,
    val time: String,
) {
    val body = message.subject?.let { id ->
        val link = BgmWeb.subject(id)
        val prefix = message.displayBody.removeSuffix(link)
        if (prefix.lastOrNull()?.isWhitespace() == true || prefix.isEmpty()) prefix.trimEnd() else message.displayBody
    } ?: message.displayBody
    val hasFooter = message.subject != null || message.audioUrl != null || message.reactions.isNotEmpty()
}

// 同一作者的连续发言共用昵称与头像。跨日、超过三分钟、遇到未读线就分组。
internal fun roomLines(rows: List<DollarsMessage>, first: String?, zone: ZoneId): List<RoomLine> {
    val parents = rows.mapNotNull { row -> row.roomId?.let { it to row } }.toMap()
    val times = rows.map { Instant.ofEpochSecond(it.timestamp).atZone(zone) }
    fun day(i: Int) = i == 0 || times[i].toLocalDate() != times[i - 1].toLocalDate()
    fun starts(i: Int) = day(i) || rows[i].key == first || rows[i].uid <= 0 || rows[i].uid != rows[i - 1].uid ||
        rows[i].timestamp - rows[i - 1].timestamp > 180
    return rows.mapIndexed { i, row ->
        RoomLine(row, row.replyTo?.let(parents::get), starts(i), i == rows.lastIndex || starts(i + 1), day(i), times[i].format(clock))
    }
}

private val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

@Composable
private fun DayLabel(epochMillis: Long) {
    val locale = LocalConfiguration.current.locales[0]
    Text(
        formatPastDate(epochMillis, LocalNow.current.value, locale),
        Modifier.fillMaxWidth().padding(top = 12.dp),
        textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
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
    onAuthorize: () -> Unit,
) {
    val initial = remember { rows.indexOfFirst { it.key == state.notes.read } }
    val outbox = state.notes.outbox
    val start = remember {
        val index = rows.lastIndex - state.notes.resumeIndex(rows)
        if (index <= 0) 0 else index + outbox.size
    }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = start)
    val last = rows.lastOrNull()?.key
    val keys = remember(rows, outbox) { outbox.asReversed().map { it.id } + rows.asReversed().map { it.key } }
    val currentKeys by rememberUpdatedState(keys)
    val currentRows by rememberUpdatedState(rows)
    var initialized by remember { mutableStateOf(false) }
    var previousSubmission by remember { mutableStateOf(state.persisted) }
    LaunchedEffect(list) {
        if (initial >= 0) reader.first = rows.getOrNull(initial + 1)?.key
        snapshotFlow { Triple(list.canScrollBackward, list.firstVisibleItemIndex, list.isScrollInProgress || reader.target != null) }
            .collect { (back, index, moving) ->
                reader.bottom = !back
                if (!moving) {
                    val offset = currentKeys.size - currentRows.size
                    val edge = currentRows.asReversed().getOrNull((index - offset).coerceAtLeast(0))?.key
                    if (!back) {
                        val key = currentRows.lastOrNull()?.key
                        event(ChatEvent.Edit { it.copy(read = key, anchor = null) })
                    } else if (edge != null) event(ChatEvent.Edit { it.copy(anchor = edge) })
                }
            }
    }
    val wasPinned = reader.bottom && reader.depth == 0 && reader.target == null
    LaunchedEffect(last, state.persisted, state.sent) {
        val submitted = previousSubmission !== state.persisted
        if (submitted || wasPinned && (initialized || start == 0) && !list.isScrollInProgress) {
            if (submitted) reader.reset()
            list.scrollToItem(0)
            event(ChatEvent.Edit { it.copy(read = last, anchor = null) })
        }
        initialized = true
        previousSubmission = state.persisted
    }
    val motion = LocalAppMotion.current
    LaunchedEffect(reader.target) {
        reader.target?.let { reader.move(it, list, motion) { currentKeys } }
    }
    var reactionKey by rememberSaveable { mutableStateOf<String?>(null) }
    var selected by rememberSaveable { mutableStateOf("") }
    reactionKey?.let { key ->
        val row = rows.firstOrNull { it.key == key && it.reactions.isNotEmpty() }
        if (row != null) {
            RoomReactionUsers(row, state.viewer, selected, { selected = it }, { reactionKey = null }, onUserClick)
        } else LaunchedEffect(key) { reactionKey = null }
    }
    LaunchedEffect(reader.highlighted) {
        if (reader.highlighted == null) return@LaunchedEffect
        delay(1_450)
        reader.highlighted = null
    }
    val zone = displayZone()
    val lines = remember(rows, reader.first, zone) { roomLines(rows, reader.first, zone).asReversed() }
    RoomTimeline(list) {
        items(outbox.asReversed(), key = { it.id }) { post ->
            val quoted = DollarsMessage.quotedId(post.wire)
            val parent = quoted?.let(history::resolve)?.takeUnless { it.uid in state.notes.blocked }
            OutgoingBubble(post, post.id in state.activePosts, quoted != null, parent, event) { reader.follow(post.id, it) }
        }
        items(lines, key = { it.message.key }) { line ->
            val row = line.message
            // 倒序列表会反转同一 item 的多个直接子项，日期和未读线须与消息共用一个布局。
            Column {
                if (line.day) DayLabel(row.timestamp * 1000)
                if (reader.first == row.key) {
                    Text(
                        stringResource(R.string.dollars_new_messages),
                        Modifier.align(Alignment.CenterHorizontally).padding(top = 10.dp)
                            .background(MaterialTheme.colorScheme.raisedContainer, CircleShape)
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                        textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                    )
                }
                val lit = reader.highlighted == row.key
                val fill by animateColorAsState(
                    MaterialTheme.colorScheme.primary.copy(alpha = if (lit) 0.16f else 0f),
                    animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(), label = "message-focus",
                )
                Box(Modifier.fillMaxWidth().background(fill)) {
                    RoomBubble(line, state, reader, event, onUserClick, onSubject, onAudio, onAuthor, onMention, onReply, onAuthorize) { code ->
                        reactionKey = row.key
                        selected = code
                    }
                }
            }
        }
        if (state.connected && !history.oldestReached && rows.size < 2_000) {
            item { TextButton(onClick = { event(ChatEvent.Older) }, enabled = !state.working, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.dollars_load_older)) } }
        }
    }
}

@Composable
internal fun RoomTimeline(
    list: LazyListState,
    modifier: Modifier = Modifier,
    scrollable: Boolean = true,
    content: LazyListScope.() -> Unit,
) {
    LazyColumn(
        state = list, reverseLayout = true, modifier = modifier.fillMaxSize(),
        userScrollEnabled = scrollable, contentPadding = PaddingValues(bottom = 8.dp), content = content,
    )
}
