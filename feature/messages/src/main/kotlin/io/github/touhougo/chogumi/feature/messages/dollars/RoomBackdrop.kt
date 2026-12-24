package io.github.touhougo.chogumi.feature.messages.dollars

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import io.github.touhougo.chogumi.core.ui.theme.isDark
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import io.github.touhougo.chogumi.core.res.R

// 聊天背景图案的间隔和旋转为本页设计决定。图案不随消息滚动，也不产生语义节点。
@Composable
internal fun Modifier.roomBackdrop(bars: PaddingValues): Modifier {
    val palette = MaterialTheme.colorScheme
    val icons = listOf(
        painterResource(R.drawable.tv_24), painterResource(R.drawable.star_24),
        painterResource(R.drawable.chat_24), painterResource(R.drawable.bolt_24),
        painterResource(R.drawable.book_2_24), painterResource(R.drawable.music_note_24),
        painterResource(R.drawable.mood_24), painterResource(R.drawable.auto_awesome_24),
    )
    return drawWithCache {
        val wash = Brush.linearGradient(
            if (palette.isDark()) listOf(palette.surface, palette.surfaceContainerLow, palette.surface)
            else listOf(
                lerp(palette.surfaceContainer, palette.secondaryContainer, 0.54f),
                palette.surfaceContainerLow,
                lerp(palette.surfaceContainer, palette.primaryContainer, 0.25f),
            ),
        )
        val ink = ColorFilter.tint(palette.onSurfaceVariant.copy(alpha = 0.065f))
        val cell = 68.dp.toPx()
        val rows = (size.height / cell).toInt() + 1
        val columns = (size.width / cell).toInt() + 1
        onDrawBehind {
            // 图案和渐变以整页为坐标系。顶栏收放、回复栏增高只改变可见范围。
            clipRect(top = bars.calculateTopPadding().toPx(), bottom = size.height - bars.calculateBottomPadding().toPx()) {
                drawRect(wash)
                for (row in 0..rows) for (col in 0..columns) {
                    val i = (row * 3 + col + (row / 3)) % icons.size
                    val side = (if (i % 2 == 0) 24.dp else 18.dp).toPx()
                    val x = (col + if (row % 2 == 0) 0.18f else 0.68f) * cell
                    val y = (row + if (col % 2 == 0) 0.22f else 0.42f) * cell
                    withTransform({
                        translate(x, y)
                        rotate(if (i % 3 == 0) 18f else -18f, Offset(side / 2, side / 2))
                    }) {
                        with(icons[i]) { draw(Size(side, side), colorFilter = ink) }
                    }
                }
            }
        }
    }
}
