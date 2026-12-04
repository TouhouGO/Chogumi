package io.github.touhougo.chogumi.feature.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.touhougo.chogumi.core.common.notice.FailureNotices
import io.github.touhougo.chogumi.core.foundation.Load
import io.github.touhougo.chogumi.core.model.UserBo
import io.github.touhougo.chogumi.core.ui.common.navigation.SettingsSection
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** 设置的一级菜单：登录时最上面是自己的资料一行；每个分类一行，点哪一行就去哪个分类页。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh")
class SettingsMenuTest {

    @get:Rule
    val compose = createComposeRule()

    private object NoActions : SettingsActions {
        override fun clearImageCache() = Unit
        override fun logout() = Unit
    }

    private fun showSections(onSection: (SettingsSection) -> Unit) {
        compose.setContent {
            MaterialTheme {
                SettingsContent(
                    state = SettingsUiState(),
                    actions = NoActions,
                    failures = FailureNotices(),
                    onBack = {},
                    onProfile = {},
                    onSection = onSection,
                    onGestureTour = {},
                    onAbout = {},
                    isLoggedIn = true,
                    showDebugTools = false,
                )
            }
        }
    }

    @Test
    fun 每个分类行打开它自己的分类页() {
        val opened = mutableListOf<SettingsSection>()
        showSections { opened += it }

        listOf("外观", "首页、进度与探索", "评分与社区", "内容过滤", "通知", "更新", "网络").forEach { title ->
            // 惰性列表：靠下的分类行要先滚到，才在组合里
            compose.onNodeWithTag(SettingsListTag).performScrollToNode(hasText(title) and hasClickAction())
            compose.onNode(hasText(title) and hasClickAction()).performClick()
        }

        assertEquals(SettingsSection.entries, opened)
    }

    @Test
    fun 登录时最上面一行是自己的显示名_点了去个人资料页() {
        var opened = 0
        showMenu(isLoggedIn = true, onProfile = { opened++ })

        compose.onNode(hasText("小咕") and hasClickAction()).performClick()

        assertEquals(1, opened)
    }

    @Test
    fun 游客没有资料那一行() {
        showMenu(isLoggedIn = false, onProfile = {})

        compose.onNodeWithText("小咕").assertDoesNotExist()
        compose.onNode(hasText("外观") and hasClickAction()).assertExists()
    }

    @Test
    fun 游客没有通知分类() {
        showMenu(isLoggedIn = false, onProfile = {})

        compose.onNodeWithText("内容过滤").assertExists()
        compose.onNodeWithText("通知").assertDoesNotExist()
    }

    private fun showMenu(isLoggedIn: Boolean, onProfile: () -> Unit) {
        compose.setContent {
            MaterialTheme {
                SettingsContent(
                    state = SettingsUiState(me = Load.Ready(UserBo(id = 1, username = "chogumi", nickname = "小咕"), fromCache = false)),
                    actions = NoActions,
                    failures = FailureNotices(),
                    onBack = {},
                    onProfile = onProfile,
                    onSection = {},
                    onGestureTour = {},
                    onAbout = {},
                    isLoggedIn = isLoggedIn,
                    showDebugTools = false,
                )
            }
        }
    }
}
