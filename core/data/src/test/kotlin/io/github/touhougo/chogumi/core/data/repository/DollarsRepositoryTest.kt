package io.github.touhougo.chogumi.core.data.repository

import io.github.touhougo.chogumi.core.model.DollarsHistory
import io.github.touhougo.chogumi.core.network.model.web.DollarsReactionRow
import io.github.touhougo.chogumi.core.network.model.web.DollarsRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DollarsRepositoryTest {
    private val site = DollarsRow("post_00123", 42, "小野", "", 100, "[quote=8][/quote]好", false)
    private val component = site.copy(id = "00123", roomId = 9, replyTo = 8, reactions = mapOf(5 to DollarsReactionRow("(bgm67)", "青柠", "00/5.jpg")))

    @Test
    fun 原站回读和组件轮询只显示一次回复且保留回应与阅读键() {
        val reply = site.toRoomMessage(42)
        val enriched = component.toRoomMessage(42)
        val local = DollarsHistory().merge(listOf(reply))
        val both = local.merge(listOf(enriched))
        assertEquals(1, both.messages.size)
        val reaction = requireNotNull(both.messages.single().reactions[5])
        assertEquals("青柠", reaction.nickname)
        assertTrue(reaction.avatar.orEmpty().endsWith("/pic/user/m/00/5.jpg"))
        assertEquals(enriched, both.resolve(9))
        assertEquals(reply.key, both.messages.single().key)
        assertEquals(both, both.merge(listOf(reply, enriched)))
        assertEquals(both, DollarsHistory().merge(listOf(enriched)).merge(listOf(reply)))
        val another = site.copy(message = "[quote=7][/quote]好").toRoomMessage(42)
        assertEquals(listOf(enriched, another), both.merge(listOf(another)).messages)
        val removed = component.copy(removed = true, message = "").toRoomMessage(42)
        assertTrue(both.merge(listOf(removed)).merge(listOf(reply)).messages.all { it.removed })
    }

    @Test
    fun 只解一层原站实体且同一正文可核对回执() {
        val wire = "[quote=8][/quote]A & B &amp; <好> 一\u00a0二"
        val reply = site.copy(id = "00123", message = "[quote=8][/quote]A &amp; B &amp;amp; &lt;好&gt;&nbsp;一&#160;二").toRoomMessage(42)
        val enriched = component.copy(message = wire).toRoomMessage(42)
        val empty = DollarsHistory()
        val first = empty.merge(listOf(reply))
        assertTrue(first.confirmation(empty.seenPosts(wire), wire) != null)
        val next = first.merge(listOf(enriched))
        assertEquals(listOf(enriched), next.messages)
        assertTrue(next.confirmation(first.seenPosts(wire), wire) == null)
    }
}
