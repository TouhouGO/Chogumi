package io.github.touhougo.chogumi.feature.messages.dollars

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.touhougo.chogumi.core.common.notice.FailureNotices
import io.github.touhougo.chogumi.core.foundation.Load
import io.github.touhougo.chogumi.core.model.DollarsHistory
import io.github.touhougo.chogumi.core.model.DollarsMessage
import io.github.touhougo.chogumi.core.ui.common.rememberLoginGate
import io.github.touhougo.chogumi.core.ui.testing.PageSheetTestHost
import io.github.touhougo.chogumi.core.ui.theme.ChogumiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh-w400dp-h900dp")
class DollarsPageTest {
    @get:Rule
    val compose = createComposeRule()

    private val sent = mutableIntStateOf(0)
    private val outgoing = mutableListOf<String>()
    private val profiles = mutableListOf<String>()

    private fun show(message: DollarsMessage = DollarsMessage("5", 3, "小野", null, 100, "你好", false)) {
        val history = DollarsHistory().merge(listOf(message))
        compose.setContent {
            ChogumiTheme {
                PageSheetTestHost {
                    DollarsPage(
                        DollarsState(Load.Ready(history), sent = sent.intValue),
                        failures = remember { FailureNotices() },
                        gate = rememberLoginGate(true) {},
                        onBack = {},
                        onUserClick = { profiles += it },
                        onRetry = {},
                        onSend = { outgoing += it },
                    )
                }
            }
        }
    }

    @Test
    fun 零号消息正常显示且头像不打开用户卡() {
        show(DollarsMessage("bot_1", 0, "Bangumi娘", null, 101, "通知", false))
        compose.onNodeWithText("通知").assertExists()
        compose.onNodeWithContentDescription("Bangumi娘").assertHasNoClickAction()
        compose.onNodeWithText("查看主页").assertDoesNotExist()
    }

    @Test
    fun 点头像打开用户卡_从卡片按数字身份访问主页() {
        show()
        compose.onNodeWithContentDescription("小野").performClick()
        compose.onNodeWithText("查看主页").performClick()
        assertEquals(listOf("3"), profiles)
        assertEquals(emptyList<String>(), outgoing)
    }

    @Test
    fun 长按只插入昵称_只在发送确认后清空输入() {
        show()
        compose.onNodeWithText("公共聊天室，所有人可见").assertExists()
        val send = compose.onNodeWithContentDescription("发送")
        send.assertIsNotEnabled()
        compose.onNodeWithContentDescription("小野").performTouchInput { longClick() }
        compose.onNodeWithText("查看主页").assertDoesNotExist()
        assertEquals(emptyList<String>(), profiles)
        compose.onNodeWithText("@小野 ").performTextInput("周六\n\n好呀")
        send.performClick()
        assertEquals(listOf("@小野 周六\n\n好呀"), outgoing)
        compose.onNodeWithText(outgoing.single()).assertExists()
        sent.intValue++
        send.assertIsNotEnabled()
        compose.onNodeWithText("公开发言…").assertExists()
    }
}
