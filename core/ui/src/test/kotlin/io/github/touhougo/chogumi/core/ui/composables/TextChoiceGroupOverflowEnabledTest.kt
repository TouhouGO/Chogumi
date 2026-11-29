package io.github.touhougo.chogumi.core.ui.composables

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.touhougo.chogumi.core.res.R
import io.github.touhougo.chogumi.core.ui.theme.ChogumiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 窄宽下尾部选项收进溢出菜单时：
 * - 单项 `enabled` 透传进菜单项（禁用项置灰不可点，可用项仍可点选并收起菜单）；
 * - 菜单打开期间溢出项全部变成不可用时，菜单收起且后续恢复可用不会自行重新弹出。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TextChoiceGroupOverflowEnabledTest {

    @get:Rule
    val compose = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val options = listOf("记忆上次", "楼层顺序", "最热回复", "最新回复")

    @Test
    fun `溢出菜单透传单项禁用且可用溢出项仍可点选`() {
        val picked = mutableListOf<String>()
        compose.setContent {
            ChogumiTheme {
                Box(Modifier.width(180.dp)) {
                    ConnectedChoiceGroup(
                        options = options,
                        selected = "记忆上次",
                        label = { it },
                        onSelect = { picked += it },
                        enabled = { it != "最新回复" },
                    )
                }
            }
        }
        compose.waitForIdle()

        val more = app.getString(R.string.choice_group_more)
        compose.onNodeWithContentDescription(more).assertIsDisplayed().assertIsEnabled().performClick()
        compose.waitForIdle()

        compose.onNodeWithText("最新回复").assertIsDisplayed().assertIsNotEnabled()
        compose.onNodeWithText("最热回复").assertIsDisplayed().assertIsEnabled().performClick()
        compose.waitForIdle()

        assertEquals(listOf("最热回复"), picked)
        compose.onNodeWithText("最热回复").assertDoesNotExist()
    }

    @Test
    fun `溢出菜单展开期间全部溢出项禁用会收起且恢复可用后不自行重弹`() {
        var groupEnabled by mutableStateOf(true)
        compose.setContent {
            ChogumiTheme {
                Box(Modifier.width(180.dp)) {
                    ConnectedChoiceGroup(
                        options = options,
                        selected = "记忆上次",
                        label = { it },
                        onSelect = {},
                        enabled = { groupEnabled },
                    )
                }
            }
        }
        compose.waitForIdle()

        val more = app.getString(R.string.choice_group_more)
        compose.onNodeWithContentDescription(more).assertIsDisplayed().assertIsEnabled().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("最新回复").assertIsDisplayed()

        compose.runOnIdle { groupEnabled = false }
        compose.waitForIdle()
        compose.onNodeWithContentDescription(more).assertIsNotEnabled()
        compose.onNodeWithText("最新回复").assertDoesNotExist()

        compose.runOnIdle { groupEnabled = true }
        compose.waitForIdle()
        compose.onNodeWithContentDescription(more).assertIsEnabled()
        compose.onNodeWithText("最新回复").assertDoesNotExist()
    }
}
