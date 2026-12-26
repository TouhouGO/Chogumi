package io.github.touhougo.chogumi.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DollarsMessageTest {
    @Test
    fun 改回原文后再撤回也保留同秒同号的另一条原站消息() {
        val site = DollarsMessage("reuse", 42, "小野", null, 100, "原文", true)
        val other = site.copy(body = "同秒另一条")
        val original = site.copy(roomId = 7)
        val edited = original.copy(body = "修改", edited = true)
        val restored = original.copy(edited = true)
        val history = DollarsHistory().merge(listOf(original, other)).merge(listOf(edited))
        val next = history.merge(listOf(restored)).merge(listOf(site, other))
        assertEquals(listOf(restored, other), next.messages)
        val gone = original.copy(body = "", removed = true)
        assertEquals(listOf(gone, other), next.merge(listOf(gone)).merge(listOf(site, other)).messages)
    }

    @Test
    fun 两次轮询之间改回原文只收到编辑标记也保留同秒其他消息() {
        val original = DollarsMessage("reuse", 42, "小野", null, 100, "原文", true, roomId = 7)
        val other = original.copy(roomId = null, body = "同秒另一条")
        val restored = original.copy(edited = true)
        val next = DollarsHistory().merge(listOf(original)).merge(listOf(restored)).merge(listOf(other))
        assertEquals(listOf(restored, other), next.messages)
    }

    @Test
    fun 首次读到已编辑消息再编辑后原站回读不显示原文() {
        val site = DollarsMessage("reuse", 42, "小野", null, 100, "原文", true)
        val edited = site.copy(roomId = 7, body = "第一次修改", edited = true)
        val other = site.copy(roomId = 8, body = "同秒另一条")
        val history = DollarsHistory().merge(listOf(edited, other))
        val revised = edited.copy(body = "第二次修改")
        val next = history.merge(listOf(revised)).merge(listOf(site))
        assertEquals(listOf(revised, other), next.messages)
    }

    @Test
    fun 首次读到已编辑消息再撤回后原站回读不恢复消息() {
        val site = DollarsMessage("reuse", 42, "小野", null, 100, "原文", true)
        val edited = site.copy(roomId = 7, body = "修改", edited = true)
        val history = DollarsHistory().merge(listOf(edited)).merge(listOf(site))
        val gone = edited.copy(body = "", removed = true, edited = false)
        val next = history.merge(listOf(gone)).merge(listOf(site))
        assertEquals(listOf(gone), next.messages)
        assertNull(next.resolve(7))
    }

    @Test
    fun 已到最早一条的历史被新消息挤出后能再次向前加载() {
        fun row(id: Long) = DollarsMessage("$id", 42, "小野", null, id, "消息$id", false, roomId = id)
        val all = DollarsHistory((1L..500L).map(::row), connected = true, oldestReached = true)
        assertEquals(all, all.merge(listOf(row(500))))
        val trimmed = all.merge(listOf(row(501)))
        assertEquals(2L, trimmed.messages.first().roomId)
        assertFalse(trimmed.oldestReached)
        val restored = trimmed.merge(listOf(row(1)), older = true)
        assertEquals(1L, restored.messages.first().roomId)
        assertEquals(501L, restored.cursor)
    }

    @Test
    fun 删除通知能遮住原站副本并挡住重叠回读() {
        val site = DollarsMessage("reuse", 42, "小野", null, 100, "已删除", true)
        val other = site.copy(uid = 43)
        val gone = site.copy(body = "", roomId = 7, removed = true)
        val next = DollarsHistory().merge(listOf(site, other)).merge(listOf(gone))
        assertEquals(listOf(other), next.messages.filterNot { it.removed })
        assertEquals(next, next.merge(listOf(site, other)))
        assertNull(next.resolve(7))
        assertEquals(7L, next.cursor)
    }

    @Test
    fun 已有组件编号时只遮住删除的那一句() {
        val site = DollarsMessage("reuse", 42, "小野", null, 100, "甲", true)
        val second = site.copy(body = "乙")
        val mapped = site.copy(roomId = 7)
        val gone = mapped.copy(body = "", removed = true)
        val first = DollarsHistory().merge(listOf(mapped, second)).merge(listOf(gone, gone))
        val replayed = first.merge(listOf(site, second))
        assertEquals(listOf(second), replayed.messages.filterNot { it.removed })
        assertEquals(first, replayed)
        val both = replayed.merge(listOf(second.copy(roomId = 8), gone.copy(roomId = 8)))
        assertEquals(emptyList<DollarsMessage>(), both.merge(listOf(site, second)).messages.filterNot { it.removed })
        assertEquals(8L, both.cursor)
    }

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
        assertFalse(next.confirmation(previous.seenPosts("通知"), "通知") != null)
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
