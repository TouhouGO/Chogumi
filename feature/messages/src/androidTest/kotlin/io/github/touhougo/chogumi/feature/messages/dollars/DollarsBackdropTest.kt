package io.github.touhougo.chogumi.feature.messages.dollars

import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.touhougo.chogumi.core.common.notice.FailureNotices
import io.github.touhougo.chogumi.core.data.repository.RoomNotes
import io.github.touhougo.chogumi.core.foundation.Load
import io.github.touhougo.chogumi.core.model.DollarsHistory
import io.github.touhougo.chogumi.core.model.DollarsMessage
import io.github.touhougo.chogumi.core.ui.common.rememberLoginGate
import io.github.touhougo.chogumi.core.ui.testing.PageSheetTestHost
import io.github.touhougo.chogumi.core.ui.theme.ChogumiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DollarsBackdropTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun 滚动消息时顶栏和聊天背景都留在原位() {
        // 只有右侧短消息，屏幕中部左侧只会出现背景，不含文字、头像和日期。
        val rows = List(100) { DollarsMessage("$it", 42, "小野", null, 100L + it, "第$it 条", true) }
        val state = DollarsState(Load.Ready(DollarsHistory(rows)), viewer = 42, loaded = true, notes = RoomNotes(enhanced = false))
        compose.setContent {
            ChogumiTheme {
                PageSheetTestHost {
                    DollarsPage(state, remember { FailureNotices() }, rememberLoginGate(true) {}, {}, {}, {}, {}, {})
                }
            }
        }
        fun sample(image: PixelMap): List<Color> = buildList {
            for (x in image.width / 12..image.width / 3 step 8) {
                for (y in image.height / 3..image.height * 2 / 3 step 8) add(image[x, y])
            }
        }
        val stream = compose.onNode(hasScrollAction() and hasAnyDescendant(hasText("第", substring = true)))
        val expanded = stream.fetchSemanticsNode().boundsInRoot.top
        fun pixels() = compose.onRoot().captureToImage().toPixelMap()
        val initial = pixels()
        val background = sample(initial)
        stream.performTouchInput { swipeDown() }
        compose.onNode(hasText("第99 条")).assertDoesNotExist()
        assertEquals(expanded, stream.fetchSemanticsNode().boundsInRoot.top)
        stream.performTouchInput { swipeUp() }
        assertEquals(expanded, stream.fetchSemanticsNode().boundsInRoot.top)
        val moved = sample(pixels())
        assertEquals(0, background.indices.count { background[it] != moved[it] })
        stream.performTouchInput { swipeDown() }
        assertEquals(expanded, stream.fetchSemanticsNode().boundsInRoot.top)
        val scrolled = pixels()
        assertTrue(background == sample(scrolled))
        // 导航占据的高度也属于墙纸。只取短气泡和按钮都碰不到的左侧空白。
        val latest = compose.onNodeWithContentDescription("回到最新").fetchSemanticsNode().boundsInRoot
        val y = latest.center.y.toInt()
        val strip = initial.width / 12..initial.width / 6
        assertEquals("回到最新两侧的墙纸被覆盖", 0, strip.count { initial[it, y] != scrolled[it, y] })
    }
}
