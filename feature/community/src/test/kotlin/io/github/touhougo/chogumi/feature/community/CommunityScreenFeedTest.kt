package io.github.touhougo.chogumi.feature.community

import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.touhougo.chogumi.core.ui.common.LocalAppFeatures
import io.github.touhougo.chogumi.core.ui.common.navigation.CommunityPage
import io.github.touhougo.chogumi.core.ui.theme.ChogumiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** 社区页顶部分段与动态槽位：三页切换、发动态 FAB 随动态页显隐并经登录门放行、直达动态不触发小组加载。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh")
class CommunityScreenFeedTest {

    @get:Rule
    val compose = createComposeRule()

    private var state by mutableStateOf(CommunityUiState())
    private var isLoggedIn by mutableStateOf(true)
    private var loginCalls = 0
    private var publishSignals = 0
    private var roomOpens = 0
    private val openedPages = mutableListOf<CommunityPage>()

    private fun show(showDollars: Boolean = false) {
        compose.setContent {
            ChogumiTheme {
                val snackbar = remember { SnackbarHostState() }
                CompositionLocalProvider(LocalAppFeatures provides LocalAppFeatures.current.copy(dollars = showDollars)) {
                    CommunityContent(
                        state = state,
                        isLoggedIn = isLoggedIn,
                        unreadCount = 0,
                        snackbar = snackbar,
                        onLogin = { loginCalls++ },
                        onOpenNotifications = {},
                        onDollars = { roomOpens++ },
                        onMyTopics = {},
                        onSelectPage = { page -> state = state.copy(page = page) },
                        onOpenPage = { page -> openedPages += page },
                        onSelectRakuenFilter = {},
                        onRefreshPage = {},
                        onRetryPage = {},
                        onLoadMorePage = {},
                        onMuteGroup = {},
                        onGroupClick = {},
                        onAllGroups = {},
                        feedContent = { _, publishRequests ->
                            LaunchedEffect(publishRequests) {
                                publishRequests.collect { publishSignals++ }
                            }
                            Text("FEED_SLOT_CONTENT")
                        },
                    )
                }
            }
        }
    }

    @Test
    fun 默认不显示聊天室() {
        show()
        compose.onNodeWithContentDescription("Dollars 公共聊天室").assertDoesNotExist()
    }

    @Test
    fun 社区顶栏只有一个公开聊天入口且游客先登录() {
        show(showDollars = true)
        val button = compose.onNodeWithContentDescription("Dollars 公共聊天室")
        button.assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(1, roomOpens)
            isLoggedIn = false
        }
        button.performClick()
        compose.runOnIdle {
            assertEquals(1, roomOpens)
            assertEquals(1, loginCalls)
        }
    }

    @Test
    fun `顶部展示小组超展开动态_切到动态渲染动态槽位并显示发帖按钮`() {
        show()
        compose.onNodeWithText("小组").assertIsDisplayed()
        compose.onNodeWithText("超展开").assertIsDisplayed()
        compose.onNodeWithText("动态").assertIsDisplayed()
        compose.onNodeWithText("FEED_SLOT_CONTENT").assertDoesNotExist()
        compose.onNodeWithContentDescription("发布").assertDoesNotExist()

        compose.onNodeWithText("动态").performClick()
        compose.onNodeWithText("FEED_SLOT_CONTENT").assertIsDisplayed()
        compose.onNodeWithContentDescription("发布").assertIsDisplayed()

        compose.onNodeWithText("超展开").performClick()
        compose.onNodeWithContentDescription("发布").assertDoesNotExist()
    }

    @Test
    fun `动态页发帖按钮已登录触发动态发布流_未登录走登录门不触发`() {
        state = CommunityUiState(page = CommunityPage.FEED)
        show()

        compose.onNodeWithContentDescription("发布").performClick()
        compose.runOnIdle {
            assertEquals(1, publishSignals)
            assertEquals(0, loginCalls)
        }

        isLoggedIn = false
        compose.onNodeWithContentDescription("发布").performClick()
        compose.runOnIdle {
            assertEquals(1, publishSignals)
            assertEquals(1, loginCalls)
        }
    }

    @Test
    fun `入口请求直接停在动态页时不触发小组页加载`() {
        state = CommunityUiState(page = CommunityPage.FEED)
        show()

        compose.onNodeWithText("FEED_SLOT_CONTENT").assertIsDisplayed()
        compose.onNodeWithContentDescription("发布").assertIsDisplayed()
        compose.runOnIdle {
            assertFalse("直接进入动态页不应先触发小组加载", CommunityPage.GROUPS in openedPages)
        }
    }
}
