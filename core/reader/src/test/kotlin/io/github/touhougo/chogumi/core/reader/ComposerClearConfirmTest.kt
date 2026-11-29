package io.github.touhougo.chogumi.core.reader

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.touhougo.chogumi.core.common.draft.ComposerDraft
import io.github.touhougo.chogumi.core.common.notice.FailureNotices
import io.github.touhougo.chogumi.core.res.R
import io.github.touhougo.chogumi.core.ui.common.rememberLoginGate
import io.github.touhougo.chogumi.core.ui.testing.PageSheetTestHost
import io.github.touhougo.chogumi.core.ui.theme.ChogumiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** 编辑器的「清空」：正文为空时不可点；有字时先弹确认框，取消保留正文与草稿，确认才清空正文并上报空草稿。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh-w400dp-h900dp")
class ComposerClearConfirmTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val changes = mutableListOf<ComposerDraft>()

    private fun setComposer(initialText: String) {
        composeRule.setContent {
            ChogumiTheme {
                PageSheetTestHost {
                    val gate = rememberLoginGate(isLoggedIn = true, onLogin = {})
                    ComposerSheet(
                        title = "回复楼主",
                        sending = false,
                        sent = false,
                        failures = FailureNotices(),
                        onDismiss = {},
                        onSend = gate.guard { _: ComposerDraft, _: String -> },
                        initialText = initialText,
                        onChange = { changes += it },
                        verify = false,
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun 正文为空时清空按钮不可点_输入正文后可点() {
        val clearLabel = context.getString(R.string.composer_clear)
        setComposer(initialText = "")

        composeRule.onNodeWithContentDescription(clearLabel).assertIsNotEnabled()

        composeRule.onNode(hasSetTextAction()).performTextInput("写了一半的长评")
        composeRule.onNodeWithContentDescription(clearLabel).assertIsEnabled()
    }

    @Test
    fun 点清空先弹确认框_取消保留正文_确认才清空并上报空草稿() {
        val clearLabel = context.getString(R.string.composer_clear)
        val confirmText = context.getString(R.string.composer_clear_confirm)
        val cancelLabel = context.getString(R.string.cancel)
        setComposer(initialText = "写了一半的长评")

        composeRule.onNodeWithContentDescription(clearLabel).performClick()
        composeRule.waitForIdle()
        assertEquals(emptyList<ComposerDraft>(), changes)
        composeRule.onNode(hasText("写了一半的长评") and hasSetTextAction()).assertExists()
        composeRule.onNodeWithText(confirmText).assertIsDisplayed()

        composeRule.onNodeWithText(cancelLabel).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(confirmText).assertDoesNotExist()
        composeRule.onNode(hasText("写了一半的长评") and hasSetTextAction()).assertExists()
        assertEquals(emptyList<ComposerDraft>(), changes)

        composeRule.onNodeWithContentDescription(clearLabel).performClick()
        composeRule.onNode(hasText(clearLabel) and hasAnyAncestor(isDialog())).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(confirmText).assertDoesNotExist()
        composeRule.onNode(hasText("写了一半的长评") and hasSetTextAction()).assertDoesNotExist()
        composeRule.onNodeWithContentDescription(clearLabel).assertIsNotEnabled()
        assertEquals(listOf(ComposerDraft(title = "", text = "")), changes)
    }
}
