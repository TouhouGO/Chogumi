package io.github.touhougo.chogumi.feature.messages.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.touhougo.chogumi.core.common.bbcode.BBCodeAst
import io.github.touhougo.chogumi.core.common.bbcode.BBCodeParser
import io.github.touhougo.chogumi.core.reader.BBCodeText
import io.github.touhougo.chogumi.core.ui.common.ReaderTypography
import io.github.touhougo.chogumi.core.ui.theme.ChogumiDimens

@Composable
internal fun BubbleRowFrame(mine: Boolean, avatar: (@Composable () -> Unit)?, top: Dp, avatarAtBottom: Boolean = false, content: @Composable () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = ChogumiDimens.ScreenPadding, end = ChogumiDimens.ScreenPadding, top = top),
        verticalAlignment = if (avatarAtBottom) Alignment.Bottom else Alignment.Top,
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
    ) {
        if (!mine) {
            Box(Modifier.width(AvatarSize)) { avatar?.invoke() }
            Spacer(Modifier.width(AvatarGap))
        }
        Column(
            modifier = Modifier.fillMaxWidth(BUBBLE_WIDTH_FRACTION),
            horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
        ) { content() }
    }
}

/** 气泡本身：tonal 底色、圆角、内边距；里面的字色随底色（[contentColorFor]）。 */
@Composable
internal fun BubbleFrame(
    mine: Boolean,
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.large,
    container: Color = if (mine) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
    content: @Composable () -> Unit,
) {
    Box(
        modifier
            .clip(shape)
            .background(container)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColorFor(container)) { content() }
    }
}

internal val AvatarSize = 32.dp
private val AvatarGap = 8.dp

/** 同一组里两封之间、两组之间的间距（设计决定，not in M3）。 */
internal val BubbleGap = 2.dp
internal val RunGap = 12.dp

/** 气泡区最宽占行宽的比例（设计决定，not in M3）。 */
internal const val BUBBLE_WIDTH_FRACTION = 0.8f

/** 每条消息的正文都走阅读器同一条 BBCode 管线。 */
@Composable
internal fun ChatBody(body: String, onUserClick: (String) -> Unit) {
    val ast = remember(body) { BBCodeParser.parse(body) }
    ChatBody(ast, onUserClick)
}

@Composable
internal fun ChatBody(ast: BBCodeAst, onUserClick: (String) -> Unit) {
    BBCodeText(ast = ast, style = ReaderTypography.comment, onUserClick = onUserClick)
}
