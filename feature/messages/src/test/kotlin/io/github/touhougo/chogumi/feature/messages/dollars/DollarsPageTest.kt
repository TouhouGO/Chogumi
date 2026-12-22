package io.github.touhougo.chogumi.feature.messages.dollars

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.touhougo.chogumi.core.common.notice.FailureNotices
import io.github.touhougo.chogumi.core.foundation.Load
import io.github.touhougo.chogumi.core.model.DollarsHistory
import io.github.touhougo.chogumi.core.model.DollarsMessage
import io.github.touhougo.chogumi.core.ui.common.rememberLoginGate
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

    @Test
    fun 公开提示和点头像提及_只在发送确认后清空输入() {
        val sent = mutableIntStateOf(0)
        val outgoing = mutableListOf<String>()
        val history = DollarsHistory().merge(listOf(DollarsMessage("5", 3, "小野", null, 100, "你好", false)))
        compose.setContent {
            ChogumiTheme {
                DollarsPage(
                    DollarsState(Load.Ready(history), sent = sent.intValue),
                    failures = remember { FailureNotices() },
                    gate = rememberLoginGate(true) {},
                    onBack = {},
                    onUserClick = {},
                    onRetry = {},
                    onSend = { outgoing += it },
                )
            }
        }
        compose.onNodeWithText("公共聊天室，所有人可见").assertExists()
        val send = compose.onNodeWithContentDescription("发送")
        send.assertIsNotEnabled()
        compose.onNodeWithContentDescription("提及 小野").performClick()
        compose.onNodeWithText("@小野 ").performTextInput("周六\n\n好呀")
        send.performClick()
        assertEquals(listOf("@小野 周六\n\n好呀"), outgoing)
        compose.onNodeWithText(outgoing.single()).assertExists()
        sent.intValue++
        send.assertIsNotEnabled()
        compose.onNodeWithText("公开发言…").assertExists()
    }
}
