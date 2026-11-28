package io.github.touhougo.chogumi.core.ui.composables

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.touhougo.chogumi.core.res.R
import io.github.touhougo.chogumi.core.ui.common.navigation.PageSheetRegistry
import io.github.touhougo.chogumi.core.ui.common.navigation.PageTransitionKind
import io.github.touhougo.chogumi.core.ui.common.navigation.Route
import io.github.touhougo.chogumi.core.ui.common.navigation.chogumiTransition
import io.github.touhougo.chogumi.core.ui.common.navigation.rememberPageSheetNavEntryDecorator
import io.github.touhougo.chogumi.core.ui.theme.ChogumiTheme
import io.github.touhougo.chogumi.core.ui.theme.LocalAppMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 页面面板跨子页往返、嵌套与叠放的回归测试：
 *
 * - 收起途中进子页、再返回：收起中的面板直接关掉，不会又滑上来；
 * - 满高面板内部再开子面板（如单集讨论里点评论头像开用户卡片，再进用户主页返回）：返回时两层同一帧都在，
 *   关掉顶层只收子面板、外层还在且能再开新子面板；外层撤出时子面板同帧消失，不留孤儿组合；
 * - 源码声明在前但后打开的面板：从子页返回后仍在先打开的面板之上，读屏与返回键只认最上面那张还开着的面板，
 *   顶层一开始收起下层语义立即恢复。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PageModalSheetReturnTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val backStack = mutableStateListOf<NavKey>(Route.Community)
    private val registry = PageSheetRegistry()
    private val backInput = DirectNavigationEventInput()
    private var dismissed by mutableIntStateOf(0)
    private var sheetOpen = false
    private var outerControl by mutableStateOf(true)
    private var observedInnerUser: String? = null
    private var observedOpenA = false
    private var observedOpenB = false
    private val closeLabel by lazy { ApplicationProvider.getApplicationContext<Context>().getString(R.string.close) }

    @Test
    fun 收起途中进子页_返回后面板不再弹出() {
        setHost { PageWithSingleSheet() }
        composeRule.onNodeWithTag(OPEN).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(SHEET).assertExists()

        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithContentDescription(closeLabel).performSemanticsAction(SemanticsActions.OnClick)
        repeat(2) { composeRule.mainClock.advanceTimeByFrame() }
        composeRule.onNodeWithTag(SHEET).assertExists()
        // 收起中下面的页面已经能点：进子页
        composeRule.onNodeWithTag(SUBPAGE).performClick()
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()

        backStack.removeAt(backStack.lastIndex)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(SHEET).assertDoesNotExist()
        assertEquals("收起的那个面板关闭回调恰好一次", 1, dismissed)
        assertFalse("调用处的「开着」已复位", sheetOpen)
        assertFalse("页面不再算开着面板（底栏据此回来）", registry.anyOpen)
    }

    @Test
    fun 嵌套子面板进子页返回_两层都在_关掉内层后还能再开() {
        setHost { PageWithNestedSheet() }
        composeRule.onNodeWithTag(OPEN).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(OUTER_SHEET).assertExists()

        composeRule.onNodeWithTag(AVATAR_1).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(INNER_CARD).assertExists()
        composeRule.onNodeWithText("card:u1").assertExists()

        composeRule.onNodeWithTag(PROFILE).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("subpage").assertExists()

        backStack.removeAt(backStack.lastIndex)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(INNER_CARD).assertExists()
        composeRule.onNodeWithText("card:u1").assertExists()
        assertTrue("返回后面板仍开着", registry.anyOpen)

        // 点顶层遮罩只关内层卡片，外层讨论面板仍在
        composeRule.onNodeWithContentDescription(closeLabel).performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(INNER_CARD).assertDoesNotExist()
        assertNull("内层用户卡片状态已清空", observedInnerUser)
        composeRule.onNodeWithTag(OUTER_SHEET).assertExists()
        assertTrue("外层面板仍开着", registry.anyOpen)

        // 再点头像能立刻开新的内层卡片
        composeRule.onNodeWithTag(AVATAR_2).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(INNER_CARD).assertExists()
        composeRule.onNodeWithText("card:u2").assertExists()
    }

    @Test
    fun 外层面板撤出时_内层子面板同帧消失不残留() {
        outerControl = true
        setHost { PageWithNestedSheet(allowOuter = outerControl) }
        composeRule.onNodeWithTag(OPEN).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(AVATAR_1).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(INNER_CARD).assertExists()
        assertTrue(registry.anyOpen)

        outerControl = false
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(OUTER_SHEET).assertDoesNotExist()
        composeRule.onNodeWithTag(INNER_CARD).assertDoesNotExist()
        assertFalse("外层撤出后页面不再算开着面板", registry.anyOpen)
    }

    @Test
    fun 后打开但声明在前的面板_从子页返回仍在最上层() {
        setHost { PageWithStackedSheets() }
        // 源码里 A 声明在 B 之前；运行时先开 B、再开 A，A 在 B 之上
        composeRule.onNodeWithTag(OPEN_B).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(SHEET_B).assertExists()

        composeRule.onNodeWithTag(OPEN_A_FROM_B).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(SHEET_A).assertExists()

        composeRule.onNodeWithTag(SUBPAGE_FROM_A).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("subpage").assertExists()

        backStack.removeAt(backStack.lastIndex)
        composeRule.waitForIdle()

        // 返回键应关最上层的 A，B 保持打开
        dispatchBack()
        composeRule.waitForIdle()
        assertFalse("返回键应先关后打开的面板 A", observedOpenA)
        assertTrue("先打开的面板 B 仍开着", observedOpenB)
        composeRule.onNodeWithTag(SHEET_A).assertDoesNotExist()
        composeRule.onNodeWithTag(SHEET_B).assertExists()

        // 再开 A 进子页返回：验证 A 在上时 B 的读屏语义被隐藏，且 A 一开始收起 B 的语义立即恢复
        composeRule.onNodeWithTag(OPEN_A_FROM_B).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(SUBPAGE_FROM_A).performClick()
        composeRule.waitForIdle()
        backStack.removeAt(backStack.lastIndex)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(SHEET_A).assertExists()
        composeRule.onNodeWithTag(SHEET_B).assertDoesNotExist()

        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithContentDescription(closeLabel).performSemanticsAction(SemanticsActions.OnClick)
        repeat(2) { composeRule.mainClock.advanceTimeByFrame() }
        assertTrue("A 仍在收起动画途中", observedOpenA)
        composeRule.onNodeWithTag(SHEET_B).assertExists()

        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        assertFalse("顶层遮罩关闭的是 A", observedOpenA)
        assertTrue("下层面板 B 仍开着", observedOpenB)
    }

    private fun dispatchBack() {
        composeRule.runOnIdle {
            backInput.backStarted(NavigationEvent(touchX = 0f, touchY = 300f, progress = 0f, swipeEdge = NavigationEvent.EDGE_LEFT))
            backInput.backCompleted()
        }
    }

    private fun setHost(pageContent: @Composable () -> Unit) {
        composeRule.setContent {
            val dispatcher = LocalNavigationEventDispatcherOwner.current!!.navigationEventDispatcher
            DisposableEffect(dispatcher) {
                dispatcher.addInput(backInput)
                onDispose { dispatcher.removeInput(backInput) }
            }
            ChogumiTheme {
                val page = LocalAppMotion.current.page
                NavDisplay(
                    backStack = backStack,
                    entryDecorators = listOf(
                        rememberSaveableStateHolderNavEntryDecorator(),
                        rememberPageSheetNavEntryDecorator(registry),
                    ),
                    onBack = { backStack.removeAt(backStack.lastIndex) },
                    // 与 App 同一套转场：前进后退，面板跟着所在页一起离开组合
                    transitionSpec = { chogumiTransition(PageTransitionKind.Forward, page, 1) },
                    popTransitionSpec = { chogumiTransition(PageTransitionKind.Back, page, 1) },
                    entryProvider = { key ->
                        NavEntry(key) {
                            if (key == Route.Community) pageContent() else Text("subpage")
                        }
                    },
                )
            }
        }
        composeRule.waitForIdle()
    }

    @Composable
    private fun PageWithSingleSheet() {
        var open by rememberSaveable { mutableStateOf(false) }
        sheetOpen = open
        Column(Modifier.fillMaxSize()) {
            Button(onClick = { open = true }, modifier = Modifier.testTag(OPEN)) { Text("open") }
            Button(onClick = { backStack.add(Route.MyTopics) }, modifier = Modifier.testTag(SUBPAGE)) { Text("subpage") }
        }
        if (open) {
            PageModalSheet(
                onDismiss = {
                    dismissed++
                    open = false
                },
                fullHeight = true,
            ) { Text("sheet", Modifier.testTag(SHEET)) }
        }
    }

    @Composable
    private fun PageWithNestedSheet(allowOuter: Boolean = true) {
        var outerOpen by rememberSaveable { mutableStateOf(false) }
        Column(Modifier.fillMaxSize()) {
            Button(onClick = { outerOpen = true }, modifier = Modifier.testTag(OPEN)) { Text("open") }
        }
        if (outerOpen && allowOuter) {
            ScrollableModalSheet(onDismiss = { outerOpen = false }) {
                var innerUser by rememberSaveable { mutableStateOf<String?>(null) }
                observedInnerUser = innerUser
                Text("outer", Modifier.testTag(OUTER_SHEET))
                Button(onClick = { innerUser = "u1" }, modifier = Modifier.testTag(AVATAR_1)) { Text("avatar1") }
                Button(onClick = { innerUser = "u2" }, modifier = Modifier.testTag(AVATAR_2)) { Text("avatar2") }
                innerUser?.let { user ->
                    PageModalSheet(onDismiss = { innerUser = null }, fullHeight = false) {
                        Text("card:$user", Modifier.testTag(INNER_CARD))
                        Button(onClick = { backStack.add(Route.MyTopics) }, modifier = Modifier.testTag(PROFILE)) { Text("profile") }
                    }
                }
            }
        }
    }

    @Composable
    private fun PageWithStackedSheets() {
        var openA by rememberSaveable { mutableStateOf(false) }
        var openB by rememberSaveable { mutableStateOf(false) }
        observedOpenA = openA
        observedOpenB = openB
        Column(Modifier.fillMaxSize()) {
            Button(onClick = { openB = true }, modifier = Modifier.testTag(OPEN_B)) { Text("open_b") }
        }
        if (openA) {
            PageModalSheet(onDismiss = { openA = false }, fullHeight = false) {
                Text("sheet_a", Modifier.testTag(SHEET_A))
                Button(onClick = { backStack.add(Route.MyTopics) }, modifier = Modifier.testTag(SUBPAGE_FROM_A)) { Text("subpage") }
            }
        }
        if (openB) {
            PageModalSheet(onDismiss = { openB = false }, fullHeight = false) {
                Text("sheet_b", Modifier.testTag(SHEET_B))
                Button(onClick = { openA = true }, modifier = Modifier.testTag(OPEN_A_FROM_B)) { Text("open_a") }
            }
        }
    }

    private companion object {
        const val OPEN = "open"
        const val SUBPAGE = "subpage"
        const val SHEET = "sheet"
        const val OUTER_SHEET = "outer_sheet"
        const val AVATAR_1 = "avatar_1"
        const val AVATAR_2 = "avatar_2"
        const val INNER_CARD = "inner_card"
        const val PROFILE = "profile"
        const val OPEN_B = "open_b"
        const val OPEN_A_FROM_B = "open_a_from_b"
        const val SUBPAGE_FROM_A = "subpage_from_a"
        const val SHEET_A = "sheet_a"
        const val SHEET_B = "sheet_b"
    }
}
