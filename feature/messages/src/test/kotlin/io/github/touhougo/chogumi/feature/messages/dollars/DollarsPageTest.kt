package io.github.touhougo.chogumi.feature.messages.dollars

import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import io.github.touhougo.chogumi.core.data.repository.RoomNotes
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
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

    private val sent = mutableIntStateOf(0)
    private val persisted = androidx.compose.runtime.mutableStateOf<SubmissionId?>(null)
    private var submitted: SubmissionId? = null
    private val outgoing = mutableListOf<String>()
    private val profiles = mutableListOf<String>()


    @Test
    fun 提供带筛选的消息搜索() {
        show()
        compose.onNodeWithContentDescription("查找消息").performClick()
        compose.onNodeWithText("提及我").assertExists()
    }

    @Test
    fun 长按操作整行可点_点右边空白也能回复() {
        show(DollarsMessage("5", 7, "海盐", null, 100, "周末再看", false, roomId = 33), connected = true)
        compose.onNodeWithText("周末再看").performTouchInput { longClick() }
        listOf("回复", "提及 海盐", "复制文字", "收藏", "在聊天室屏蔽").forEach { label ->
            compose.onNodeWithText(label).assertWidthIsAtLeast(320.dp).assertHeightIsAtLeast(48.dp)
        }
        compose.onNodeWithText("回复").performTouchInput { click(Offset(right - 10f, centerY)) }
        compose.onNodeWithText("回复 海盐", substring = true).assertIsDisplayed()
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
    fun 出发消息消失后按另一条可见消息的偏移返回() {
        val reader = RoomReader()
        val other = RoomPosition("other", -72)
        reader.rememberOrigin(listOf(RoomPosition("source", 3), other))
        reader.rememberOrigin(listOf(RoomPosition("hidden", 8)))
        assertEquals(other, reader.takeOrigin(setOf("other")))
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
        val first = requireNotNull(submitted)
        persisted.value = first
        compose.waitForIdle()
        assertEquals(null, media.bytes)
        compose.runOnIdle { media.attachPhoto(Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888), byteArrayOf(4, 5, 6)) }
        compose.onNodeWithContentDescription("发送").performClick()
        val next = byteArrayOf(7, 8, 9)
        compose.runOnIdle { media.attachPhoto(Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888), next) }
        persisted.value = requireNotNull(submitted)
        compose.waitForIdle()
        assertTrue(media.bytes === next)
    }

    @Test
    fun 上一条回执晚到不能清掉下一条图片() {
        val media = RoomMedia(ApplicationProvider.getApplicationContext())
        show(connected = true, photo = media)
        compose.onNodeWithText("公开发言…").performTextInput("相同文字")
        compose.onNodeWithContentDescription("发送").performClick()
        persisted.value = requireNotNull(submitted)
        compose.onNodeWithText("公开发言…").performTextInput("相同文字")
        val next = byteArrayOf(4, 5, 6)
        compose.runOnIdle { media.attachPhoto(Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888), next) }
        compose.waitForIdle()
        sent.intValue++
        compose.onNodeWithText("相同文字").assertIsDisplayed()
        compose.waitForIdle()
        assertTrue(media.bytes === next)
    }

    private fun show(
        message: DollarsMessage = DollarsMessage("5", 3, "小野", null, 100, "你好", false),
        connected: Boolean = false,
        rows: List<DollarsMessage> = listOf(message),
        read: String? = null,
        photo: RoomMedia? = null,
    ) {
        val history = DollarsHistory(connected = connected).merge(rows)
        val notes = androidx.compose.runtime.mutableStateOf(RoomNotes(enhanced = connected, read = read))
        compose.setContent {
            ChogumiTheme {
                PageSheetTestHost {
                    DollarsPage(
                        DollarsState(Load.Ready(history), sent = sent.intValue, viewer = 42, persisted = persisted.value,
                            notes = notes.value),
                        failures = remember { FailureNotices() },
                        gate = rememberLoginGate(true) {},
                        media = photo ?: rememberRoomMedia {},
                        onBack = {},
                        onUserClick = { profiles += it },
                        onRetry = {},
                        onSubject = {},
                        event = {
                            if (it is ChatEvent.Send) {
                                submitted = it.id
                                outgoing += it.text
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
    fun 长按只插入昵称_只在本次消息存储成功后清空输入() {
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
        persisted.value = submitted
        send.assertIsNotEnabled()
        compose.onNodeWithText("公开发言…").assertExists()
    }
}
