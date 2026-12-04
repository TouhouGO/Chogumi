package io.github.touhougo.chogumi.core.common.bbcode

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 用户写的正文是不可信输入：成千上万层未闭合的标签不能撑爆栈，也不能花掉可感知的时间。 */
class BBCodeDepthLimitTest {

    @Test
    fun `一万层未闭合的粗体不抛异常且很快返回`() {
        val source = "[b]".repeat(10_000) + "尾"
        val (ast, millis) = timedParse(source)
        assertTrue(ast.plainText.endsWith("尾"), "正文不丢")
        assertTrue(millis < 200, "解析耗时 ${millis}ms")
    }

    @Test
    fun `五万个没闭合的方括号文字不逐个往后扫正文`() {
        val source = "[动画]".repeat(50_000) + "[b]尾[/B]"
        val (ast, millis) = timedParse(source)
        assertEquals("[动画]".repeat(50_000) + "尾", ast.plainText, "方括号文字按字面留下，后面的粗体照常闭合")
        assertTrue(millis < 1_000, "解析耗时 ${millis}ms")
    }

    @Test
    fun `一万层嵌套的引用同样返回`() {
        val source = "[quote]".repeat(10_000) + "尾" + "[/quote]".repeat(10_000)
        assertTrue(BBCodeParser.parse(source).nodes.first() is BBCodeNode.Quote, "最外层仍是引用块")
    }

    @Test
    fun `两万个未闭合 img 后跟合法图片不退化成平方级且尾图正常成图`() {
        val count = 20_000
        val source = "[img]".repeat(count) + "https://example.invalid/a.png[/img]"
        val (ast, millis) = timedParse(source)
        val images = ast.nodes.filterIsInstance<BBCodeNode.Image>()
        assertEquals(listOf("https://example.invalid/a.png"), images.map { it.url }, "末尾配对的图片必须正常成图")
        assertEquals("[img]".repeat(count - 1), ast.nodes.filterIsInstance<BBCodeNode.Text>().joinToString("") { it.value })
        assertTrue(millis < 500, "重复未闭合 img 解析耗时 ${millis}ms，不得退化成平方级拷贝或扫描")
    }

    @Test
    fun `两万个未闭合 photo 后跟合法图片不退化成平方级且尾图正常成图`() {
        val count = 20_000
        val source = "[photo]".repeat(count) + "d6/c4/xxx.jpg[/photo]"
        val (ast, millis) = timedParse(source)
        val images = ast.nodes.filterIsInstance<BBCodeNode.Image>()
        assertEquals(listOf("https://lain.bgm.tv/pic/photo/l/d6/c4/xxx.jpg"), images.map { it.url })
        assertEquals("[photo]".repeat(count - 1), ast.nodes.filterIsInstance<BBCodeNode.Text>().joinToString("") { it.value })
        assertTrue(millis < 500, "重复未闭合 photo 解析耗时 ${millis}ms，不得退化成平方级拷贝或扫描")
    }

    @Test
    fun `未闭合 img 夹杂大量其他闭合标签时保持线性时间`() {
        val source = ("[img]x[b]y[/b]").repeat(10_000) + "[img]https://example.invalid/tail.png[/img]"
        val (ast, millis) = timedParse(source)
        assertEquals(
            listOf("https://example.invalid/tail.png"),
            ast.nodes.filterIsInstance<BBCodeNode.Image>().map { it.url },
        )
        assertTrue(millis < 500, "夹杂其他闭合标签的未闭合 img 解析耗时 ${millis}ms")
    }

    /**
     * 解析 [source] 的耗时（毫秒）：先不计时解析一遍，量的是第二遍。第一遍里有类加载与 JIT 预热，
     * 在共享的 CI 机器上能占掉几百毫秒，那是 JVM 的冷启动，不是解析器的复杂度。
     */
    private fun timedParse(source: String): Pair<BBCodeAst, Long> {
        BBCodeParser.parse(source)
        val started = System.nanoTime()
        val ast = BBCodeParser.parse(source)
        return ast to (System.nanoTime() - started) / 1_000_000
    }
}
