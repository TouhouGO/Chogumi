package io.github.touhougo.chogumi.feature.messages.dollars

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import io.github.touhougo.chogumi.core.res.R
import io.github.touhougo.chogumi.core.ui.common.ReaderTypography
import io.github.touhougo.chogumi.core.ui.composables.CircleAvatar
import io.github.touhougo.chogumi.core.ui.composables.SkeletonSketch
import io.github.touhougo.chogumi.core.ui.composables.SkeletonStandIn
import io.github.touhougo.chogumi.core.ui.composables.SkeletonText
import io.github.touhougo.chogumi.core.ui.composables.SkeletonTextSample
import io.github.touhougo.chogumi.feature.messages.chat.AvatarSize
import io.github.touhougo.chogumi.feature.messages.chat.BubbleFrame

// 从屏幕底部往上排。同一人的连发共享头像，文字长度只用于排版，载入时不生成消息或用户。
private data class Sample(val mine: Boolean, val length: Int, val starts: Boolean = true, val ends: Boolean = true, val quote: Boolean = false)

private val samples = listOf(
    Sample(false, 9, starts = false), Sample(false, 14, ends = false), Sample(true, 7, quote = true),
    Sample(false, 18), Sample(false, 6), Sample(true, 11, starts = false), Sample(true, 6, ends = false),
    Sample(false, 8, quote = true), Sample(false, 12, starts = false), Sample(false, 5, ends = false), Sample(true, 15),
)

@Composable
internal fun RoomSkeleton() {
    val loading = stringResource(R.string.loading)
    RoomTimeline(rememberLazyListState(), Modifier.clearAndSetSemantics { contentDescription = loading }, scrollable = false) {
        items(samples.size * 3) { index ->
            val sample = samples[index % samples.size]
            SkeletonSketch { SampleBubble(sample, nameLength = 3 + index % 3) }
        }
    }
}

@Composable
private fun SampleBubble(sample: Sample, nameLength: Int) {
    val type = MaterialTheme.typography
    // 气泡本身也有底色。用示意图的轮廓色区分正文和底色，姓名、时间只作弱提示。
    RoomRow(sample.mine, sample.starts, sample.ends, avatar = {
        SkeletonStandIn(Modifier.alpha(0.28f), shape = CircleShape) { CircleAvatar(null, null, AvatarSize) }
    }) { shape, container ->
        BubbleFrame(mine = sample.mine, shape = shape, container = container) {
            TimedContent(author = {
                if (!sample.mine && sample.starts) {
                    SkeletonText(type.labelLargeEmphasized, Modifier.alpha(0.24f), fillWidth = false,
                        sample = SkeletonTextSample.repeat(nameLength))
                }
            }, quote = {
                if (sample.quote) {
                    RoomQuote(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)) {
                        SkeletonText(type.labelLargeEmphasized, Modifier.alpha(0.24f), fillWidth = false,
                            sample = SkeletonTextSample.repeat(3))
                        SkeletonText(type.bodyMedium, Modifier.alpha(0.32f), fillWidth = false,
                            sample = SkeletonTextSample.repeat(11), maxLines = 1)
                    }
                }
            }, body = {}, content = {
                SkeletonText(ReaderTypography.comment, Modifier.alpha(0.38f), fillWidth = false,
                    sample = SkeletonTextSample.repeat(sample.length))
            }, time = {
                SkeletonText(type.labelSmall, Modifier.alpha(0.24f), fillWidth = false, sample = "00:00")
            })
        }
    }
}
