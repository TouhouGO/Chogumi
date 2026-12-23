package io.github.touhougo.chogumi.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DollarsMessageTest {
    @Test
    fun 组件回填不能改变原站身份且同号的两句都保留() {
        val a = DollarsMessage("site", 7, "用户", null, 123, "早", false)
        val b = a.copy(body = "晚")
        val mapped = a.copy(roomId = 42)
        val room = DollarsHistory().merge(listOf(a, b)).merge(listOf(mapped, mapped))
        assertEquals(listOf(mapped, b), room.messages)
        assertEquals("@小野 你好", b.copy(body = "[user=42]小野[/user] 你好").preview)
        assertEquals("听听", b.copy(body = "听听\n[audio]https://up.ry.mk/test.m4a[/audio]").displayBody)
        assertNull(b.copy(body = "[mask][audio]https://up.ry.mk/test.m4a[/audio][/mask]").audioUrl)
        assertEquals(mapped, room.resolve(42))
        assertNull(room.resolve(123))
        assertEquals("[剧透内容已隐藏]", b.copy(body = "[mask]秘密[/mask]").preview)
    }

    @Test
    fun 零号消息没有用户入口但正常去重和推进游标() {
        val author = DollarsMessage("a", 42, "小野", null, 100, "前", false)
        val bot = DollarsMessage("bot_1", 0, "Bangumi娘", null, 101, "通知", false)
        val previous = DollarsHistory().merge(listOf(author))
        val next = previous.merge(listOf(bot, bot))
        assertEquals("42", author.userKey)
        assertNull(bot.userKey)
        assertEquals("Bangumi娘", bot.name)
        assertEquals(listOf(author, bot), next.messages)
        assertEquals(100L, next.since)
        assertFalse(next.confirms(previous, "通知"))
    }

    @Test
    fun 存档键长度固定且能区分同秒复用编号的长消息() {
        val message = DollarsMessage("reuse", 42, "小野", null, 100L, "正文".repeat(10_000), false)
        val next = message.copy(body = message.body + "。")
        assertEquals(64, message.key.length)
        assertEquals(message.key.length, message.copy(id = "1", body = "短").key.length)
        assertNotEquals(message.key, next.key)
        assertNotEquals(message.key, message.copy(uid = 43).key)
        assertNotEquals(message.key, message.copy(timestamp = 101L).key)
        assertNotEquals(message.key, message.copy(id = "other").key)
        assertEquals(message.key, message.copy(nickname = "新昵称", avatar = "new", mine = true).key)
        assertEquals(listOf(message, next), DollarsHistory().merge(listOf(message, next, message)).messages)
    }
}
