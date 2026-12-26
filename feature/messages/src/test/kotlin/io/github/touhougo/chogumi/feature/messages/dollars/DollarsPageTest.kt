package io.github.touhougo.chogumi.feature.messages.dollars

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import androidx.lifecycle.viewModelScope
import io.github.touhougo.chogumi.core.data.repository.RoomNotes
import io.github.touhougo.chogumi.core.data.repository.RoomPost
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.click
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.touhougo.chogumi.core.common.notice.FailureNotices
import io.github.touhougo.chogumi.core.foundation.Load
import io.github.touhougo.chogumi.core.foundation.Outcome
import io.github.touhougo.chogumi.core.model.DollarsHistory
import io.github.touhougo.chogumi.core.model.DollarsMessage
import io.github.touhougo.chogumi.core.model.DollarsReaction
import io.github.touhougo.chogumi.core.ui.common.rememberLoginGate
import io.github.touhougo.chogumi.core.ui.testing.PageSheetTestHost
import io.github.touhougo.chogumi.core.ui.theme.ChogumiTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh-w400dp-h900dp")
class DollarsPageTest {
    @get:Rule
    val compose = createComposeRule()

    private val submitting = androidx.compose.runtime.mutableStateOf<PendingDraft?>(null)
    private val sent = mutableIntStateOf(0)
    private val persisted = androidx.compose.runtime.mutableStateOf<SubmissionId?>(null)
    private var submitted: PendingDraft? = null
    private val outgoing = mutableListOf<String>()
    private val profiles = mutableListOf<String>()
    private val reactions = mutableListOf<Pair<Long, String>>()
    private val attempts = mutableListOf<String>()

    @Test
    fun 点击发送后输入焦点保留且可以连续编辑() {
        show()
        val field = compose.onNode(hasSetTextAction())
        field.performClick().performTextInput("我先说")
        val send = compose.onNodeWithContentDescription("发送")
        send.performTouchInput { click() }
        submitting.value = requireNotNull(submitted)
        field.assertIsEnabled().assertIsFocused()
        send.assertIsNotEnabled()
        field.performTextInput("还有下文")
        persisted.value = requireNotNull(submitted).id
        submitting.value = null
        field.assertIsFocused()
        compose.onNodeWithText("我先说还有下文").assertExists()
        send.performClick()
        assertEquals(listOf("我先说", "我先说还有下文"), outgoing)
    }

    @Test
    fun 待发送记录写入期间重建页面_写入成功后清掉已提交的文字() {
        recreateWhileSaving()
    }

    @Test
    fun 待发送记录写入期间改稿再重建页面_写入成功后保留新文字() {
        recreateWhileSaving("下一条")
    }

    private fun recreateWhileSaving(edit: String? = null) {
        val saved = CompletableDeferred<Unit>()
        val room = object : TestDollarsRoom {
            override val viewer = 42
            override suspend fun notes() = Outcome.Success(RoomNotes(enhanced = false, draft = "试发"))
            override suspend fun read(previous: DollarsHistory) = Outcome.Success(previous)
            override suspend fun save(notes: RoomNotes): Outcome<Unit> {
                if (notes.outbox.isNotEmpty()) saved.await()
                return Outcome.Success(Unit)
            }
            override suspend fun post(message: String) = Outcome.Success(Unit)
            override suspend fun collection(subjectId: Int) = Outcome.Success(null)
            override suspend fun sync(history: DollarsHistory, older: Boolean, refresh: Boolean) = error("未开启组件")
            override suspend fun authorize(token: String, oauth: Boolean) = error("未授权")
            override fun disconnect() = Unit
            override suspend fun react(id: Long, emoji: String) = error("未授权")
            override suspend fun voice(address: String) = error("未请求语音")
            override suspend fun upload(bytes: ByteArray, audio: Boolean) = error("未上传")
        }
        val model = DollarsViewModel(room)
        val page = mutableIntStateOf(0)
        try {
            compose.runOnIdle {
                val watcher = model.viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) { model.watch() }
                watcher.cancel()
            }
            compose.setContent {
                ChogumiTheme {
                    PageSheetTestHost {
                        key(page.intValue) {
                            DollarsPage(
                                model.uiState.collectAsState().value, model.failures, rememberLoginGate(true) {},
                                onBack = {}, onUserClick = {}, onRetry = {}, onSubject = {}, event = model::handle,
                            )
                        }
                    }
                }
            }
            compose.onNodeWithContentDescription("发送").performClick()
            if (edit != null) compose.onNode(hasSetTextAction()).performTextReplacement(edit)
            compose.runOnIdle { page.intValue++ }
            compose.onNode(hasSetTextAction() and hasText(edit ?: "试发")).assertExists()
            compose.onNodeWithContentDescription("发送").assertIsNotEnabled()
            compose.runOnIdle { saved.complete(Unit) }
            compose.onNode(hasSetTextAction() and hasText("试发")).assertDoesNotExist()
            if (edit == null) {
                compose.onNodeWithContentDescription("发送").assertIsNotEnabled()
            } else {
                compose.onNode(hasSetTextAction() and hasText(edit)).assertExists()
                compose.onNodeWithContentDescription("发送").assertIsEnabled()
            }
        } finally {
            saved.complete(Unit)
            model.viewModelScope.cancel()
        }
    }

    @Test
    fun 回执未到也能点引用且待核对不拦截下一条发言() {
        val previous = DollarsMessage("p", 42, "海盐", null, 123, "别跳片尾", true, roomId = 321)
        val post = RoomPost("[quote=321][/quote]看到了", seen = emptySet())
        val following = (1..24).map { i -> DollarsMessage("a$i", 9, "青柠", null, 123L + i, "消息$i", false) }
        show(rows = listOf(previous) + following, connected = true, outbox = listOf(post))
        compose.onNodeWithText("尚未确认").assertIsDisplayed()
        compose.onNodeWithText("重新发送").assertDoesNotExist()
        compose.onNode(hasText("海盐") and hasText("别跳片尾")).performClick()
        compose.onNodeWithContentDescription("回到刚才").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextInput("有彩蛋")
        compose.onNodeWithContentDescription("发送").performClick()
        assertEquals(listOf("有彩蛋"), outgoing)
    }

    @Test
    fun 查看贴贴无需授权_按原码区分名单且能访问主页() {
        show(DollarsMessage("5", 7, "海盐", null, 100, "周末再看", false, roomId = 33,
            reactions = mapOf(31 to DollarsReaction("(bgm63)"), 53 to DollarsReaction("(bgm67)", "薄荷"))), connected = true)
        compose.onNodeWithContentDescription("bgm63").performTouchInput { longClick() }
        compose.onNodeWithText("#31").assertIsDisplayed()
        compose.onNodeWithText("薄荷").assertDoesNotExist()
        compose.onNode(isPopup()).assertDoesNotExist()
        compose.onNodeWithText("组件独立授权").assertDoesNotExist()
        compose.onNodeWithText("#31").performClick()
        assertEquals(listOf("31"), profiles)
        assertTrue(reactions.isEmpty())
    }

    @Test
    fun 设置入口整行可点且保留提醒选择() {
        show(connected = true)
        compose.onNodeWithContentDescription("聊天室设置").performClick()
        compose.onNodeWithText("我的收藏").assertWidthIsAtLeast(300.dp).assertHeightIsAtLeast(48.dp)
        compose.onNodeWithContentDescription("静音").performClick().assertIsSelected()
        compose.onNodeWithText("我的收藏").performTouchInput { click(Offset(width - 12f, center.y)) }
        compose.onNodeWithText("已加载的消息中没有匹配结果").assertIsDisplayed()
    }

    @Test
    fun 引用定位先经过中间帧再抵达原消息() {
        val rows = (1..50).map { i ->
            DollarsMessage("$i", i, "成员$i", null, 100L + i, "发言$i", false,
                roomId = i.toLong(), parent = if (i == 50) 20L else null)
        }
        show(connected = true, rows = rows)
        // 动效中气泡会离开预取窗口。比较真实列表的滚动量，不依赖 Compose 保留屏外行的时长。
        val stream = compose.onNode(hasScrollAction() and hasAnyDescendant(hasText("发言", substring = true)))
        fun position() = stream.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        val start = position()
        val middle: Float
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithText("发言20", substring = true).performClick()
            compose.mainClock.advanceTimeBy(64)
            middle = position()
            assertTrue("列表应已离开最新一条", middle > start)
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.onNodeWithText("发言20").assertIsDisplayed()
        assertTrue("中间帧不应已到终点", position() > middle)
    }

    @Test
    fun 长按气泡显示共用贴贴_点击向组件发带括号的表情码() {
        show(DollarsMessage("5", 7, "海盐", null, 100, "周末再看", false, roomId = 33),
            connected = true, authorized = true)
        compose.onNodeWithText("周末再看").performTouchInput { longClick() }
        compose.onNode(isPopup()).assertIsDisplayed()
        for (code in listOf("bgm67", "bgm63", "bgm38", "bgm124", "bgm46", "bgm106")) {
            compose.onNodeWithContentDescription(code).assertIsDisplayed()
        }
        compose.onNodeWithContentDescription("bgm74").assertIsDisplayed()
        compose.onNodeWithContentDescription("bgm67").performClick()
        compose.onNode(isPopup()).assertDoesNotExist()
        assertEquals(listOf(33L to "(bgm67)"), reactions)
        assertTrue(outgoing.isEmpty())
    }

    @Test
    fun 收到同款贴贴显示一张图和人数_点已选格用原码取消() {
        show(DollarsMessage("5", 7, "海盐", null, 100, "周末再看", false, roomId = 33,
            reactions = mapOf(42 to DollarsReaction("(bgm63)"), 31 to DollarsReaction("(bgm63)"), 53 to DollarsReaction("👀"))), connected = true, authorized = true)
        compose.onNodeWithText("(bgm63)").assertDoesNotExist()
        compose.onNodeWithContentDescription("bgm63").assertIsDisplayed().assertIsOn()
        compose.onNodeWithText("2").assertIsDisplayed()
        compose.onNodeWithText("👀").assertIsDisplayed()
        compose.onNodeWithText("周末再看").performTouchInput { longClick() }
        compose.onNode(hasContentDescription("bgm63") and hasAnyAncestor(isPopup())).assertIsSelected().performClick()
        assertEquals(listOf(33L to "(bgm63)"), reactions)
    }

    @Test
    fun 点击贴贴只触发一次发送_长按查看昵称不发送() {
        show(DollarsMessage("5", 7, "海盐", null, 100, "周末再看", false, roomId = 33,
            reactions = mapOf(53 to DollarsReaction("(bgm67)", "薄荷"))), connected = true, authorized = true)
        val chip = compose.onNodeWithContentDescription("bgm67")
        chip.performTouchInput { click() }
        chip.performTouchInput { longClick() }
        compose.onNodeWithText("薄荷").assertIsDisplayed()
        assertEquals(listOf(33L to "(bgm67)"), reactions)
    }

    @Test
    fun 在线状态默认不分享_切换后反映当前选择() {
        show(connected = true)
        compose.onNodeWithContentDescription("聊天室设置").performClick()
        val toggle = compose.onNodeWithText("分享在线状态")
        toggle.performScrollTo().assertIsOff().performClick()
        toggle.assertIsOn().performClick()
        toggle.assertIsOff()
    }

    @Test
    fun 自己的消息能编辑_撤回前确认且取消仍保留消息() {
        show(DollarsMessage("mine", 42, "本人", null, 120, "保留原文", true, roomId = 91), connected = true, authorized = true)
        compose.onNodeWithText("保留原文").performTouchInput { longClick() }
        compose.onNodeWithText("编辑").assertIsDisplayed()
        compose.onNodeWithText("撤回").performClick()
        compose.onNodeWithText("从 Re:Dollars 撤回消息？").assertIsDisplayed()
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithText("保留原文").assertIsDisplayed()
    }

    @Test
    fun 未授权的贴贴先请求授权() {
        show(DollarsMessage("5", 7, "海盐", null, 100, "周末再看", false, roomId = 33), connected = true)
        compose.onNodeWithText("周末再看").performTouchInput { longClick() }
        compose.onNodeWithText("编辑").assertDoesNotExist()
        compose.onNodeWithText("撤回").assertDoesNotExist()
        compose.onNodeWithContentDescription("bgm38").performClick()
        compose.onNodeWithText("组件独立授权").assertIsDisplayed()
        assertTrue(reactions.isEmpty())
    }

    @Test
    fun 贴贴授权失败保留令牌_原样重试成功后关闭面板() {
        show(connected = true)
        compose.onNodeWithContentDescription("聊天室设置").performClick()
        compose.onNodeWithText("组件授权").performClick()
        compose.onNodeWithText("通过 Bangumi 授权").assertExists()
        compose.onNode(hasSetTextAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
            .performTextInput("sample")
        compose.onNodeWithText("验证身份").performClick()
        compose.onNodeWithText("组件独立授权").assertIsDisplayed()
        compose.onNodeWithText("验证身份").assertIsEnabled().performClick()
        compose.onNodeWithText("组件独立授权").assertDoesNotExist()
        assertEquals(listOf("sample", "sample"), attempts)
    }

    @Test
    fun 原站模式长按只有本地操作() {
        show()
        compose.onNodeWithText("你好").performTouchInput { longClick() }
        compose.onNode(isPopup()).assertIsDisplayed()
        compose.onNodeWithContentDescription("bgm67").assertDoesNotExist()
        compose.onNodeWithText("回复").assertDoesNotExist()
        compose.onNodeWithText("复制文字").assertIsDisplayed()
    }


    @Test
    fun 提供带筛选的消息搜索() {
        show()
        compose.onNodeWithContentDescription("查找消息").performClick()
        compose.onNodeWithText("提及我").assertExists()
    }

    @Test
    @Config(qualifiers = "zh-w544dp-h1200dp")
    fun 长列表展开后搜索结果用到面板底边() {
        show(rows = timeline())
        compose.onNodeWithContentDescription("查找消息").performClick()
        compose.onNodeWithContentDescription("拖动条").performClick()
        val screen = compose.onRoot().getUnclippedBoundsInRoot()
        val list = compose.onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText("成员80")))
            .getUnclippedBoundsInRoot()
        assertTrue("面板已展开", list.top < screen.bottom / 2)
        val gap = screen.bottom - list.bottom
        assertTrue("搜索列表底部空隙 $gap", gap in 0.dp..48.dp)
    }

    @Test
    fun 从设置查看空收藏时面板随内容收短() {
        show(rows = timeline(), connected = true)
        compose.onNodeWithContentDescription("聊天室设置").performClick()
        compose.onNodeWithText("我的收藏").performClick()
        compose.onNodeWithText("已加载的消息中没有匹配结果").assertIsDisplayed()
        val bottom = compose.onNodeWithText("加载更早的消息").getUnclippedBoundsInRoot().bottom
        val gap = compose.onRoot().getUnclippedBoundsInRoot().bottom - bottom
        assertTrue("空收藏操作下方留白 $gap", gap in 0.dp..80.dp)
    }

    private fun showLoadingRoom(): androidx.compose.runtime.MutableState<Load<DollarsHistory>> {
        val history = androidx.compose.runtime.mutableStateOf<Load<DollarsHistory>>(Load.Pending)
        compose.setContent {
            ChogumiTheme {
                PageSheetTestHost {
                    DollarsPage(
                        DollarsState(history.value, loaded = true, notes = RoomNotes(enhanced = true)),
                        remember { FailureNotices() }, rememberLoginGate(true) {}, {}, {}, {}, {}, {},
                    )
                }
            }
        }
        return history
    }

    @Test
    fun 消息未就绪时从设置不能打开空白的搜索面板() {
        val history = showLoadingRoom()
        compose.onNodeWithContentDescription("聊天室设置").performClick()
        val saved = compose.onNodeWithText("我的收藏")
        val media = compose.onNodeWithText("图片与语音")
        saved.assertIsNotEnabled()
        media.assertIsNotEnabled()
        compose.onNodeWithText("服务与隐私").assertIsEnabled()
        history.value = Load.Ready(DollarsHistory(timeline(), connected = true))
        media.assertIsEnabled()
        saved.assertIsEnabled().performClick()
        compose.onNodeWithText("收藏").assertIsSelected()
    }

    @Test
    fun 从收藏返回后可以继续打开媒体与设置() {
        show(rows = timeline(), connected = true)
        compose.onNodeWithContentDescription("聊天室设置").performClick()
        compose.onNodeWithText("我的收藏").performClick()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("图片与语音").performClick()
        compose.onNodeWithText("媒体").assertIsSelected()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("组件授权").assertIsDisplayed()
    }

    @Test
    fun 长按操作整行可点_点右边空白也能回复() {
        show(DollarsMessage("5", 7, "海盐", null, 100, "周末再看", false, roomId = 33), connected = true)
        compose.onNodeWithText("周末再看").performTouchInput { longClick() }
        // 分组菜单和消息气泡分属两个窗口，所有操作要覆盖菜单的整行，包含文字右侧的留白。
        val menu = compose.onNode(isPopup()).assertIsDisplayed().assertWidthIsEqualTo(280.dp)
        val width = menu.getUnclippedBoundsInRoot().let { it.right - it.left }
        val message = compose.onNodeWithText("周末再看").fetchSemanticsNode()
        val popup = menu.fetchSemanticsNode()
        val top = popup.positionOnScreen.y
        val textTop = message.positionOnScreen.y
        assertTrue("长按菜单遮住正文：菜单 $top 至 ${top + popup.size.height}，正文 $textTop 至 ${textTop + message.size.height}",
            top + popup.size.height <= textTop || top >= textTop + message.size.height)
        listOf("回复", "提及 海盐", "复制文字", "收藏", "在聊天室屏蔽").forEach { label ->
            compose.onNodeWithText(label).assertWidthIsEqualTo(width).assertHeightIsAtLeast(48.dp)
        }
        compose.onNodeWithText("回复").performTouchInput { click(Offset(right - 10f, centerY)) }
        compose.onNodeWithText("回复 海盐", substring = true).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "zh-w800dp-h820dp")
    fun 宽屏留得下操作菜单时贴着自己和对方的气泡侧边打开() {
        val other = DollarsMessage("5", 7, "海盐", null, 100, "周末再看", false, roomId = 33)
        val mine = DollarsMessage("6", 42, "林夏", null, 110, "还有彩蛋", true, roomId = 34)
        show(connected = true, rows = listOf(other, mine))
        for (row in listOf(other, mine)) {
            val text = compose.onNodeWithText(row.body)
            text.performTouchInput { longClick() }
            val message = text.fetchSemanticsNode()
            val menu = compose.onNode(isPopup()).assertIsDisplayed().fetchSemanticsNode()
            val left = menu.positionOnScreen.x
            val x = message.positionOnScreen.x
            assertTrue("菜单和正文横向重叠：菜单 $left 至 ${left + menu.size.width}，正文 $x 至 ${x + message.size.width}",
                if (row.mine) left + menu.size.width <= x else left >= x + message.size.width)
            compose.onNodeWithText("收藏").performClick()
            compose.onNode(isPopup()).assertDoesNotExist()
        }
    }

    @Test
    fun 屏蔽需要确认_取消后仍可对原消息操作() {
        val first = DollarsMessage("5", 7, "海盐", null, 100, "周末再看", false, roomId = 33)
        show(connected = true, rows = listOf(first, first.copy(id = "6", body = "你好", roomId = 34)))
        compose.onNodeWithText("周末再看").performClick()
        compose.onNodeWithText("回复").performClick()
        compose.onNodeWithText("你好").performTouchInput { longClick() }
        compose.onNodeWithText("在聊天室屏蔽").performClick()
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithText("复制文字").assertIsDisplayed()
        compose.onNodeWithText("在聊天室屏蔽").performClick()
        compose.onNodeWithText("确定").performClick()
        compose.onNodeWithText("你好").assertDoesNotExist()
        compose.onNodeWithContentDescription("取消回复").assertDoesNotExist()
    }

    @Test
    fun 回复使用组件编号且提及按选择的账号编码() {
        val row = DollarsMessage("12345678", 7, "海盐", null, 100, "周末再看", false, roomId = 33)
        show(row, connected = true)
        compose.onNodeWithText("周末再看").performClick()
        compose.onNodeWithText("回复").performClick()
        compose.onNodeWithContentDescription("海盐").performTouchInput { longClick() }
        compose.onNodeWithText("@海盐 ").performTextInput("好")
        compose.onNodeWithContentDescription("发送").performClick()
        assertEquals(listOf("[quote=33][/quote][user=7]海盐[/user] 好"), outgoing)
    }

    @Test
    fun 回复预览点明对象_取消保留已输入的文字() {
        val post = DollarsMessage("r", 7, "海盐", null, 123, "别跳片尾", false, roomId = 321)
        show(post, connected = true)
        compose.onNodeWithText("别跳片尾").performClick()
        compose.onNodeWithText("回复").performClick()
        compose.onNodeWithText("回复 海盐", substring = true).assertIsDisplayed()
        compose.onNodeWithText("公开发言…").performTextInput("再看一遍")
        compose.onNodeWithContentDescription("取消回复").performClick()
        compose.onNodeWithText("回复 海盐", substring = true).assertDoesNotExist()
        compose.onNodeWithText("再看一遍").assertIsDisplayed()
        compose.onNodeWithContentDescription("发送").performClick()
        assertEquals(listOf("再看一遍"), outgoing)
    }

    @Test
    fun 整条剧透主动点开前不显示正文() {
        show(DollarsMessage("abc", 7, "海盐", null, 100, "[mask]有人到了站台[/mask]", false))
        compose.onNodeWithText("有人到了站台").assertDoesNotExist()
        compose.onNodeWithText("剧透内容，点按查看").performClick()
        compose.onNodeWithText("有人到了站台").assertIsDisplayed()
    }

    @Test
    fun 展开剧透后收到第一条贴贴再撤回_正文保持展开() {
        val message = DollarsMessage("abc", 7, "海盐", null, 100, "[mask]有人到了站台[/mask]", false, roomId = 33)
        val observed = androidx.compose.runtime.mutableStateOf(DollarsHistory(listOf(message), connected = true))
        showHistory(observed)
        compose.onNodeWithText("剧透内容，点按查看").performClick()
        compose.onNodeWithText("有人到了站台").assertIsDisplayed()
        val reacted = message.copy(reactions = mapOf(53 to DollarsReaction("(bgm67)", "薄荷")))
        observed.value = DollarsHistory(listOf(reacted), connected = true)
        compose.onNodeWithText("有人到了站台").assertIsDisplayed()
        observed.value = DollarsHistory(listOf(message), connected = true)
        compose.onNodeWithText("有人到了站台").assertIsDisplayed()
    }

    @Test
    fun 展开的剧透滚出列表再回来仍然展开_同文的另一条仍遮挡() {
        val row = DollarsMessage("last", 7, "海盐", null, 201, "[mask]站台上多了一个人[/mask]", false)
        show(rows = listOf(row.copy(id = "first", timestamp = 99)) + timeline() + row)
        val list = compose.onNode(hasScrollToIndexAction())
        val hidden = compose.onNodeWithText("剧透内容，点按查看")
        val revealed = compose.onNodeWithText("站台上多了一个人")
        hidden.performClick()
        revealed.assertIsDisplayed()
        list.performScrollToIndex(81)
        hidden.assertIsDisplayed()
        revealed.assertDoesNotExist()
        list.performScrollToIndex(0)
        revealed.assertIsDisplayed()
        hidden.assertDoesNotExist()
    }

    @Test
    fun 未读线要在第一条未读消息上方() {
        val before = DollarsMessage("first", 9, "海盐", null, 100, "刚看完", false)
        val after = before.copy(id = "next", timestamp = 160, body = "有片尾")
        show(rows = listOf(before, after), read = before.key)
        val line = compose.onNodeWithText("以下是新消息").fetchSemanticsNode().boundsInRoot
        assertTrue(compose.onNodeWithText("刚看完").fetchSemanticsNode().boundsInRoot.bottom <= line.top)
        assertTrue(line.bottom <= compose.onNodeWithText("有片尾").fetchSemanticsNode().boundsInRoot.top)
    }

    @Test
    fun 同一个人连发只显示组尾头像() {
        val a = DollarsMessage("1", 7, "青柠", null, 120, "刚看完", false)
        show(rows = listOf(a, a.copy(id = "2", timestamp = 170, body = "还有片尾")))
        compose.onAllNodesWithContentDescription("青柠").assertCountEquals(1)
        compose.onNodeWithText("刚看完").assertIsDisplayed()
        compose.onNodeWithText("还有片尾").assertIsDisplayed()
    }

    @Test
    fun 两次引用跳转仍能逐级回到出发消息() {
        val rows = (1..55).map { i ->
            val parent = when (i) { 55 -> 29L; 29 -> 4L; else -> null }
            DollarsMessage(
                "$i", i, "成员$i", null, 100L + i, "第 $i 条发言", false, roomId = i.toLong(), parent = parent,
            )
        }
        show(connected = true, rows = rows)
        fun top(index: Int) = compose.onNodeWithText("第 $index 条发言").fetchSemanticsNode().boundsInRoot.top
        val start = top(55)
        compose.onNodeWithText("第 29 条发言", substring = true).performClick()
        val middle = top(29)
        compose.onNodeWithText("第 4 条发言", substring = true).performClick()
        compose.onNodeWithText("第 4 条发言").assertIsDisplayed()
        compose.onNodeWithContentDescription("回到刚才").performClick()
        assertEquals(middle, top(29), 1f)
        compose.onNodeWithContentDescription("回到刚才").performClick()
        assertEquals(start, top(55), 1f)
    }

    @Test
    fun 出发消息消失后按另一条可见消息的偏移返回() = runBlocking {
        val reader = RoomReader()
        val other = RoomPosition("other", -72)
        reader.rememberOrigin(listOf(RoomPosition("source", 3), other))
        reader.rememberOrigin(listOf(RoomPosition("hidden", 8)))
        var landed: RoomPosition? = null
        reader.restoreOrigin(setOf("other")) { landed = it }
        assertEquals(other, landed)
        assertEquals(0, reader.depth)
    }

    @Test
    fun 跨日长间隔未读线和匿名消息都要分组() {
        val first = DollarsMessage("a", 7, "青柠", null, 86_390, "今晚", false)
        val rows = listOf(first, first.copy(timestamp = 86_420), first.copy(timestamp = 86_601),
            first.copy(timestamp = 86_602), first.copy(timestamp = 86_603, uid = 0), first.copy(timestamp = 86_604, uid = 0))
        val lines = roomLines(rows, rows[3].key, java.time.ZoneOffset.UTC)
        assertEquals(listOf(true, true, false, false, false, false), lines.map { it.day })
        assertEquals(true, lines.all { it.starts && it.ends })
    }

    @Test
    fun 存储完成只清本次提交的图片() {
        val media = RoomMedia(ApplicationProvider.getApplicationContext())
        show(connected = true, photo = media)
        compose.runOnIdle { media.attachPhoto(Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888), byteArrayOf(1, 2, 3)) }
        compose.onNodeWithContentDescription("发送").performClick()
        val first = requireNotNull(submitted).id
        persisted.value = first
        compose.waitForIdle()
        assertEquals(null, media.bytes)
        compose.runOnIdle { media.attachPhoto(Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888), byteArrayOf(4, 5, 6)) }
        compose.onNodeWithContentDescription("发送").performClick()
        val next = byteArrayOf(7, 8, 9)
        compose.runOnIdle { media.attachPhoto(Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888), next) }
        persisted.value = requireNotNull(submitted).id
        compose.waitForIdle()
        assertTrue(media.bytes === next)
    }

    @Test
    fun 上一条回执晚到不能清掉下一条图片() {
        val media = RoomMedia(ApplicationProvider.getApplicationContext())
        show(connected = true, photo = media)
        compose.onNodeWithText("公开发言…").performTextInput("相同文字")
        compose.onNodeWithContentDescription("发送").performClick()
        persisted.value = requireNotNull(submitted).id
        compose.onNodeWithText("公开发言…").performTextInput("相同文字")
        val next = byteArrayOf(4, 5, 6)
        compose.runOnIdle { media.attachPhoto(Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888), next) }
        compose.waitForIdle()
        sent.intValue++
        compose.onNodeWithText("相同文字").assertIsDisplayed()
        compose.waitForIdle()
        assertTrue(media.bytes === next)
    }

    private fun timeline() = (1..80).map { i ->
        val text = if (i == 36 || i == 57) "[user=42]林夏[/user] 找你$i" else "发言$i"
        DollarsMessage("$i", i, "成员$i", null, 100L + i, text, false,
            roomId = i.toLong(), parent = if (i == 80 || i == 16) 3L else null)
    }

    @Test
    @Config(qualifiers = "zh-w544dp-h960dp")
    fun 连看两条提及只回到出发处一次且可以直接去最新() {
        val rows = timeline()
        show(rows = rows, read = rows[14].key, connected = true)
        fun start() = compose.onNodeWithText("发言16").fetchSemanticsNode().boundsInRoot.top
        val y = start()
        val first = compose.onNodeWithText("提及（2）")
        val point = first.fetchSemanticsNode().boundsInRoot.center
        first.performTouchInput { click() }
        compose.onNodeWithText("找你36", substring = true).assertIsDisplayed()
        val second = compose.onNodeWithText("提及（1）")
        val slot = second.fetchSemanticsNode().boundsInRoot
        // 回位出现后，原触点周围仍应留下完整的 48dp 点击区。
        val radius = with(compose.density) { 24.dp.toPx() }
        assertTrue("原触点 $point，第二条提及 $slot", point.x in (slot.left + radius)..(slot.right - radius))
        second.performTouchInput { click(point - slot.topLeft) }
        compose.onNodeWithText("找你57", substring = true).assertIsDisplayed()
        compose.onNodeWithText("提及（1）").assertDoesNotExist()
        compose.onNodeWithContentDescription("回到刚才").performClick()
        assertEquals(y, start(), 1f)
        compose.onNodeWithContentDescription("回到刚才").assertDoesNotExist()
        compose.onNodeWithContentDescription("回到最新").performClick()
        compose.onNodeWithText("发言80").assertIsDisplayed()
        compose.onNodeWithContentDescription("回到最新").assertDoesNotExist()
    }

    @Test
    fun 三个阅读按钮独立悬在消息上方_空隙可滑动且发送区不动() {
        val rows = timeline()
        show(rows = rows, read = rows[14].key, connected = true)
        fun field() = compose.onNode(hasSetTextAction()).fetchSemanticsNode().boundsInRoot
        val before = field()
        compose.onNodeWithText("发言3", substring = true).performClick()
        assertEquals(before, field())
        val buttons = listOf(
            compose.onNodeWithText("提及（2）"),
            compose.onNodeWithContentDescription("回到刚才"),
            compose.onNodeWithContentDescription("回到最新"),
        ).map { it.assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp).fetchSemanticsNode().boundsInRoot }
        val stream = compose.onNode(hasScrollAction() and hasAnyDescendant(hasText("发言", substring = true)))
        val viewport = stream.fetchSemanticsNode().boundsInRoot
        assertTrue("按钮要浮在消息上，列表底边 ${viewport.bottom}，按钮 $buttons",
            buttons.all { it.top >= viewport.top && it.bottom <= viewport.bottom && it.bottom <= before.top })
        assertTrue(buttons.zipWithNext().all { (a, b) -> a.right < b.left })
        val gap = Offset((buttons[1].right + buttons[2].left) / 2, buttons[1].center.y) - viewport.topLeft
        fun position() = stream.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        val start = position()
        stream.performTouchInput { swipe(gap, gap.copy(y = center.y)) }
        assertTrue("从回位与最新之间起滑时，消息应跟手滚动", position() != start)
        compose.onNodeWithContentDescription("回到最新").performClick()
        compose.onNodeWithText("发言80").assertIsDisplayed()
        compose.onNodeWithContentDescription("回到刚才").assertDoesNotExist()
    }

    @Test
    fun 回到最新单独出现时消息列表不缩短() {
        show(rows = timeline(), connected = true)
        val stream = compose.onNode(hasScrollToIndexAction())
        val before = stream.fetchSemanticsNode().boundsInRoot
        stream.performScrollToIndex(20)
        compose.onNodeWithContentDescription("回到最新").assertIsDisplayed()
        assertEquals("悬浮按钮不能给列表另占一行", before, stream.fetchSemanticsNode().boundsInRoot)
    }

    @Test
    fun 从最新查看引用时只保留一条回去的路径() {
        show(rows = timeline(), connected = true)
        val field = compose.onNode(hasSetTextAction())
        val width = field.fetchSemanticsNode().boundsInRoot.width
        compose.onNodeWithText("发言3", substring = true).performClick()
        compose.onNodeWithContentDescription("回到刚才").assertIsDisplayed()
        compose.onNodeWithContentDescription("回到最新").assertDoesNotExist()
        assertEquals(width, field.fetchSemanticsNode().boundsInRoot.width)
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithContentDescription("回到刚才").performClick()
            compose.mainClock.advanceTimeBy(64)
            compose.onNodeWithContentDescription("回到最新").assertDoesNotExist()
            compose.onNodeWithContentDescription("回到刚才").assertIsDisplayed()
        } finally {
            compose.mainClock.autoAdvance = true
        }
        compose.onNodeWithText("发言80").assertIsDisplayed()
        compose.onNodeWithContentDescription("回到刚才").assertDoesNotExist()
    }

    @Test
    fun 进场输入区保持原位且加载时不可发送() {
        val history = showLoadingRoom()
        val send = compose.onNodeWithContentDescription("发送")
        val before = send.assertIsNotEnabled().fetchSemanticsNode().boundsInRoot
        compose.onNodeWithContentDescription("加载中…").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.onNodeWithText("公开发言…").assertIsDisplayed()
        compose.onNodeWithContentDescription("回到最新").assertDoesNotExist()
        history.value = Load.Ready(DollarsHistory(timeline(), connected = true))
        compose.onNodeWithText("发言80").assertIsDisplayed()
        assertEquals(before, send.fetchSemanticsNode().boundsInRoot)
        compose.onNode(hasSetTextAction()).assertIsEnabled()
        compose.onNodeWithContentDescription("加载中…").assertDoesNotExist()
    }

    @Test
    fun 进场时先恢复了草稿_原消息加载完之前不报引用失效() {
        val history = androidx.compose.runtime.mutableStateOf<Load<DollarsHistory>>(Load.Pending)
        val notes = RoomNotes(enhanced = true, draft = "明天见", reply = 36)
        compose.setContent {
            ChogumiTheme {
                PageSheetTestHost {
                    DollarsPage(
                        DollarsState(history.value, loaded = true, notes = notes),
                        remember { FailureNotices() }, rememberLoginGate(true) {}, {}, {}, {}, {}, {},
                    )
                }
            }
        }
        compose.onNodeWithText("引用的原消息暂不可用").assertDoesNotExist()
        val draft = compose.onNodeWithText("明天见")
        val before = draft.fetchSemanticsNode().boundsInRoot
        compose.onNodeWithContentDescription("发送").assertIsNotEnabled()
        history.value = Load.Ready(DollarsHistory(timeline(), connected = true))
        compose.onNodeWithText("回复 成员36", substring = true).assertIsDisplayed()
        assertEquals(before, draft.fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithContentDescription("发送").assertIsEnabled()
    }

    @Test
    fun 回复草稿中的占位与原文同高且随字号放大() {
        val message = timeline()[3]
        compose.setContent {
            ChogumiTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    for (scale in listOf(1f, 2f)) {
                        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                            Box(Modifier.testTag("loading$scale")) { RoomReplyPreview(null, true, {}, {}) }
                            Box(Modifier.testTag("ready$scale")) { RoomReplyPreview(message, false, {}, {}) }
                        }
                    }
                }
            }
        }
        fun height(tag: String) = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot().let { it.bottom - it.top }
        for (scale in listOf(1f, 2f)) assertEquals(height("ready$scale"), height("loading$scale"))
        assertTrue(height("loading2.0") > height("loading1.0"))
    }

    @Test
    @Config(qualifiers = "zh-w320dp-h800dp")
    fun 紧凑屏双倍字号保留读屏名称和三个独立点击区() {
        val rows = timeline()
        val state = DollarsState(
            Load.Ready(DollarsHistory(rows, connected = true)), viewer = 42,
            notes = RoomNotes(read = rows[14].key, alerts = 0),
        )
        val reader = RoomReader().apply {
            bottom = false
            rememberOrigin(listOf(RoomPosition(rows[14].key, 0)))
        }
        compose.setContent {
            ChogumiTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                    RoomNavigation(state, rows, reader)
                }
            }
        }
        fun button(name: String) = compose.onNode(hasText(name) or hasContentDescription(name))
        val buttons = listOf("提及（2）", "回到刚才", "65 条新消息").map {
            button(it).assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
                .fetchSemanticsNode().boundsInRoot
        }
        assertTrue(buttons.zipWithNext().all { (a, b) -> a.right <= b.left })
        button("提及（2）").performTouchInput { click() }
        assertEquals(RoomMove.Find(rows[35].key, mention = true), reader.target)
    }

    @Test
    fun 同屏引用只高亮_不制造无处可去的返回键() {
        val before = DollarsMessage("1", 8, "海盐", null, 100, "看到了", false, roomId = 8)
        val after = DollarsMessage("2", 42, "林夏", null, 110, "我也看到了", true, parent = 8)
        show(rows = listOf(before, after), connected = true)
        compose.onNode(hasText("海盐") and hasText("看到了")).performClick()
        compose.onNodeWithContentDescription("回到刚才").assertDoesNotExist()
        compose.onNodeWithContentDescription("回到最新").assertDoesNotExist()
    }

    private fun showHistory(observed: androidx.compose.runtime.State<DollarsHistory>) {
        val lastRead = observed.value.messages.last().key
        compose.setContent {
            ChogumiTheme {
                PageSheetTestHost {
                    DollarsPage(
                        DollarsState(Load.Ready(observed.value), viewer = 42, loaded = true,
                            notes = RoomNotes(enhanced = true, read = lastRead)),
                        remember { FailureNotices() }, rememberLoginGate(true) {}, {}, {}, {}, {}, {},
                    )
                }
            }
        }
    }

    @Test
    fun 读引用时来新消息_可以选择回原位也可以直接看新消息() {
        val observed = androidx.compose.runtime.mutableStateOf(DollarsHistory(timeline(), connected = true))
        showHistory(observed)
        compose.onNodeWithText("发言3", substring = true).performClick()
        compose.onNodeWithContentDescription("回到最新").assertDoesNotExist()
        val arrive = DollarsMessage("81", 9, "青柠", null, 190, "刚到的新消息", false)
        observed.value = observed.value.merge(listOf(arrive))
        compose.onNodeWithContentDescription("回到最新").assertIsDisplayed()
        compose.onNodeWithContentDescription("回到刚才").performClick()
        compose.onNodeWithText("发言80").assertIsDisplayed()
        compose.onNodeWithContentDescription("回到最新").performClick()
        compose.onNodeWithText("刚到的新消息").assertIsDisplayed()
    }

    private fun show(
        message: DollarsMessage = DollarsMessage("5", 3, "小野", null, 100, "你好", false),
        connected: Boolean = false,
        authorized: Boolean = false,
        rows: List<DollarsMessage> = listOf(message),
        read: String? = null,
        photo: RoomMedia? = null,
        outbox: List<RoomPost> = emptyList(),
    ) {
        val history = DollarsHistory(connected = connected).merge(rows)
        val verified = androidx.compose.runtime.mutableStateOf(authorized)
        val notes = androidx.compose.runtime.mutableStateOf(RoomNotes(enhanced = connected, read = read, outbox = outbox))
        compose.setContent {
            ChogumiTheme {
                PageSheetTestHost {
                    DollarsPage(
                        DollarsState(Load.Ready(history), sent = sent.intValue, submitting = submitting.value, viewer = 42, persisted = persisted.value,
                            notes = notes.value, authorized = verified.value),
                        failures = remember { FailureNotices() },
                        gate = rememberLoginGate(true) {},
                        media = photo ?: rememberRoomMedia {},
                        onBack = {},
                        onUserClick = { profiles += it },
                        onRetry = {},
                        onSubject = {},
                        event = {
                            if (it is ChatEvent.Send) {
                                submitted = it.pending
                                outgoing += it.text
                            }
                            if (it is ChatEvent.Reaction) reactions += it.id to it.emoji
                            if (it is ChatEvent.Login) {
                                attempts += it.token
                                verified.value = attempts.size == 2
                            }
                            if (it is ChatEvent.Edit) notes.value = it.change(notes.value)
                        },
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
    @Config(qualifiers = "zh-w800dp-h1100dp")
    fun 平板加号在输入框左侧_悬浮菜单选择附件后收起且保留草稿() {
        val media = RoomMedia(ApplicationProvider.getApplicationContext())
        var photos = 0
        var recordings = 0
        media.choosePhoto = { photos++ }
        media.startVoice = { recordings++ }
        show(connected = true, photo = media)
        val add = compose.onNodeWithContentDescription("添加到消息")
        val field = compose.onNode(hasSetTextAction())
        field.performTextInput("继续写")
        val before = field.fetchSemanticsNode().boundsInRoot
        val anchor = add.fetchSemanticsNode().boundsInRoot
        assertTrue(anchor.right <= before.left)
        assertTrue(compose.onNodeWithContentDescription("表情").fetchSemanticsNode().boundsInRoot.center.x > before.center.x)
        assertTrue(compose.onNodeWithContentDescription("发送").fetchSemanticsNode().boundsInRoot.left >= before.right)
        add.performTouchInput { click() }
        compose.onNode(isPopup()).assertExists()
        compose.onNodeWithText("添加到消息").assertDoesNotExist()
        compose.onNodeWithText("选择图片").performClick()
        compose.onNode(isPopup()).assertDoesNotExist()
        assertEquals(before, field.fetchSemanticsNode().boundsInRoot)
        add.performClick()
        compose.onNodeWithText("录制语音").performClick()
        compose.onNode(isPopup()).assertDoesNotExist()
        assertEquals(1, photos)
        assertEquals(1, recordings)
        compose.onNodeWithText("继续写").assertIsDisplayed()
    }

    @Test
    fun 原站模式保留图片语音入口_可以切换剧透或前往连接() {
        show()
        val add = compose.onNodeWithContentDescription("添加到消息")
        add.performClick()
        compose.onNodeWithText("选择图片").assertIsNotEnabled()
        compose.onNodeWithText("录制语音").assertIsNotEnabled()
        compose.onNodeWithText("标记文字剧透").performClick()
        compose.onNode(isPopup()).assertDoesNotExist()
        add.performClick()
        compose.onNodeWithText("取消剧透标记").performClick()
        add.performClick()
        compose.onNodeWithText("连接组件以发送附件").performClick()
        compose.onNode(isPopup()).assertDoesNotExist()
        compose.onNodeWithText("仅使用 Bangumi 原站").assertIsDisplayed()
    }

    @Test
    fun 长按只插入昵称_只在本次消息存储成功后清空输入() {
        show()
        compose.onNodeWithText("Dollars").assertIsDisplayed()
        compose.onNodeWithText("公共聊天室，所有人可见").assertDoesNotExist()
        val send = compose.onNodeWithContentDescription("发送")
        send.assertIsNotEnabled()
        compose.onNodeWithContentDescription("小野").performTouchInput { longClick() }
        compose.onNodeWithText("查看主页").assertDoesNotExist()
        assertEquals(emptyList<String>(), profiles)
        compose.onNodeWithText("@小野 ").performTextInput("周六\n\n好呀")
        send.performClick()
        assertEquals(listOf("@小野 周六\n\n好呀"), outgoing)
        compose.onNodeWithText(outgoing.single()).assertExists()
        persisted.value = submitted?.id
        send.assertIsNotEnabled()
        compose.onNodeWithText("公开发言…").assertExists()
    }
}
