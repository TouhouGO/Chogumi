package io.github.touhougo.chogumi.core.reader

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.asImage
import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.ImageResult
import coil3.request.SuccessResult
import io.github.touhougo.chogumi.core.common.bbcode.BBCodeParser
import io.github.touhougo.chogumi.core.res.R
import io.github.touhougo.chogumi.core.ui.image.ImageViewerPageTag
import io.github.touhougo.chogumi.core.ui.theme.ChogumiTheme
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 遮罩里的图片（`[mask]` 内含 `[img]` / `[photo]`）走正文图片管线渲染：
 * 未揭开时整块以 `#555555` 遮盖，不泄露原图像素、「长图」角标、失败态或大图画廊；
 * 首次点按揭开同一遮罩组（文字与图片同步），再次点按再进全屏看图或打开链接。
 */
@OptIn(DelicateCoilApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "zh-w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BBCodeMaskedImageTest {

    @get:Rule
    val compose = createComposeRule()

    private val resources = InstrumentationRegistry.getInstrumentation().targetContext.resources
    private val spoilerImageTitle = resources.getString(R.string.bbcode_spoiler_image)
    private val maskClickLabel = resources.getString(R.string.bbcode_spoiler_image_tap)
    private val openImageLabel = resources.getString(R.string.image_open)
    private val longImageLabel = resources.getString(R.string.bbcode_long_image)
    private val imageFailedLabel = resources.getString(R.string.image_failed)
    private val closeLabel = resources.getString(R.string.close)

    private val maskedImageNode = SemanticsMatcher("未揭开的遮罩图片") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == maskClickLabel
    }

    private val revealedImageNode = SemanticsMatcher("可打开的图片") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == openImageLabel
    }

    @After
    fun resetImageLoader() {
        SingletonImageLoader.reset()
    }

    @Test
    fun `单独遮罩图片不退化成文字标记_未揭开不漏原图与长图角标_点第一次揭开点第二次看图`() {
        installImageLoader { request ->
            SuccessResult(solidBitmap(300, 3000, AndroidColor.RED).asImage(), request)
        }
        val ast = BBCodeParser.parse("[mask][img]https://example.invalid/tall.png[/img][/mask]")
        compose.setContent {
            ChogumiTheme {
                Box(Modifier.width(300.dp)) { BBCodeText(ast) }
            }
        }
        compose.waitForIdle()

        compose.onAllNodesWithText("[图片]", substring = true).assertCountEquals(0)
        compose.onAllNodes(maskedImageNode).assertCountEquals(1)
        compose.onAllNodes(revealedImageNode).assertCountEquals(0)
        compose.onAllNodesWithText(longImageLabel).assertCountEquals(0)
        compose.onAllNodesWithText(spoilerImageTitle, useUnmergedTree = true).assertCountEquals(1)
        compose.onAllNodesWithText(maskClickLabel, useUnmergedTree = true).assertCountEquals(1)

        // 未揭开前整张图保持长图裁切比例（300×400），但画面中不得泄露任何原图红像素
        val hiddenNode = compose.onNode(maskedImageNode)
        val hiddenBounds = hiddenNode.getUnclippedBoundsInRoot()
        assertEquals(300.dp, hiddenBounds.width)
        assertEquals(400.dp, hiddenBounds.height)
        val hiddenPixels = hiddenNode.captureToImage().toPixelMap()
        assertTrue(
            countRedPixels(hiddenPixels.width, hiddenPixels.height) { x, y -> hiddenPixels[x, y].toArgb() } == 0,
            "未揭开的遮罩图片不得泄露原图像素",
        )
        // 四角内侧避开居中图标与两行提示和圆角边缘，应为遮罩色 #555555
        assertEquals(0xFF555555.toInt(), hiddenPixels[20, 20].toArgb())

        // 第一次点按只揭开遮罩，不直接打开全屏看图
        hiddenNode.performClick()
        compose.waitForIdle()

        compose.onAllNodes(maskedImageNode).assertCountEquals(0)
        compose.onAllNodes(revealedImageNode).assertCountEquals(1)
        compose.onAllNodesWithText(spoilerImageTitle, useUnmergedTree = true).assertCountEquals(0)
        compose.onAllNodesWithText(maskClickLabel, useUnmergedTree = true).assertCountEquals(0)
        compose.onAllNodesWithText(longImageLabel).assertCountEquals(1)
        compose.onAllNodes(hasTestTag(ImageViewerPageTag)).assertCountEquals(0)
        val revealedPixels = compose.onNode(revealedImageNode).captureToImage().toPixelMap()
        assertTrue(
            countRedPixels(revealedPixels.width, revealedPixels.height) { x, y -> revealedPixels[x, y].toArgb() } > 100,
            "揭开后应绘制真实图片像素",
        )

        // 第二次点按打开全屏看图
        compose.onNode(revealedImageNode).performClick()
        compose.waitForIdle()
        compose.onAllNodes(hasTestTag(ImageViewerPageTag)).assertCountEquals(1)
    }

    @Test
    fun `遮罩中的 photo 标签按真实图片渲染并点两次打开看图`() {
        val loadedUrls = mutableListOf<String>()
        installImageLoader { request ->
            loadedUrls += request.data.toString()
            SuccessResult(solidBitmap(200, 120, AndroidColor.BLUE).asImage(), request)
        }
        val ast = BBCodeParser.parse("[mask][photo=171308]d6/c4/pic.jpg[/photo][/mask]")
        compose.setContent {
            ChogumiTheme {
                Box(Modifier.width(300.dp)) { BBCodeText(ast) }
            }
        }
        compose.waitForIdle()

        assertTrue(loadedUrls.contains("https://lain.bgm.tv/pic/photo/l/d6/c4/pic.jpg"))
        compose.onAllNodes(maskedImageNode).assertCountEquals(1)
        compose.onNode(maskedImageNode).performClick()
        compose.waitForIdle()
        compose.onAllNodes(revealedImageNode).assertCountEquals(1)
        compose.onNode(revealedImageNode).performClick()
        compose.waitForIdle()
        compose.onAllNodes(hasTestTag(ImageViewerPageTag)).assertCountEquals(1)
    }

    @Test
    fun `遮罩里的失败图片在揭开前不泄露失败小条与原链接`() {
        installImageLoader { request ->
            ErrorResult(null, request, IllegalStateException("图床失效"))
        }
        val opened = mutableListOf<String>()
        val handler = object : UriHandler {
            override fun openUri(uri: String) {
                opened += uri
            }
        }
        val ast = BBCodeParser.parse("[mask][img]https://example.invalid/broken.png[/img][/mask]")
        compose.setContent {
            ChogumiTheme {
                CompositionLocalProvider(LocalUriHandler provides handler) {
                    Box(Modifier.width(300.dp)) { BBCodeText(ast) }
                }
            }
        }
        compose.waitForIdle()

        compose.onAllNodesWithText(imageFailedLabel).assertCountEquals(0)
        compose.onAllNodes(maskedImageNode).assertCountEquals(1)

        // 首次点按揭开遮罩后才显示失败小条，不直接跳浏览器
        compose.onNode(maskedImageNode).performClick()
        compose.waitForIdle()
        assertTrue(opened.isEmpty(), "揭开那一下不得打开原图链接")
        compose.onAllNodesWithText(imageFailedLabel).assertCountEquals(1)

        // 揭开后点击失败小条才打开原图链接
        compose.onNodeWithText(imageFailedLabel).performClick()
        compose.waitForIdle()
        assertEquals(listOf("https://example.invalid/broken.png"), opened)
    }

    @Test
    fun `同一遮罩里的文字与图片联动揭示与收起`() {
        installImageLoader { request ->
            SuccessResult(solidBitmap(200, 120, AndroidColor.GREEN).asImage(), request)
        }
        val ast = BBCodeParser.parse("[mask]剧透前文[img]https://example.invalid/a.png[/img]剧透后文[/mask]")
        compose.setContent {
            ChogumiTheme {
                Box(Modifier.width(300.dp)) { BBCodeText(ast) }
            }
        }
        compose.waitForIdle()

        assertTextMasked("剧透前文")
        assertTextMasked("剧透后文")
        compose.onAllNodes(maskedImageNode).assertCountEquals(1)
        compose.onAllNodes(revealedImageNode).assertCountEquals(0)

        // 点遮罩图片：同组前后文与图片一起揭开
        compose.onNode(maskedImageNode).performClick()
        compose.waitForIdle()
        assertTextRevealed("剧透前文")
        assertTextRevealed("剧透后文")
        compose.onAllNodes(maskedImageNode).assertCountEquals(0)
        compose.onAllNodes(revealedImageNode).assertCountEquals(1)

        // 点已揭开的前文：同组文字与图片一起重新遮起
        clickTextMask("剧透前文")
        compose.waitForIdle()
        assertTextMasked("剧透前文")
        assertTextMasked("剧透后文")
        compose.onAllNodes(maskedImageNode).assertCountEquals(1)

        // 点后文：同组文字与图片再次一起揭开
        clickTextMask("剧透后文")
        compose.waitForIdle()
        assertTextRevealed("剧透前文")
        assertTextRevealed("剧透后文")
        compose.onAllNodes(revealedImageNode).assertCountEquals(1)
    }

    @Test
    fun `遮罩套链接图片与链接套遮罩图片都首次揭开_再次打开链接`() {
        installImageLoader { request ->
            SuccessResult(solidBitmap(200, 120, AndroidColor.CYAN).asImage(), request)
        }
        val cases = listOf(
            "[mask][url=https://example.com/a][img]https://example.invalid/a.png[/img][/url][/mask]" to "https://example.com/a",
            "[url=https://example.com/b][mask][img]https://example.invalid/b.png[/img][/mask][/url]" to "https://example.com/b",
        )
        var current by mutableStateOf(cases.first().first)
        val opened = mutableListOf<String>()
        val handler = object : UriHandler {
            override fun openUri(uri: String) {
                opened += uri
            }
        }
        compose.setContent {
            ChogumiTheme {
                CompositionLocalProvider(LocalUriHandler provides handler) {
                    Box(Modifier.width(300.dp)) { BBCodeText(remember(current) { BBCodeParser.parse(current) }) }
                }
            }
        }

        cases.forEach { (source, expectedUrl) ->
            compose.runOnIdle {
                opened.clear()
                current = source
            }
            compose.waitForIdle()

            compose.onAllNodesWithText(expectedUrl, substring = true).assertCountEquals(0)
            compose.onNode(maskedImageNode).performClick()
            compose.waitForIdle()
            assertTrue(opened.isEmpty(), "$source 首次点击只揭开遮罩，不打开链接")
            compose.onAllNodes(hasTestTag(ImageViewerPageTag)).assertCountEquals(0)

            compose.onNode(revealedImageNode).performClick()
            compose.waitForIdle()
            assertEquals(listOf(expectedUrl), opened, "$source 揭开后点击打开链接")
            compose.onAllNodes(hasTestTag(ImageViewerPageTag)).assertCountEquals(0)
        }
    }

    @Test
    fun `同一遮罩里的多张图联动揭开_分属两个遮罩的图各自独立`() {
        installImageLoader { request ->
            SuccessResult(solidBitmap(120, 120, AndroidColor.MAGENTA).asImage(), request)
        }
        var source by mutableStateOf(
            "[mask][img]https://example.invalid/1.png[/img][img]https://example.invalid/2.png[/img][/mask]",
        )
        compose.setContent {
            ChogumiTheme {
                Box(Modifier.width(300.dp)) { BBCodeText(remember(source) { BBCodeParser.parse(source) }) }
            }
        }
        compose.waitForIdle()

        // 同一遮罩的两张图：点第一张，两张一起揭开
        compose.onAllNodes(maskedImageNode).assertCountEquals(2)
        compose.onAllNodes(maskedImageNode)[0].performClick()
        compose.waitForIdle()
        compose.onAllNodes(maskedImageNode).assertCountEquals(0)
        compose.onAllNodes(revealedImageNode).assertCountEquals(2)
        compose.onAllNodes(revealedImageNode)[1].performClick()
        compose.waitForIdle()
        compose.onNodeWithText("2 / 2").assertExists()
        compose.onNodeWithContentDescription(closeLabel).performClick()
        compose.waitForIdle()

        // 分属两个遮罩的两张图：点第一张只揭开第一张，第二张仍被遮住且不进画廊
        compose.runOnIdle {
            source = "[mask][img]https://example.invalid/a.png[/img][/mask][mask][img]https://example.invalid/b.png[/img][/mask]"
        }
        compose.waitForIdle()
        compose.onAllNodes(maskedImageNode).assertCountEquals(2)
        compose.onAllNodes(maskedImageNode)[0].performClick()
        compose.waitForIdle()
        compose.onAllNodes(revealedImageNode).assertCountEquals(1)
        compose.onAllNodes(maskedImageNode).assertCountEquals(1)
        compose.onNode(revealedImageNode).performClick()
        compose.waitForIdle()
        compose.onAllNodes(hasTestTag(ImageViewerPageTag)).assertCountEquals(1)
        compose.onAllNodesWithText("1 / 2").assertCountEquals(0)
    }

    @Test
    fun `外层样式与段落和引用嵌套遮罩图片都能正常渲染并保留样式与对齐`() {
        installImageLoader { request ->
            SuccessResult(solidBitmap(100, 100, AndroidColor.YELLOW).asImage(), request)
        }
        val source = buildString {
            append("[b][mask]加粗前[img]https://example.invalid/1.png[/img]加粗后[/mask][/b]\n")
            append("[mask][quote]引文[img]https://example.invalid/2.png[/img][/quote][/mask]\n")
            append("[mask][mask][img]https://example.invalid/3.png[/img][/mask][/mask]\n")
            append("[center][mask][img=100,100]https://example.invalid/4.png[/img][/mask][/center]")
        }
        compose.setContent {
            ChogumiTheme {
                Box(Modifier.width(300.dp)) { BBCodeText(BBCodeParser.parse(source)) }
            }
        }
        compose.waitForIdle()

        compose.onAllNodes(maskedImageNode).assertCountEquals(4)
        // [b] 样式传进遮罩前后的文字
        for (label in listOf("加粗前", "加粗后")) {
            val text = renderedText(label)
            assertTrue(text.spanStyles.any { it.item.fontWeight == FontWeight.Bold }, "$label 必须保留外层粗体")
        }
        // [center] 内的 100dp 遮罩图片在 300dp 栏里居中（left ≈ 100dp）
        val centeredBounds = compose.onAllNodes(maskedImageNode)[3].getUnclippedBoundsInRoot()
        assertTrue(abs(centeredBounds.left.value - 100f) < 1f, "居中遮罩图应排在中央，实际 left=${centeredBounds.left}")

        // 嵌套 [mask][mask][img] 点一次即揭开
        compose.onAllNodes(maskedImageNode)[2].performClick()
        compose.waitForIdle()
        compose.onAllNodes(revealedImageNode).assertCountEquals(1)
        compose.onAllNodes(maskedImageNode).assertCountEquals(3)
    }

    @Test
    fun `全屏看图画廊在遮罩未揭开时排除剧透图片_揭开后并入画廊`() {
        installImageLoader { request ->
            SuccessResult(solidBitmap(120, 120, AndroidColor.BLUE).asImage(), request)
        }
        val ast = BBCodeParser.parse(
            "[img]https://example.invalid/n1.png[/img]\n" +
                "[mask][img]https://example.invalid/spoiler.png[/img][/mask]\n" +
                "[img]https://example.invalid/n2.png[/img]",
        )
        compose.setContent {
            ChogumiTheme {
                Box(Modifier.width(300.dp)) { BBCodeText(ast) }
            }
        }
        compose.waitForIdle()

        // 未揭开时：只有 2 张普通图可打开，点第一张显示 1 / 2，点第二张显示 2 / 2（不会错位或露出剧透图）
        compose.onAllNodes(revealedImageNode).assertCountEquals(2)
        compose.onAllNodes(maskedImageNode).assertCountEquals(1)

        compose.onAllNodes(revealedImageNode)[0].performClick()
        compose.waitForIdle()
        compose.onNodeWithText("1 / 2").assertExists()
        compose.onNodeWithContentDescription(closeLabel).performClick()
        compose.waitForIdle()

        compose.onAllNodes(revealedImageNode)[1].performClick()
        compose.waitForIdle()
        compose.onNodeWithText("2 / 2").assertExists()
        compose.onNodeWithContentDescription(closeLabel).performClick()
        compose.waitForIdle()

        // 揭开剧透图后：3 张都在画廊里，点原剧透图落在 2 / 3
        compose.onNode(maskedImageNode).performClick()
        compose.waitForIdle()
        compose.onAllNodes(revealedImageNode).assertCountEquals(3)
        compose.onAllNodes(revealedImageNode)[1].performClick()
        compose.waitForIdle()
        compose.onNodeWithText("2 / 3").assertExists()
    }

    @Test
    fun `revealSpoilers 为 true 时正文与引用里的遮罩图片默认揭开`() {
        installImageLoader { request ->
            SuccessResult(solidBitmap(160, 100, AndroidColor.GREEN).asImage(), request)
        }
        val ast = BBCodeParser.parse(
            "[mask]文字[img]https://example.invalid/a.png[/img][/mask]\n" +
                "[quote][mask][img]https://example.invalid/b.png[/img][/mask][/quote]",
        )
        compose.setContent {
            ChogumiTheme {
                Box(Modifier.width(300.dp)) { BBCodeText(ast, revealSpoilers = true) }
            }
        }
        compose.waitForIdle()

        compose.onAllNodes(maskedImageNode).assertCountEquals(0)
        compose.onAllNodes(revealedImageNode).assertCountEquals(2)
        assertTextRevealed("文字")
        compose.onAllNodes(revealedImageNode)[0].performClick()
        compose.waitForIdle()
        compose.onAllNodes(hasTestTag(ImageViewerPageTag)).assertCountEquals(1)
    }

    @Test
    fun `遮罩图片的揭示态按内容摘要存档恢复_换文后不沿用旧揭示_回调变化不丢失`() {
        installImageLoader { request ->
            SuccessResult(solidBitmap(180, 120, AndroidColor.BLUE).asImage(), request)
        }
        var source by mutableStateOf("[mask]原稿[img]https://example.invalid/old.png[/img][/mask]")
        var shown by mutableStateOf(true)
        var onUserClick by mutableStateOf<((String) -> Unit)?>(null)
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            ChogumiTheme {
                val holder = rememberSaveableStateHolder()
                Box(Modifier.width(300.dp)) {
                    if (shown) {
                        holder.SaveableStateProvider("masked-image-body") {
                            BBCodeText(remember(source) { BBCodeParser.parse(source) }, onUserClick = onUserClick)
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        compose.onNode(maskedImageNode).performClick()
        compose.waitForIdle()
        compose.onAllNodes(revealedImageNode).assertCountEquals(1)

        // 同正文回调变化与存档恢复保留已揭示
        compose.runOnIdle { onUserClick = {} }
        compose.waitForIdle()
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        compose.onAllNodes(revealedImageNode).assertCountEquals(1)
        assertTextRevealed("原稿")

        // 离屏期间换文再恢复，新遮罩图片保持未揭示
        compose.runOnIdle { shown = false }
        compose.runOnIdle { source = "[mask]新稿[img]https://example.invalid/new.png[/img][/mask]" }
        restoration.emulateSavedInstanceStateRestore()
        compose.runOnIdle { shown = true }
        compose.waitForIdle()
        compose.onAllNodes(maskedImageNode).assertCountEquals(1)
        compose.onAllNodes(revealedImageNode).assertCountEquals(0)
        assertTextMasked("新稿")
    }

    @Test
    fun `懒列表里遮罩图片滑出再滑回保留已揭示状态与真实高度`() {
        installImageLoader { request ->
            SuccessResult(solidBitmap(120, 60, AndroidColor.RED).asImage(), request)
        }
        val ast = BBCodeParser.parse("开头一行\n[mask][img]https://example.invalid/reentry.png[/img][/mask]")
        val list = LazyListState()
        val heights = mutableListOf<Int>()
        compose.setContent {
            ChogumiTheme {
                LazyColumn(state = list, modifier = Modifier.fillMaxSize()) {
                    item(key = "masked-image-floor") {
                        var expanded by rememberSaveable { mutableStateOf(false) }
                        FoldableText(
                            ast = ast,
                            expanded = expanded,
                            onToggle = { expanded = !expanded },
                            collapsedLines = 6,
                            expandLabel = R.string.comment_expand_full,
                            collapseLabel = R.string.comment_collapse,
                            modifier = Modifier.onSizeChanged { heights += it.height },
                        )
                    }
                    items(20, key = { it }) { Spacer(Modifier.fillMaxWidth().height(200.dp)) }
                }
            }
        }
        compose.waitForIdle()
        compose.onNode(maskedImageNode).performClick()
        compose.waitForIdle()
        val settled = heights.last()

        compose.runOnIdle {
            list.requestScrollToItem(5)
            heights.clear()
        }
        compose.waitForIdle()

        var steps = 0
        while (steps < 200 && (list.firstVisibleItemIndex != 0 || list.firstVisibleItemScrollOffset != 0)) {
            compose.runOnIdle { list.dispatchRawDelta(-24f) }
            compose.waitForIdle()
            steps++
        }
        compose.onAllNodes(revealedImageNode).assertCountEquals(1)
        assertEquals(listOf(settled), heights.distinct(), "重新进入的遮罩图片楼层首帧即保持最终高度")
    }

    @Test
    fun `小图与窄格在一倍一字号下自动退档为紧凑或纯图标_提示文字不越界截断`() {
        installImageLoader { request ->
            val url = request.data.toString()
            val (w, h) = if (url.endsWith("tiny.png")) 56 to 56 else 1080 to 2340
            SuccessResult(solidBitmap(w, h, AndroidColor.RED).asImage(), request)
        }
        val ast = BBCodeParser.parse(
            "[mask][img]https://example.invalid/tiny.png[/img][/mask]\n" +
                "[mask][img]https://example.invalid/p1.png[/img][img]https://example.invalid/p2.png[/img][img]https://example.invalid/p3.png[/img][/mask]",
        )
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 1.1f)) {
                ChogumiTheme {
                    // 380dp 屏宽扣掉正文左右边距后的典型栏宽
                    Box(Modifier.width(348.dp)) { BBCodeText(ast) }
                }
            }
        }
        compose.waitForIdle()

        val cells = compose.onAllNodes(maskedImageNode).fetchSemanticsNodes()
        assertEquals(4, cells.size)
        // 56×56 小图退为纯图标：不画两行提示文字，保留图标无障碍说明且可点揭开
        val tinyCell = cells.first()
        assertTrue(tinyCell.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty(), "56dp 小图应退档为纯图标，不强塞文字")
        assertEquals(listOf(spoilerImageTitle), tinyCell.config.getOrNull(SemanticsProperties.ContentDescription))

        // 三张并排竖图格：若画出提示文字，每行文字必须完整落在各自格子之内
        val portraitCells = cells.drop(1)
        compose.onAllNodesWithText(spoilerImageTitle, useUnmergedTree = true).fetchSemanticsNodes().forEach { textNode ->
            val owner = portraitCells.firstOrNull { cell ->
                textNode.boundsInRoot.left >= cell.boundsInRoot.left - 0.5f &&
                    textNode.boundsInRoot.right <= cell.boundsInRoot.right + 0.5f &&
                    textNode.boundsInRoot.top >= cell.boundsInRoot.top - 0.5f &&
                    textNode.boundsInRoot.bottom <= cell.boundsInRoot.bottom + 0.5f
            }
            assertTrue(owner != null, "遮罩提示文字 ${textNode.boundsInRoot} 不得超出所属图片格")
        }
    }

    @Test
    fun `列表内外各自独立的含图遮罩分属不同组号_点击互不影响`() {
        installImageLoader { request ->
            SuccessResult(solidBitmap(120, 120, AndroidColor.BLUE).asImage(), request)
        }
        val ast = BBCodeParser.parse(
            "[mask][img]https://example.invalid/out.png[/img][/mask]\n" +
                "[list][*][mask][img]https://example.invalid/item1.png[/img][/mask]" +
                "[*][mask][img]https://example.invalid/item2.png[/img][/mask][/list]",
        )
        compose.setContent {
            ChogumiTheme {
                Box(Modifier.width(300.dp)) { BBCodeText(ast) }
            }
        }
        compose.waitForIdle()

        compose.onAllNodes(maskedImageNode).assertCountEquals(3)
        compose.onAllNodes(revealedImageNode).assertCountEquals(0)

        // 点第一张只揭开第一张，列表内两张仍被遮住
        compose.onAllNodes(maskedImageNode)[0].performClick()
        compose.waitForIdle()
        compose.onAllNodes(revealedImageNode).assertCountEquals(1)
        compose.onAllNodes(maskedImageNode).assertCountEquals(2)

        // 点第二张只揭开第二张，第三张仍被遮住
        compose.onAllNodes(maskedImageNode)[0].performClick()
        compose.waitForIdle()
        compose.onAllNodes(revealedImageNode).assertCountEquals(2)
        compose.onAllNodes(maskedImageNode).assertCountEquals(1)
    }

    @Test
    fun `同行里的纯文字遮罩与含图遮罩互不影响`() {
        installImageLoader { request ->
            SuccessResult(solidBitmap(120, 80, AndroidColor.BLUE).asImage(), request)
        }
        val ast = BBCodeParser.parse("[mask]纯文遮罩[/mask] [mask]图文遮罩[img]https://example.invalid/x.png[/img][/mask]")
        compose.setContent {
            ChogumiTheme {
                Box(Modifier.width(300.dp)) { BBCodeText(ast) }
            }
        }
        compose.waitForIdle()

        // 点遮罩图片只揭开「图文遮罩」，「纯文遮罩」仍隐藏
        compose.onNode(maskedImageNode).performClick()
        compose.waitForIdle()
        assertTextMasked("纯文遮罩")
        assertTextRevealed("图文遮罩")
        compose.onAllNodes(revealedImageNode).assertCountEquals(1)
    }

    private fun installImageLoader(result: (ImageRequest) -> ImageResult) {
        SingletonImageLoader.setUnsafe { context ->
            ImageLoader.Builder(context)
                .components { add(Interceptor { chain -> result(chain.request) }) }
                .build()
        }
    }

    private fun solidBitmap(width: Int, height: Int, color: Int): Bitmap =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { Canvas(it).drawColor(color) }

    private fun countRedPixels(width: Int, height: Int, argbAt: (Int, Int) -> Int): Int {
        var count = 0
        for (y in 0 until height step 4) {
            for (x in 0 until width step 4) {
                val pixel = argbAt(x, y)
                if (AndroidColor.red(pixel) > 200 && AndroidColor.green(pixel) < 50 && AndroidColor.blue(pixel) < 50) {
                    count++
                }
            }
        }
        return count
    }

    private fun renderedText(substring: String): AnnotatedString =
        compose.onNodeWithText(substring, substring = true, useUnmergedTree = true)
            .fetchSemanticsNode().config[SemanticsProperties.Text].single()

    private fun spanFor(substring: String) =
        renderedText(substring).let { annotated ->
            val start = annotated.text.indexOf(substring)
            assertTrue(start >= 0, "未找到文本 $substring，实际为 ${annotated.text}")
            annotated.spanStyles.last { it.start <= start && it.end >= start + substring.length && it.item.background == Color(0xFF555555) }.item
        }

    private fun assertTextMasked(substring: String) {
        val style = spanFor(substring)
        assertEquals(style.background, style.color, "$substring 必须处于遮罩隐藏态")
    }

    private fun assertTextRevealed(substring: String) {
        val style = spanFor(substring)
        assertNotEquals(style.background, style.color, "$substring 必须处于遮罩揭示态")
    }

    private fun clickTextMask(substring: String) {
        val annotated = renderedText(substring)
        val start = annotated.text.indexOf(substring)
        val link = annotated.getLinkAnnotations(start, start + substring.length)
            .map { it.item }
            .filterIsInstance<LinkAnnotation.Clickable>()
            .single { it.tag.startsWith("mask-") }
        compose.runOnIdle { requireNotNull(link.linkInteractionListener).onClick(link) }
    }
}
