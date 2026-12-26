package io.github.touhougo.chogumi.feature.messages.dollars

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.touhougo.chogumi.core.common.notice.FailureNotices
import io.github.touhougo.chogumi.core.data.repository.RoomNotes
import io.github.touhougo.chogumi.core.foundation.Load
import io.github.touhougo.chogumi.core.model.CollectionType
import io.github.touhougo.chogumi.core.model.DollarsHistory
import io.github.touhougo.chogumi.core.model.SubjectBo
import io.github.touhougo.chogumi.core.model.SubjectType
import io.github.touhougo.chogumi.core.model.ThemeColorMode
import io.github.touhougo.chogumi.core.model.ThemePreferences
import io.github.touhougo.chogumi.core.model.ThemePreset
import io.github.touhougo.chogumi.core.model.UserCollectionBo
import io.github.touhougo.chogumi.core.model.DollarsMessage
import io.github.touhougo.chogumi.core.model.DollarsReaction
import io.github.touhougo.chogumi.core.ui.common.rememberLoginGate
import io.github.touhougo.chogumi.core.ui.testing.PageSheetTestHost
import io.github.touhougo.chogumi.core.ui.testing.VisualCapture
import io.github.touhougo.chogumi.core.ui.testing.saveScreenshot
import io.github.touhougo.chogumi.core.ui.theme.ChogumiTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@VisualCapture
@RunWith(AndroidJUnit4::class)
class DollarsScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private var dark by mutableStateOf(false)

    @Test
    fun `448dp浅深色`() = capture(width = 448, height = 920, fontScale = 1f, prefix = "448")

    @Test
    fun `380dp字号一点一倍浅深色`() = capture(width = 380, height = 960, fontScale = 1.1f, prefix = "380-font1.1")

    @Test
    fun `带侧栏后的544dp会话浅深色`() = capture(width = 544, height = 960, fontScale = 1f, prefix = "544")

    @Test
    fun `800dp浅深色`() = capture(width = 800, height = 820, fontScale = 1f, prefix = "800")

    private fun capture(width: Int, height: Int, fontScale: Float, prefix: String) {
        val close = compose.onNode(hasContentDescription("关闭") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        val failures = FailureNotices()
        val users = mapOf(42 to "林夏", 12 to "白羽", 31 to "青柠", 53 to "海盐")
        val earlier = listOf(
            12 to "刚到家，准备开播。", 31 to "[audio]https://up.ry.mk/sample.m4a[/audio]等等我，我还在片头。",
            42 to "这集的片头换了？", 53 to "是！多了海边那段。", 53 to "车站也变了。",
            31 to "有没有人注意到最后一排？", 12 to "我回去看了一眼。",
            42 to "右边的窗户有倒影。", 31 to "我还以为是灯光呢。",
            12 to "我把第一集也翻出来了。", 53 to "这个细节也太隐蔽了。",
            42 to "快进到片尾前两分钟。", 31 to "看到了！", 12 to "下一集什么时候更新？",
        ).mapIndexed { i, (uid, body) ->
            DollarsMessage("old$i", uid, users.getValue(uid), null, 1_699_999_100L + i * 60, body, uid == 42, roomId = 101L + i)
        }
        val rows = listOf(
            12 to "还有人一起看吗？",
            31 to "我刚看完第六集。",
            31 to "片尾等一等，还有一小段。",
            42 to "这个镜头好像在第一集出现过。",
            12 to "是开场时那个车站吧？",
            42 to "[quote=5][/quote]是同一站，连电线杆都没变。",
            53 to "这次车上多了一个人。",
            53 to "而且站牌的字也变了。",
            31 to "[quote=108][/quote][user=42]林夏[/user] 你看最右边那扇窗。",
            12 to "[mask]橙色背包里面藏着一封信。[/mask]",
            42 to "我先追上进度，明天接着聊。 https://bgm.tv/subject/123",
        ).mapIndexed { index, (uid, body) ->
            DollarsMessage(index.toString(), uid, users.getValue(uid), null, 1_700_000_000L + index * 50,
                body, uid == 42, roomId = index.toLong() + 1, reactions = when (index) {
                    5 -> mapOf(53 to DollarsReaction("(bgm67)", "海盐"), 31 to DollarsReaction("(bgm67)", "青柠"), 42 to DollarsReaction("(bgm38)", "林夏"))
                    7 -> mapOf(42 to DollarsReaction("(bgm63)", "林夏"))
                    else -> emptyMap()
                })
        }

        val state = DollarsState(
            Load.Ready(DollarsHistory(connected = true).merge(earlier + rows)),
            viewer = 42, loaded = true, notes = RoomNotes(enhanced = true, reply = 7L, draft = "我再去看一眼"),
            progress = mapOf(123 to UserCollectionBo(
                123, SubjectType.ANIME, CollectionType.DOING, epStatus = 6,
                subject = SubjectBo(123, SubjectType.ANIME, "海风来信", "", eps = 12),
            )),
        )
        val newer = List(18) { i ->
            val text = when (i) {
                4 -> "[user=42]林夏[/user] 刚才那一幕找到了吗？"
                12 -> "我在等下一集。"
                else -> rows[i % rows.size].body.substringAfterLast("[/quote]").substringAfterLast("[/user]")
            }
            DollarsMessage("new$i", 12, "白羽", null, 1_700_001_000L + i * 60, text, false,
                roomId = 201L + i, parent = if (i == 12) 6L else null)
        }
        val reading = state.copy(
            history = Load.Ready(DollarsHistory(connected = true).merge(earlier + rows + newer)),
            notes = RoomNotes(enhanced = true, read = rows[6].key, anchor = rows.last().key),
        )
        var page by mutableStateOf(reading.copy(history = Load.Pending))
        var normal by mutableStateOf(false)
        compose.setContent {
            val density = LocalDensity.current
            val screenWidth = LocalConfiguration.current.screenWidthDp
            val fittedDensity = Density(
                density = density.density * screenWidth / width,
                fontScale = fontScale,
            )
            CompositionLocalProvider(LocalDensity provides fittedDensity) {
                val theme = if (width == 544) ThemePreferences(ThemeColorMode.PRESET, preset = ThemePreset.PINE) else ThemePreferences()
                ChogumiTheme(darkTheme = dark, themePreferences = theme) {
                    Box(Modifier.width(width.dp).height(height.dp).testTag(CAPTURE_TAG)) {
                        PageSheetTestHost {
                            key(normal) {
                                DollarsPage(page, failures, rememberLoginGate(true) {}, {}, {}, {}, {}, {})
                            }
                        }
                    }
                }
            }
        }
        fun captureThemes(scene: String, menu: Boolean = false) {
            for (night in listOf(false, true)) {
                compose.runOnIdle { dark = night }
                compose.waitForIdle()
                // 长按菜单是独立的 Popup 窗口，只截聊天内容会漏掉整个贴贴菜单。
                val bitmap = if (menu) InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                    else compose.onNodeWithTag(CAPTURE_TAG).captureToImage().asAndroidBitmap()
                saveScreenshot(FOLDER, "$prefix$scene-${if (night) "dark" else "light"}", bitmap)
            }
        }
        captureThemes("-loading")
        compose.onNodeWithContentDescription("聊天室设置").performClick()
        captureThemes("-loading-settings")
        close.performClick()
        compose.runOnIdle { page = reading }
        captureThemes("-unread")
        compose.onNodeWithText("右边的窗户有倒影。", substring = true).performClick()
        captureThemes("-navigation")
        compose.onNodeWithContentDescription("回到刚才").performClick()
        compose.runOnIdle {
            normal = true
            page = state.copy(notes = RoomNotes(enhanced = true))
        }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(9)
        captureThemes("-latest")
        compose.onNodeWithContentDescription("回到最新").performClick()
        compose.onNodeWithContentDescription("查找消息").performClick()
        captureThemes("-search")
        compose.onNodeWithContentDescription("拖动条").performClick()
        captureThemes("-expanded")
        compose.onNodeWithText("提及我").performClick()
        captureThemes("-mentions")
        compose.onNodeWithText("媒体").performClick()
        captureThemes("-media")
        close.performClick()
        compose.onNodeWithContentDescription("添加到消息").performClick()
        captureThemes("-attach", menu = true)
        compose.onNodeWithText("标记文字剧透").performClick()
        compose.runOnIdle { page = state.copy(notes = state.notes.copy(masked = true)) }
        captureThemes("-masked")
        compose.runOnIdle { page = state }
        captureThemes("")
        compose.onNodeWithContentDescription("聊天室设置").performClick()
        captureThemes("-settings")
        compose.onNodeWithText("组件授权").performClick()
        captureThemes("-access")
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("我的收藏").performClick()
        captureThemes("-saved")
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("服务与隐私").performClick()
        captureThemes("-privacy")
        compose.onNodeWithText("连接 Re:Dollars").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("bgm67").performTouchInput { longClick() }
        captureThemes("-users")
        compose.onNodeWithContentDescription("关闭").performTouchInput { click(topCenter + androidx.compose.ui.geometry.Offset(0f, height / 4f)) }
        compose.waitForIdle()
        if (width == 448) {
            compose.onNodeWithText("右边的窗户有倒影。", substring = true).performClick()
            compose.waitForIdle()
            saveScreenshot(FOLDER, "$prefix-return", compose.onNodeWithTag(CAPTURE_TAG).captureToImage().asAndroidBitmap())
            compose.onNodeWithContentDescription("回到刚才").performClick()
            compose.waitForIdle()
        }
        compose.onNodeWithText("而且站牌的字也变了。").performTouchInput { longClick() }
        captureThemes("-actions", menu = true)
    }

    private companion object {
        const val CAPTURE_TAG = "redollars-capture"
        const val FOLDER = "redollars"
    }
}
