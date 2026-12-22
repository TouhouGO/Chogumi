package io.github.touhougo.chogumi.feature.messages.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.dp
import io.github.touhougo.chogumi.core.ui.common.ReaderTypography
import io.github.touhougo.chogumi.core.ui.composables.CircleAvatar
import io.github.touhougo.chogumi.core.ui.composables.SkeletonStandIn
import io.github.touhougo.chogumi.core.ui.composables.SkeletonTextSample

/** 加载中的一封：真气泡排一段样例文字、不可见，上面盖同大的色块（[SkeletonStandIn]），几何与真气泡同源。 */
@Composable
private fun ChatBubbleSkeleton(mine: Boolean, sample: String) {
    BubbleRowFrame(mine = mine, avatar = if (mine) null else ({ SkeletonStandIn { CircleAvatar(null, null, AvatarSize) } }), top = RunGap) {
        SkeletonStandIn {
            BubbleFrame(mine = mine) { Text(sample, style = ReaderTypography.comment) }
        }
    }
}

/** 整页骨架：几封交替的气泡，自己的、对方的各几行。 */
@Composable
internal fun ChatSkeleton(modifier: Modifier) {
    // 与倒排的列表一样贴着底部排：内容到了，最新的几封落在骨架原来的位置
    Column(modifier.clipToBounds().padding(bottom = 8.dp), verticalArrangement = Arrangement.Bottom) {
        SKELETON_BUBBLES.forEach { (mine, sample) -> ChatBubbleSkeleton(mine, sample) }
    }
}

/** 骨架里的几封：谁发的、样例有几个字（样例字只用来排出真气泡的高度，不显示）。 */
private val SKELETON_BUBBLES = listOf(false to 20, true to 8, false to 44, true to 24, false to 12)
    .map { (mine, length) -> mine to SkeletonTextSample.repeat(length) }
