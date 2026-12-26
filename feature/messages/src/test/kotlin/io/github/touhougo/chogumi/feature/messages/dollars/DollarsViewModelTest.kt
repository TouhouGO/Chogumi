package io.github.touhougo.chogumi.feature.messages.dollars

import androidx.lifecycle.viewModelScope
import io.github.touhougo.chogumi.core.data.repository.DollarsRoom
import io.github.touhougo.chogumi.core.data.repository.RoomNotes
import io.github.touhougo.chogumi.core.data.repository.RoomPost
import io.github.touhougo.chogumi.core.data.repository.TestMain
import io.github.touhougo.chogumi.core.foundation.Failure
import io.github.touhougo.chogumi.core.foundation.Load
import io.github.touhougo.chogumi.core.foundation.Outcome
import io.github.touhougo.chogumi.core.foundation.valueOrNull
import io.github.touhougo.chogumi.core.model.DollarsHistory
import io.github.touhougo.chogumi.core.model.DollarsMessage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

internal interface TestDollarsRoom : DollarsRoom {
    override fun presence(share: Boolean, users: kotlinx.coroutines.flow.Flow<Set<Int>>) =
        kotlinx.coroutines.flow.emptyFlow<Set<Int>?>()
    override suspend fun revise(message: DollarsMessage, replacement: String?): Outcome<Unit> = error("未请求修改")
}

class DollarsViewModelTest {
    @Test
    fun 仅前台分享_关闭时先断开旧连接_编辑失败保留输入并能重试和撤回() = runBlocking {
        val main = TestMain()
        main.install()
        val own = message("原文", 1).copy(roomId = 101)
        val other = message("别人的消息", 2, mine = false).copy(roomId = 102)
        val modes = mutableListOf<Boolean>()
        // 重连前后在线名单相同，StateFlow 可能合并中间的 null。单独等待每条连接发出首帧。
        val snapshots = Channel<Boolean>(Channel.BUFFERED)
        var closed = 0
        var writes = 0
        val room = object : TestDollarsRoom {
            override val viewer = 42
            override suspend fun notes() = Outcome.Success(RoomNotes(enhanced = true, draft = "聊天草稿"))
            override suspend fun collection(subjectId: Int) = Outcome.Success(null)
            override suspend fun save(notes: RoomNotes) = Outcome.Success(Unit)
            override suspend fun sync(history: DollarsHistory, older: Boolean, refresh: Boolean) =
                Outcome.Success(DollarsHistory(listOf(own, other), connected = true))
            override suspend fun authorize(token: String, oauth: Boolean): Outcome<Unit> {
                assertTrue(oauth)
                return Outcome.Success(Unit)
            }
            override fun disconnect() = Unit
            override suspend fun react(id: Long, emoji: String) = error("未发送回应")
            override suspend fun voice(address: String) = error("未请求语音")
            override suspend fun upload(bytes: ByteArray, audio: Boolean) = error("未上传")
            override suspend fun read(previous: DollarsHistory) = error("无需原站回读")
            override suspend fun post(message: String) = error("不可发新消息")
            override suspend fun revise(message: DollarsMessage, replacement: String?): Outcome<Unit> {
                assertEquals(101L, message.roomId)
                return if (++writes == 1) Outcome.Failed(Failure.Offline) else Outcome.Success(Unit)
            }
            override fun presence(share: Boolean, users: kotlinx.coroutines.flow.Flow<Set<Int>>) =
                kotlinx.coroutines.flow.flow<Set<Int>?> {
                    assertEquals(modes.size, closed)
                    modes.add(share)
                    try {
                        emit(users.first())
                        snapshots.send(share)
                        kotlinx.coroutines.awaitCancellation()
                    } finally { closed++ }
                }
        }
        val model = DollarsViewModel(room)
        try {
            withTimeout(8_000) {
                val watcher = launch(main.dispatcher) { model.watch() }
                model.uiState.first { it.connected }
                watcher.cancelAndJoin()
                val socket = launch(main.dispatcher) { model.observePresence() }
                assertFalse(snapshots.receive())
                assertEquals(setOf(7), model.uiState.value.online)
                suspend fun submit(event: ChatEvent) {
                    withContext(main.dispatcher) { model.handle(event) }
                    model.uiState.first { !it.working }
                }
                for (enabled in listOf(true, false)) {
                    submit(ChatEvent.Edit { it.copy(sharePresence = enabled) })
                    assertEquals(enabled, snapshots.receive())
                    assertEquals(setOf(7), model.uiState.value.online)
                }
                socket.cancelAndJoin()
                assertEquals(listOf(false, true, false), modes)
                assertEquals(3, closed)
                assertEquals(null, model.uiState.value.online)
                submit(ChatEvent.Login("fixture", oauth = true))
                submit(ChatEvent.BeginEdit(own))
                submit(ChatEvent.Revise(own, "新正文"))
                assertEquals(own, model.uiState.value.editing)
                submit(ChatEvent.Revise(own, "新正文"))
                val edited = requireNotNull(model.uiState.value.history.valueOrNull()?.resolve(101))
                assertEquals("新正文", edited.body)
                submit(ChatEvent.Revise(edited, null))
                assertEquals(null, model.uiState.value.history.valueOrNull()?.resolve(101))
                assertEquals("聊天草稿", model.uiState.value.notes.draft)
                assertEquals(3, writes)
            }
        } finally {
            main.uninstall(listOf(model.viewModelScope))
        }
    }

    @Test
    fun 在线共享只在明确开启后保存_断开组件后不恢复() {
        assertFalse(RoomNotes.decode("{}").sharePresence)
        val shared = RoomNotes(enhanced = true, sharePresence = true)
        assertTrue(RoomNotes.decode(shared.encode()).sharePresence)
        assertFalse(RoomNotes.decode(shared.copy(enhanced = false).encode()).sharePresence)
    }

    @Test
    fun 编辑和撤回仅限当前账号的有效组件消息_原站回读不恢复旧正文() {
        val site = message("原文", 1)
        val old = site.copy(roomId = 11)
        val history = DollarsHistory(connected = true).merge(listOf(old))
        val state = DollarsState(Load.Ready(history), viewer = 42, notes = RoomNotes(enhanced = true))
        assertTrue(state.canManage(old))
        assertFalse(state.canManage(site))
        assertFalse(state.canManage(old.copy(uid = 7)))
        assertFalse(state.canManage(old.copy(removed = true)))
        val edited = old.copy(body = "修改", edited = true)
        val next = history.merge(listOf(edited)).merge(listOf(site))
        assertEquals(listOf(edited), next.messages)
        val notes = RoomNotes(saved = setOf(old.key), anchor = old.key, reply = 11).afterRevision(old, edited)
        assertEquals(setOf(edited.key), notes.saved)
        assertEquals(edited.key, notes.anchor)
        val removed = edited.copy(body = "", removed = true)
        val after = notes.afterRevision(edited, removed)
        assertTrue(after.saved.isEmpty())
        assertEquals(null, after.reply)
        assertTrue(next.merge(listOf(removed)).merge(listOf(site)).messages.all { it.removed })
    }

    @Test
    fun 授权页面只放行指定的安全来源() {
        assertTrue(roomAuthDestination(roomAuthStart("test")))
        assertTrue(roomAuthDestination("https://bgm.tv/oauth/authorize"))
        assertFalse(roomAuthDestination("https://bgm.tv.example.org/"))
        assertFalse(roomAuthDestination("https://bgm.tv@other.example/"))
        assertFalse(roomAuthDestination("http://auth.ry.mk/"))
    }

    @Test
    fun 恢复翻阅位置不影响未读且草稿保留提及对象() {
        val rows = listOf(message("前", 1), message("后", 2), message("新", 3))
        val notes = RoomNotes(read = rows[1].key, anchor = rows[0].key, draft = "@用户 ", mentions = mapOf("用户" to 42))
        val restored = RoomNotes.decode(notes.encode())
        assertEquals(notes, restored)
        assertEquals(0, restored.resumeIndex(rows))
        assertEquals(2, restored.copy(anchor = "expired").resumeIndex(rows))
        assertEquals(1, restored.copy(anchor = null, read = rows[0].key).resumeIndex(rows))
    }

    private fun message(text: String, stamp: Long, mine: Boolean = true) =
        DollarsMessage("reused", if (mine) 42 else 7, "昵称", null, stamp, text, mine)

    @Test
    fun overlapPreservesDistinctSameSecondMessagesAndBoundedHistory() {
        val old = message("旧", 100)
        val previous = DollarsHistory().merge(listOf(old))
        val next = previous.merge(listOf(old, message("新", 100), message("旧", 100, false)))
        assertEquals(99L, next.since)
        assertEquals(listOf("旧", "新", "旧"), next.messages.map { it.body })
        assertTrue(next.confirmation(previous.seenPosts("新"), "新") != null)
        assertFalse(next.confirmation(previous.seenPosts("旧"), "旧") != null)
        val many = next.merge((101L..601).reversed().map { message("同文", it) })
        assertEquals(500, many.messages.size)
        assertEquals(102L, many.messages.first().timestamp)
        assertEquals(600L, many.since)
    }

    @Test
    fun 同文的两条回执不能重复使用_未提交的发言不会被误认() {
        val first = RoomPost("好", seen = emptySet())
        val second = RoomPost("好", seen = emptySet())
        val waiting = RoomPost("好")
        val notes = RoomNotes(outbox = listOf(first, second, waiting))
        val one = DollarsHistory().merge(listOf(message("好", 10)))
        val next = notes.reconciled(one)
        assertEquals(listOf(second.id, waiting.id), next.outbox.map { it.id })
        val restored = RoomNotes.decode(next.encode())
        assertEquals(next, restored.reconciled(one))
        val two = one.merge(listOf(message("好", 11)))
        assertEquals(listOf(waiting), restored.reconciled(two).outbox)
    }

    @Test
    fun 旧版未确认和明确拒绝分别恢复_不能自动重发或误认旧消息() {
        val old = message("你好", 5)
        val unknown = RoomNotes.decode("""{"pending":"你好","seen":["${old.key}"],"rejected":false}""")
        val rejected = RoomNotes.decode("""{"pending":"你好","rejected":true}""")
        val history = DollarsHistory().merge(listOf(old))
        assertEquals(setOf(old.key), unknown.reconciled(history).outbox.single().seen)
        val fresh = history.merge(listOf(message("你好", 7)))
        assertTrue(unknown.reconciled(fresh).outbox.isEmpty())
        assertEquals(null, rejected.reconciled(fresh).outbox.single().seen)
        assertEquals(rejected, RoomNotes.decode(rejected.encode()))
    }

    @Test
    fun 保存待发记录失败不会提前清草稿或覆盖保存期间的编辑() = runBlocking {
        val main = TestMain()
        main.install()
        val storing = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        var posts = 0
        val room = object : TestDollarsRoom {
            override val viewer = 42
            override suspend fun collection(subjectId: Int) = Outcome.Success(null)
            override suspend fun notes() = Outcome.Success(RoomNotes())
            override suspend fun save(notes: RoomNotes): Outcome<Unit> {
                if (notes.outbox.isEmpty()) return Outcome.Success(Unit)
                storing.complete(Unit)
                resume.await()
                return Outcome.Failed(Failure.Storage)
            }
            override suspend fun sync(history: DollarsHistory, older: Boolean, refresh: Boolean) = error("未开启组件")
            override suspend fun authorize(token: String, oauth: Boolean) = error("未授权")
            override fun disconnect() = Unit
            override suspend fun react(id: Long, emoji: String) = error("未授权")
            override suspend fun voice(address: String) = error("未请求语音")
            override suspend fun upload(bytes: ByteArray, audio: Boolean) = error("未授权")

            override suspend fun read(previous: DollarsHistory) = Outcome.Success(previous)
            override suspend fun post(message: String): Outcome<Unit> {
                posts++
                return Outcome.Success(Unit)
            }
        }
        val model = DollarsViewModel(room)
        try {
            withTimeout(10_000) {
                withContext(main.dispatcher) {
                    model.watch()
                    model.handle(ChatEvent.Edit { it.copy(enhanced = false, draft = "试发", reply = 14L) })
                }
                val watcher = launch(main.dispatcher) { model.watch() }
                model.uiState.first { it.history.valueOrNull() != null }
                watcher.cancelAndJoin()
                withContext(main.dispatcher) { model.handle(ChatEvent.Send("试发")) }
                storing.await()
                val waiting = model.uiState.value.notes
                withContext(main.dispatcher) { model.handle(ChatEvent.Edit { it.copy(alerts = 2) }) }
                resume.complete(Unit)
                val settled = model.uiState.first { !it.sending }
                assertEquals(null, settled.persisted)
                val after = settled.notes
                assertTrue(waiting.outbox.isEmpty())
                assertEquals("试发", waiting.draft)
                assertEquals(14L, after.reply)
                assertEquals("试发", after.draft)
                assertEquals(2, after.alerts)
                assertEquals(0, posts)
            }
        } finally {
            resume.complete(Unit)
            main.uninstall(listOf(model.viewModelScope))
        }
    }

    @Test
    fun 第一条提交未返回时可以继续发第二条且按顺序各发送一次() = runBlocking {
        val main = TestMain()
        main.install()
        val started = CompletableDeferred<Unit>()
        val proceed = CompletableDeferred<Unit>()
        val posts = mutableListOf<String>()
        val room = object : TestDollarsRoom {
            override val viewer = 42
            override suspend fun collection(subjectId: Int) = Outcome.Success(null)
            override suspend fun notes() = Outcome.Success(RoomNotes(enhanced = false))
            override suspend fun save(notes: RoomNotes) = Outcome.Success(Unit)
            override suspend fun sync(history: DollarsHistory, older: Boolean, refresh: Boolean) = error("未开启组件")
            override suspend fun authorize(token: String, oauth: Boolean) = error("未授权")
            override fun disconnect() = Unit
            override suspend fun react(id: Long, emoji: String) = error("未授权")
            override suspend fun voice(address: String) = error("未请求语音")
            override suspend fun upload(bytes: ByteArray, audio: Boolean) = error("未授权")
            override suspend fun read(previous: DollarsHistory) =
                Outcome.Success(previous.merge(posts.mapIndexed { i, text -> message(text, 100L + i) }))
            override suspend fun post(message: String): Outcome<Unit> {
                posts += message
                if (posts.size == 1) {
                    started.complete(Unit)
                    proceed.await()
                }
                return Outcome.Success(Unit)
            }
        }
        val model = DollarsViewModel(room)
        try {
            withTimeout(8_000) {
                val watch = launch(main.dispatcher) { model.watch() }
                model.uiState.first { it.history is Load.Ready }
                watch.cancelAndJoin()
                withContext(main.dispatcher) { model.handle(ChatEvent.Send("第一条")) }
                started.await()
                val second = ChatEvent.Send("第二条")
                withContext(main.dispatcher) {
                    model.handle(ChatEvent.Edit { it.copy(draft = second.text) })
                    model.handle(second)
                }
                withContext(main.dispatcher) {
                    assertEquals(second.pending.id, model.uiState.value.persisted, "第二条不应等待第一条回读")
                    assertEquals(listOf("第一条"), posts)
                    model.handle(ChatEvent.Edit { it.copy(draft = "第三条", reply = 123L) })
                }
                proceed.complete(Unit)
                val after = model.uiState.first { it.sent == 2 }
                assertEquals(listOf("第一条", "第二条"), posts)
                assertEquals("第三条", after.notes.draft)
                assertEquals(123L, after.notes.reply)
            }
        } finally {
            proceed.complete(Unit)
            main.uninstall(listOf(model.viewModelScope))
        }
    }

    @Test
    fun 旧版待核对记录翻页前补记服务端进度_允许原站同秒新消息() {
        val notes = RoomNotes.decode("""{"pending":"好","seen":["known"],"rejected":false}""")
        val first = DollarsHistory().merge(listOf(message("另一条", 20, mine = false).copy(roomId = 50)))
        val restored = RoomNotes.decode(notes.beforePaging(first).encode())
        val old = first.merge(listOf(message("好", 10), message("好", 20).copy(roomId = 49)), older = true)
        assertEquals(restored, restored.reconciled(old))
        assertEquals(setOf("known"), restored.outbox.single().seen)
        val receipt = message("好", 20).copy(id = "new")
        assertTrue(restored.reconciled(old.merge(listOf(receipt))).outbox.isEmpty())
    }

    @Test
    fun 查找消息翻到自己的同文旧帖不能确认待发_下次轮询和重开仍然如此() = runBlocking {
        val main = TestMain()
        main.install()
        val recent = message("刚才", 200, mine = false).copy(roomId = 100)
        val earlier = listOf(message("好", 100).copy(roomId = 97), message("好", 200).copy(id = "98", roomId = 98))
        val receipt = message("好", 200).copy(id = "101", roomId = 101)
        var saved = RoomNotes(enhanced = true).encode()
        var posts = 0
        val room = object : TestDollarsRoom {
            override val viewer = 42
            override suspend fun collection(subjectId: Int) = Outcome.Success(null)
            override suspend fun notes() = Outcome.Success(RoomNotes.decode(saved))
            override suspend fun save(notes: RoomNotes): Outcome<Unit> {
                saved = notes.encode()
                return Outcome.Success(Unit)
            }
            override suspend fun authorize(token: String, oauth: Boolean) = error("未授权")
            override fun disconnect() = Unit
            override suspend fun react(id: Long, emoji: String) = error("未授权")
            override suspend fun voice(address: String) = error("未请求语音")
            override suspend fun upload(bytes: ByteArray, audio: Boolean) = error("未上传")
            override suspend fun sync(history: DollarsHistory, older: Boolean, refresh: Boolean) =
                Outcome.Success(history.merge(if (older) earlier else listOf(recent), older).copy(connected = true))
            override suspend fun read(previous: DollarsHistory) = Outcome.Success(previous)
            override suspend fun post(message: String): Outcome<Unit> {
                posts++
                return Outcome.Failed(Failure.Timeout)
            }
        }
        val model = DollarsViewModel(room)
        try {
            withTimeout(8_000) {
                val watch = launch(main.dispatcher) { model.watch() }
                model.uiState.first { it.connected }
                watch.cancelAndJoin()
                withContext(main.dispatcher) { model.handle(ChatEvent.Send("好")) }
                val awaiting = model.uiState.first { it.notes.outbox.singleOrNull()?.seen != null && it.activePosts.isEmpty() }
                val restored = RoomNotes.decode(saved)
                assertEquals(awaiting.notes, restored)
                withContext(main.dispatcher) { model.handle(ChatEvent.Older) }
                val loaded = model.uiState.first { !it.working && it.history.valueOrNull()?.messages?.size == 3 }
                assertEquals(0, loaded.sent, "翻阅旧记录不应确认新发言")
                val history = requireNotNull(loaded.history.valueOrNull())
                assertEquals(restored, restored.reconciled(history))
                withContext(main.dispatcher) { model.handle(ChatEvent.Check) }
                val checked = model.uiState.first { !it.working }
                assertEquals(restored.outbox, checked.notes.outbox)
                assertTrue(restored.reconciled(history.merge(listOf(receipt))).outbox.isEmpty())
                assertEquals(1, posts)
            }
        } finally {
            main.uninstall(listOf(model.viewModelScope))
        }
    }

    @Test
    fun timeoutAndDoubleTapPostOnceAndOnlyConfirmNewOwnMessage() = runBlocking {
        val main = TestMain()
        main.install()
        var reads = 0
        var posts = 0
        val room = object : TestDollarsRoom {
            override val viewer = 42
            override suspend fun collection(subjectId: Int) = Outcome.Success(null)
            override suspend fun notes() = Outcome.Success(RoomNotes())
            override suspend fun save(notes: RoomNotes) = Outcome.Success(Unit)
            override suspend fun sync(history: DollarsHistory, older: Boolean, refresh: Boolean) = error("未开启组件")
            override suspend fun authorize(token: String, oauth: Boolean) = error("未授权")
            override fun disconnect() = Unit
            override suspend fun react(id: Long, emoji: String) = error("未授权")
            override suspend fun voice(address: String) = error("未请求语音")
            override suspend fun upload(bytes: ByteArray, audio: Boolean) = error("未授权")

            override suspend fun read(previous: DollarsHistory): Outcome<DollarsHistory> {
                reads++
                return Outcome.Success(previous.merge(listOf(message("正文", 100L + reads))))
            }

            override suspend fun post(message: String): Outcome<Unit> {
                posts++
                return Outcome.Failed(Failure.Timeout)
            }
        }
        val model = DollarsViewModel(room)
        try {
            withTimeout(5_000) {
                withContext(main.dispatcher) {
                    model.watch()
                    assertEquals(0, reads)
                    model.handle(ChatEvent.Edit { it.copy(enhanced = false) })
                }
                val watch = launch(main.dispatcher) { model.watch() }
                model.uiState.first { it.history.valueOrNull() != null }
                watch.cancelAndJoin()
                withContext(main.dispatcher) {
                    model.handle(ChatEvent.Send("正文"))
                    model.handle(ChatEvent.Send("正文"))
                }
                val completed = model.uiState.first { it.sent == 1 && !it.sending }
                assertTrue(completed.persisted != null)
                assertEquals(1, posts)
                assertEquals(2, reads)
            }
        } finally {
            main.uninstall(listOf(model.viewModelScope))
        }
    }
}
