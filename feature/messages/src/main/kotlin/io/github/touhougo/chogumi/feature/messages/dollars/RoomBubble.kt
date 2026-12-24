package io.github.touhougo.chogumi.feature.messages.dollars

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.touhougo.chogumi.core.model.DollarsMessage
import io.github.touhougo.chogumi.core.res.R
import io.github.touhougo.chogumi.core.ui.composables.CircleAvatar
import io.github.touhougo.chogumi.core.ui.composables.PressArea
import io.github.touhougo.chogumi.core.ui.composables.ReactionChipFace
import io.github.touhougo.chogumi.core.ui.composables.ReactionChipGeometry
import io.github.touhougo.chogumi.core.ui.composables.reactionChipContainer
import io.github.touhougo.chogumi.core.ui.composables.reactionChipContent
import io.github.touhougo.chogumi.core.ui.theme.isDark
import io.github.touhougo.chogumi.core.ui.theme.raisedContainer
import io.github.touhougo.chogumi.feature.messages.chat.AvatarSize
import io.github.touhougo.chogumi.feature.messages.chat.BubbleFrame
import io.github.touhougo.chogumi.feature.messages.chat.BubbleGap
import io.github.touhougo.chogumi.feature.messages.chat.BubbleRowFrame
import io.github.touhougo.chogumi.feature.messages.chat.ChatBody
import io.github.touhougo.chogumi.feature.messages.chat.RunGap
import java.text.BreakIterator
import kotlin.math.roundToInt

// 昵称和缺省头像共用按账号选定的辨识色，与阅读状态、会员身份无关。
@Composable
private fun DollarsMessage.authorInk(): Color {
    val palette = MaterialTheme.colorScheme
    if (mine || uid <= 0) return palette.primary
    val hue = (uid * 137L % 360).toFloat()
    return Color.hsl(hue, 0.62f, when {
        palette.isDark() -> 0.78f
        hue in 42f..186f -> 0.245f
        else -> 0.31f
    })
}

@Composable
private fun RoomPortrait(row: DollarsMessage) {
    if (!row.avatar.isNullOrBlank() || row.uid == 0) {
        CircleAvatar(row.avatar, row.name, AvatarSize)
        return
    }
    val ink = row.authorInk()
    val name = row.name
    val glyph = remember(name) {
        val boundary = BreakIterator.getCharacterInstance().apply { setText(name) }.next()
        name.take(boundary.coerceAtLeast(0))
    }
    Box(
        Modifier.size(AvatarSize).background(ink.copy(alpha = 0.15f), CircleShape)
            .clearAndSetSemantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        Text(glyph, color = ink, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

@Composable
private fun Quote(
    parent: DollarsMessage?,
    jump: (String) -> Unit,
    modifier: Modifier = Modifier,
    composing: Boolean = false,
) {
    val accent = parent?.authorInk() ?: MaterialTheme.colorScheme.primary
    val summary = parent?.let { stringResource(R.string.dollars_reply_to, it.name, it.preview) }
    PressArea(
        onClick = parent?.let { { jump(it.key) } }, role = Role.Button, onClickLabel = summary,
        modifier = modifier, shape = MaterialTheme.shapes.small,
    ) {
        Column(
            (if (composing) Modifier.fillMaxWidth() else Modifier).background(accent.copy(alpha = 0.08f), MaterialTheme.shapes.small).drawBehind {
                val thickness = 3.dp.toPx()
                drawRoundRect(accent, size = Size(thickness, size.height), cornerRadius = CornerRadius(thickness / 2))
            }.padding(horizontal = 10.dp, vertical = 5.dp),
        ) {
            if (parent != null) {
                Text(parent.name, style = MaterialTheme.typography.labelLarge, color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(
                parent?.preview ?: stringResource(if (composing) R.string.dollars_reply_unavailable else R.string.dollars_parent_unavailable),
                style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun RoomReplyPreview(parent: DollarsMessage?, jump: (String) -> Unit, cancel: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(painterResource(R.drawable.reply_24), stringResource(R.string.reply), tint = MaterialTheme.colorScheme.primary)
        Quote(parent, jump, Modifier.weight(1f), composing = true)
        IconButton(onClick = cancel) { Icon(painterResource(R.drawable.close_24), stringResource(R.string.cancel)) }
    }
}

/** 给短消息的行尾留时间。富文本或长消息占满行时，时间另起一行，避免压在正文上。 */
@Composable
private fun TimedContent(header: @Composable () -> Unit, content: @Composable () -> Unit, time: @Composable () -> Unit) {
    Layout(content = {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { header() }
        Box { content() }
        Box { time() }
    }) { children, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val heading = children[0].measure(loose)
        val main = children[1].measure(loose)
        val stamp = children[2].measure(loose)
        val gap = 8.dp.roundToPx()
        val joined = main.width + gap + stamp.width
        val fits = joined <= constraints.maxWidth
        val width = maxOf(heading.width, if (fits) joined else maxOf(main.width, stamp.width), constraints.minWidth)
        val top = if (heading.height == 0) 0 else heading.height + 4.dp.roundToPx()
        val height = top + if (fits) maxOf(main.height, stamp.height) else main.height + stamp.height
        layout(width, height) {
            heading.placeRelative(0, 0)
            main.placeRelative(0, top)
            stamp.placeRelative(width - stamp.width, height - stamp.height)
        }
    }
}

@Composable
private fun RoomReactions(row: DollarsMessage, viewer: Int, react: (String) -> Unit) {
    val groups = remember(row.reactions) { row.reactions.values.groupingBy { it }.eachCount() }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(ReactionChipGeometry.Spacing)) {
        groups.forEach { (emoji, count) ->
            val mine = row.reactions[viewer] == emoji
            ReactionChipFace(
                container = reactionChipContainer(mine),
                content = reactionChipContent(mine),
                rowModifier = Modifier.clickable(role = Role.Button) { react(emoji) },
            ) {
                Text(emoji, style = MaterialTheme.typography.bodyMedium)
                Text(count.toString(), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
internal fun RoomBubble(
    line: RoomLine, state: DollarsState, reader: RoomReader, event: (ChatEvent) -> Unit,
    onUserClick: (String) -> Unit, onSubject: (Int) -> Unit, onAudio: @Composable (String) -> Unit,
    onAuthor: (DollarsMessage) -> Unit, onMention: (DollarsMessage) -> Unit,
    onReply: (DollarsMessage) -> Unit, onActions: (DollarsMessage) -> Unit,
) {
    val row = line.message
    val canReply = state.connected && row.roomId != null
    val threshold = with(LocalDensity.current) { 48.dp.toPx() }
    var shift by remember(row.key, canReply) { mutableFloatStateOf(0f) }
    val reply by rememberUpdatedState(onReply)
    val swipe = if (!canReply) Modifier else Modifier.pointerInput(row.key, threshold) {
        detectHorizontalDragGestures(
            onDragCancel = { shift = 0f },
            onDragEnd = { if (shift >= threshold) reply(row); shift = 0f },
        ) { _, dx -> shift = (shift + dx).coerceIn(0f, threshold * 1.5f) }
    }
    BubbleRowFrame(
        mine = row.mine, top = if (line.starts) RunGap else BubbleGap, avatarAtBottom = true,
        avatar = if (!line.ends) null else ({
            val tap = if (row.userKey == null) Modifier else Modifier.clip(CircleShape).combinedClickable(
                role = Role.Button, onClick = { onAuthor(row) },
                onLongClickLabel = stringResource(R.string.dollars_mention, row.name),
                onLongClick = { onMention(row) },
            )
            Box(tap) { RoomPortrait(row) }
        }),
    ) {
        val wide = MaterialTheme.shapes.large
        val joined = MaterialTheme.shapes.extraSmall.topStart
        val shape = if (row.mine) wide.copy(
            topEnd = if (line.starts) wide.topEnd else joined,
            bottomEnd = if (line.ends) MaterialTheme.shapes.small.bottomEnd else joined,
        ) else wide.copy(
            topStart = if (line.starts) wide.topStart else joined,
            bottomStart = if (line.ends) MaterialTheme.shapes.small.bottomStart else joined,
        )
        Box(contentAlignment = Alignment.CenterStart) {
            if (shift > 0) Icon(
                painterResource(R.drawable.reply_24), stringResource(R.string.reply),
                tint = MaterialTheme.colorScheme.primary.copy(alpha = (shift / threshold).coerceAtMost(1f)),
            )
            BubbleFrame(
                mine = row.mine, shape = shape,
                container = if (row.mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.raisedContainer,
                modifier = Modifier.offset { IntOffset(shift.roundToInt(), 0) }.then(swipe)
                    .combinedClickable(onLongClick = { onActions(row) }, onClick = { onActions(row) }),
            ) {
                TimedContent(header = {
                    if (!row.mine && line.starts) {
                        Text(row.name, style = MaterialTheme.typography.labelLarge, color = row.authorInk(),
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (row.replyTo != null) Quote(line.parent, reader::jump)
                    if (line.hasFooter && line.body.isNotBlank()) ChatBody(line.body, onUserClick)
                }, content = {
                    if (!line.hasFooter) ChatBody(line.body, onUserClick)
                    else Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.subject?.let { id ->
                            val requested = id in state.progress
                            LaunchedEffect(id, requested) { if (!requested) event(ChatEvent.Subject(id)) }
                            RoomSubject(id, state.progress[id]) { onSubject(id) }
                        }
                        row.audioUrl?.let { onAudio(it) }
                        if (row.reactions.isNotEmpty()) RoomReactions(row, state.viewer) { emoji ->
                            if (state.authorized && canReply) event(ChatEvent.Reaction(requireNotNull(row.roomId), emoji))
                            else onActions(row)
                        }
                    }
                }, time = {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (row.key in state.notes.saved) Text(stringResource(R.string.dollars_saved_label), style = MaterialTheme.typography.labelSmall)
                        Text(line.time, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                })
            }
        }
    }
}
