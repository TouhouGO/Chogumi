package io.github.touhougo.chogumi.feature.messages.dollars

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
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
import io.github.touhougo.chogumi.core.data.repository.RoomPost
import io.github.touhougo.chogumi.core.model.DollarsMessage
import io.github.touhougo.chogumi.core.reader.bodyGestures
import io.github.touhougo.chogumi.core.reader.reactionPickerAnchor
import io.github.touhougo.chogumi.core.reader.rememberReactionPickerState
import io.github.touhougo.chogumi.core.res.R
import io.github.touhougo.chogumi.core.ui.composables.CircleAvatar
import io.github.touhougo.chogumi.core.ui.composables.PressArea
import io.github.touhougo.chogumi.core.ui.composables.SkeletonText
import io.github.touhougo.chogumi.core.ui.theme.isDark
import io.github.touhougo.chogumi.core.ui.theme.raisedContainer
import io.github.touhougo.chogumi.feature.messages.chat.AvatarSize
import io.github.touhougo.chogumi.core.ui.composables.MetaText
import io.github.touhougo.chogumi.feature.messages.chat.BubbleFrame
import io.github.touhougo.chogumi.feature.messages.chat.BubbleGap
import io.github.touhougo.chogumi.feature.messages.chat.BubbleRowFrame
import java.text.BreakIterator
import kotlin.math.roundToInt

// 昵称和缺省头像共用按账号选定的辨识色，与阅读状态、会员身份无关。
@Composable
internal fun DollarsMessage.authorInk(): Color {
    val palette = MaterialTheme.colorScheme
    if (mine || uid <= 0) return palette.primary
    val angle = (uid * 137L % 360).toFloat()
    val hue = if (angle in 40f..92f) 19f else angle
    return Color.hsl(hue, 0.62f, when {
        palette.isDark() -> 0.78f
        hue in 42f..186f -> 0.245f
        else -> 0.31f
    })
}

@Composable
internal fun RoomPortrait(row: DollarsMessage) {
    if (!row.avatar.isNullOrBlank() || row.uid == 0) {
        CircleAvatar(row.avatar, row.name, AvatarSize)
        return
    }
    val author = row.authorInk()
    val ink = if (MaterialTheme.colorScheme.isDark()) lerp(author, Color.Black, 0.49f) else author
    val name = row.name
    val glyph = remember(name) {
        val boundary = BreakIterator.getCharacterInstance().apply { setText(name) }.next()
        name.take(boundary.coerceAtLeast(0))
    }
    Box(
        Modifier.size(AvatarSize).background(
            Brush.verticalGradient(listOf(lerp(ink, Color.White, 0.34f), ink)), CircleShape,
        )
            .clearAndSetSemantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        Text(glyph, color = Color.White, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Quote(parent: DollarsMessage?, jump: (String) -> Unit) {
    val accent = parent?.authorInk() ?: MaterialTheme.colorScheme.primary
    RoomQuote(
        accent, onClick = parent?.let { { jump(it.key) } },
        label = parent?.let { stringResource(R.string.dollars_reply_to, it.name, it.preview) },
    ) {
        if (parent != null) {
            Text(parent.name, modifier = Modifier.padding(end = 16.dp), style = MaterialTheme.typography.labelLargeEmphasized, color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(parent?.preview ?: stringResource(R.string.dollars_parent_unavailable),
            modifier = if (parent == null) Modifier.padding(end = 16.dp) else Modifier,
            style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun RoomQuote(
    accent: Color,
    onClick: (() -> Unit)? = null,
    label: String? = null,
    content: @Composable () -> Unit,
) {
    val shape = MaterialTheme.shapes.small
    val symbol = painterResource(R.drawable.format_quote_24)
    PressArea(
        onClick = onClick, role = Role.Button,
        onClickLabel = label,
        shape = shape,
        modifier = Modifier.background(accent.copy(alpha = 0.105f), shape).drawBehind {
            val thickness = 3.dp.toPx()
            drawRoundRect(accent, size = Size(thickness, size.height), cornerRadius = CornerRadius(thickness / 2))
            val side = 16.dp.toPx()
            translate(size.width - side - 4.dp.toPx(), 2.dp.toPx()) {
                with(symbol) { draw(Size(side, side), colorFilter = ColorFilter.tint(accent)) }
            }
        },
    ) {
        Column(Modifier.padding(start = 10.dp, end = 8.dp, top = 4.dp, bottom = 4.dp)) { content() }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun RoomReplyPreview(parent: DollarsMessage?, loading: Boolean, jump: (String) -> Unit, cancel: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PressArea(
            onClick = parent?.let { { jump(it.key) } }, role = Role.Button, shape = MaterialTheme.shapes.small,
            modifier = Modifier.weight(1f),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.reply_24), contentDescription = null, tint = accent)
                Column(
                    Modifier.padding(start = 14.dp).drawBehind {
                        val thickness = 3.dp.toPx()
                        drawRoundRect(accent, size = Size(thickness, size.height), cornerRadius = CornerRadius(thickness / 2))
                    }.padding(start = 10.dp),
                ) {
                    Text(parent?.let { stringResource(R.string.composer_reply_floor, it.name) } ?: stringResource(R.string.reply),
                        style = MaterialTheme.typography.labelLargeEmphasized, color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (loading) SkeletonText(MaterialTheme.typography.bodyMedium, maxLines = 1)
                    else Text(parent?.preview ?: stringResource(R.string.dollars_reply_unavailable),
                        style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        IconButton(onClick = cancel, enabled = !loading) {
            Icon(painterResource(R.drawable.close_24), stringResource(R.string.dollars_cancel_reply), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** 先量正文、附件与时间，再把引用至少铺到它们的右边界。富文本只量一次，不查询固有尺寸。 */
@Composable
internal fun TimedContent(
    author: @Composable () -> Unit,
    quote: @Composable () -> Unit,
    body: @Composable () -> Unit,
    content: @Composable () -> Unit,
    time: @Composable () -> Unit,
) {
    Layout(content = {
        Box { author() }
        Box(propagateMinConstraints = true) { quote() }
        Box { body() }
        Box { content() }
        Box { time() }
    }) { children, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val authorLabel = children[0].measure(loose)
        val text = children[2].measure(loose)
        val footer = children[3].measure(loose)
        // 贴贴随轮询增减，只在测量时决定谁和时间同排，正文始终留在原来的组合位置。
        val main = if (footer.height > 0) footer else text
        val stamp = children[4].measure(loose)
        val gap = 8.dp.roundToPx()
        val joined = main.width + gap + stamp.width
        val fits = joined <= constraints.maxWidth
        val lower = maxOf(authorLabel.width, text.width, if (fits) joined else maxOf(main.width, stamp.width), constraints.minWidth)
        val quoted = children[1].measure(loose.copy(minWidth = lower))
        val width = maxOf(lower, quoted.width)
        val spacing = 4.dp.roundToPx()
        val above = listOfNotNull(authorLabel, quoted, text.takeIf { footer.height > 0 }).filter { it.height > 0 }
        val top = above.sumOf { it.height + spacing }
        val height = top + if (fits) maxOf(main.height, stamp.height) else main.height + stamp.height
        layout(width, height) {
            var y = 0
            for (child in above) {
                child.placeRelative(0, y)
                y += child.height + spacing
            }
            main.placeRelative(0, top)
            stamp.placeRelative(width - stamp.width, height - stamp.height)
        }
    }
}

/** 新消息、待发和加载占位共用分组间距、组尾头像、圆角和底色。 */
@Composable
internal fun RoomRow(
    mine: Boolean,
    starts: Boolean,
    ends: Boolean,
    avatar: (@Composable () -> Unit)? = null,
    content: @Composable (Shape, Color) -> Unit,
) {
    BubbleRowFrame(
        mine = mine, top = if (starts) 8.dp else BubbleGap, avatarAtBottom = true,
        avatar = if (ends) avatar else null,
    ) {
        val wide = MaterialTheme.shapes.large
        val joined = MaterialTheme.shapes.extraSmall.topStart
        val shape = if (mine) wide.copy(
            topEnd = if (starts) wide.topEnd else joined,
            bottomEnd = if (ends) MaterialTheme.shapes.small.bottomEnd else joined,
        ) else wide.copy(
            topStart = if (starts) wide.topStart else joined,
            bottomStart = if (ends) MaterialTheme.shapes.small.bottomStart else joined,
        )
        content(shape, if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.raisedContainer)
    }
}

/** 待核对也沿用气泡的引用与时间布局，回执到达只需将发送状态换成时间。 */
@Composable
internal fun OutgoingBubble(
    post: RoomPost,
    active: Boolean,
    hasQuote: Boolean,
    parent: DollarsMessage?,
    event: (ChatEvent) -> Unit,
    jump: (String) -> Unit,
) {
    RoomRow(mine = true, starts = true, ends = true) { shape, container ->
        BubbleFrame(mine = true, container = container, shape = shape) {
            Column(horizontalAlignment = Alignment.End) {
                val retry = post.seen == null
                val status = when {
                    active -> R.string.dollars_sending
                    retry -> R.string.dollars_rejected
                    else -> R.string.dollars_unconfirmed
                }
                TimedContent(author = {}, body = {}, quote = {
                    if (hasQuote) Quote(parent, jump)
                }, content = {
                    Text(remember(post.wire) { DollarsMessage.pendingPreview(post.wire) },
                        style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }, time = {
                    Text(stringResource(status), style = MaterialTheme.typography.labelSmall,
                        color = if (active) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
                })
                if (!active) {
                    Row {
                        TextButton(onClick = { event(if (retry) ChatEvent.Retry(post.id) else ChatEvent.Check) }) {
                            Text(stringResource(if (retry) R.string.dollars_resend else R.string.dollars_check_receipt))
                        }
                        TextButton(onClick = { event(ChatEvent.Dismiss(post.id)) }) { Text(stringResource(R.string.dollars_dismiss_receipt)) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun RoomBubble(
    line: RoomLine, state: DollarsState, reader: RoomReader, event: (ChatEvent) -> Unit,
    onUserClick: (String) -> Unit, onSubject: (Int) -> Unit, onAudio: @Composable (String) -> Unit,
    onAuthor: (DollarsMessage) -> Unit, onMention: (DollarsMessage) -> Unit,
    onReply: (DollarsMessage) -> Unit, onAuthorize: () -> Unit,
    onShowUsers: (String) -> Unit,
) {
    val row = line.message
    val picker = rememberReactionPickerState()
    val interaction = remember { MutableInteractionSource() }
    val menuLabel = stringResource(R.string.dollars_message_menu)
    val roomId = row.roomId?.takeIf { state.connected }
    val canReply = roomId != null
    val react: ((String) -> Unit)? = roomId?.let { id ->
        { code -> if (state.authorized) event(ChatEvent.Reaction(id, code)) else onAuthorize() }
    }
    val threshold = with(LocalDensity.current) { 48.dp.toPx() }
    var shift by remember(row.key, canReply) { mutableFloatStateOf(0f) }
    val reply by rememberUpdatedState(onReply)
    val swipe = if (!canReply) Modifier else Modifier.pointerInput(row.key, threshold) {
        detectHorizontalDragGestures(
            onDragCancel = { shift = 0f },
            onDragEnd = { if (shift >= threshold) reply(row); shift = 0f },
        ) { _, dx -> shift = (shift + dx).coerceIn(0f, threshold * 1.5f) }
    }
    RoomRow(
        mine = row.mine, starts = line.starts, ends = line.ends,
        avatar = {
            val tap = if (row.userKey == null) Modifier else Modifier.clip(CircleShape).combinedClickable(
                role = Role.Button, onClick = { onAuthor(row) },
                onLongClickLabel = stringResource(R.string.dollars_mention, row.name),
                onLongClick = { onMention(row) },
            )
            Box(tap) { RoomPortrait(row) }
        },
    ) { shape, container ->
        Box(Modifier.reactionPickerAnchor(picker)) {
            if (shift > 0) Icon(
                painterResource(R.drawable.reply_24), stringResource(R.string.reply),
                modifier = Modifier.align(Alignment.CenterStart),
                tint = MaterialTheme.colorScheme.primary.copy(alpha = (shift / threshold).coerceAtMost(1f)),
            )
            BubbleFrame(
                mine = row.mine, shape = shape,
                container = container,
                modifier = Modifier.offset { IntOffset(shift.roundToInt(), 0) }.then(swipe)
                    .bodyGestures(
                        interaction = interaction,
                        onTap = picker::openForAnchor,
                        onLongPress = { picker.openForAnchor() },
                        tapLabel = menuLabel,
                        longPressLabel = menuLabel,
                    ),
            ) {
                TimedContent(author = {
                    if (!row.mine && line.starts) {
                        if (row.uid in state.online.orEmpty()) {
                            MetaText(parts = listOf(row.name, stringResource(R.string.dollars_online_user)), shrinkPart = 0,
                                style = MaterialTheme.typography.labelLargeEmphasized, color = row.authorInk())
                        } else {
                            Text(row.name, style = MaterialTheme.typography.labelLargeEmphasized, color = row.authorInk(),
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }, quote = {
                    if (row.replyTo != null) Quote(line.parent) { reader.follow(row.key, it) }
                }, body = {
                    if (line.body.isNotBlank()) RoomBody(line.body, onUserClick)
                }, content = {
                    if (line.hasFooter) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.subject?.let { id ->
                            val requested = id in state.progress
                            LaunchedEffect(id, requested) { if (!requested) event(ChatEvent.Subject(id)) }
                            RoomSubject(id, state.progress[id]) { onSubject(id) }
                        }
                        row.audioUrl?.let { onAudio(it) }
                        if (row.reactions.isNotEmpty()) RoomReactions(row, state.viewer, react, onShowUsers)
                    }
                }, time = {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (row.key in state.notes.saved) Text(stringResource(R.string.dollars_saved_label), style = MaterialTheme.typography.labelSmall)
                        MetaText(parts = listOf(if (row.edited) stringResource(R.string.dollars_edited_time) else "", line.time),
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                })
            }
            if (picker.withActions) RoomActions(picker, row, state, event, react, onReply, onMention, onAuthorize)
        }
    }
}
