package io.github.touhougo.chogumi.core.reader

import androidx.compose.ui.graphics.Color
import io.github.touhougo.chogumi.core.common.bbcode.BBCodeParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class BBCodeQuoteTest {
    private fun blocks(body: String) =
        BBCodeParser.parse(body).nodes.toBlocks(Color.Blue, darkTheme = false, onInAppLink = {}, onUserClick = null)

    @Test
    fun 空引用不画灰框也不分割正文与表情() {
        assertEquals(blocks("前文后文(musume_08)"), blocks("前文[quote=12614901][/quote]后文(musume_08)"))
        assertEquals(blocks("正文(musume_22)"), blocks("[quote=12613668][/quote]正文(musume_22)"))
        assertIs<Block.QuoteBlock>(blocks("[quote=123]原话[/quote]正文").first())
    }
}
