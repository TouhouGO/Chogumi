package io.github.touhougo.chogumi.feature.messages.dollars

import androidx.lifecycle.viewModelScope
import io.github.touhougo.chogumi.core.common.notice.FailureNotices
import io.github.touhougo.chogumi.core.common.viewmodel.StateViewModel
import io.github.touhougo.chogumi.core.data.repository.DollarsRoom
import io.github.touhougo.chogumi.core.data.repository.RoomNotes
import io.github.touhougo.chogumi.core.data.repository.RoomPost
import io.github.touhougo.chogumi.core.foundation.Failure
import io.github.touhougo.chogumi.core.foundation.Load
import io.github.touhougo.chogumi.core.foundation.Outcome
import io.github.touhougo.chogumi.core.foundation.mayHaveReachedServer
import io.github.touhougo.chogumi.core.foundation.valueOrNull
import io.github.touhougo.chogumi.core.model.DollarsHistory
import io.github.touhougo.chogumi.core.model.DollarsMessage
import io.github.touhougo.chogumi.core.model.UserCollectionBo
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 仅标识本次提交，状态中不持有附件或编辑框。重试和回执都不生成新的清稿信号。 */
internal class SubmissionId

/** 上传或保存期间跨页面重建保留输入原文。完成后只保留提交标识。 */
internal class PendingDraft(val body: String) {
    val id = SubmissionId()
}

internal data class DollarsState(
    val history: Load<DollarsHistory> = Load.Pending,
    val submitting: PendingDraft? = null,
    val activePosts: Set<String> = emptySet(),
    val failedSubmission: SubmissionId? = null,
    val sent: Int = 0,
    val persisted: SubmissionId? = null,
    val notes: RoomNotes = RoomNotes(),
    val loaded: Boolean = false,
    val viewer: Int = 0,
    val authorized: Boolean = false,
    val editing: DollarsMessage? = null,
    val online: Set<Int>? = null,
    val working: Boolean = false,
    val progress: Map<Int, UserCollectionBo?> = emptyMap(),
) {
    val sending get() = submitting != null
    val canSearch get() = history.valueOrNull() != null
    val connected get() = notes.enhanced == true && history.valueOrNull()?.connected == true
}

internal sealed interface ChatEvent {
    class Edit(val change: (RoomNotes) -> RoomNotes) : ChatEvent
    class MediaFailure(val resource: Int) : ChatEvent
    class Subject(val id: Int) : ChatEvent
    class Login(val token: String, val oauth: Boolean = false) : ChatEvent
    class BeginEdit(val message: DollarsMessage?) : ChatEvent
    class Revise(val message: DollarsMessage, val replacement: String?) : ChatEvent
    class Reaction(val id: Long, val emoji: String) : ChatEvent
    class Send(val text: String, val file: ByteArray? = null, val audio: Boolean = false, draft: String = text) : ChatEvent {
        val pending = PendingDraft(draft)
    }
    data object Logout : ChatEvent
    data object Older : ChatEvent
    data object Check : ChatEvent
    class Retry(val id: String) : ChatEvent
    class Dismiss(val id: String) : ChatEvent
}

// 用发帖前服务端已有的最新时间和组件编号，不依赖本机时钟。原站允许同秒发言，仍要比较消息键。
private fun RoomPost.tracked(history: DollarsHistory) = copy(
    seen = seen.orEmpty() + history.seenPosts(wire),
    fromSecond = fromSecond ?: history.messages.lastOrNull()?.timestamp,
    afterRoomId = afterRoomId ?: history.cursor,
)

/** 翻页本身不产生回执。旧版待核对记录没有组件编号，在合并更早的消息前补记已有范围。 */
internal fun RoomNotes.beforePaging(previous: DollarsHistory) = copy(outbox = outbox.map { post ->
    if (post.seen == null || post.afterRoomId != null) post else post.tracked(previous)
})

/** 一条回读只认领一次。即使两条同文同时等待，也要把已认领的键记进另一条的回读基线。 */
internal fun RoomNotes.reconciled(history: DollarsHistory): RoomNotes {
    if (outbox.isEmpty()) return this
    val claimed = mutableMapOf<String, MutableSet<String>>()
    val remaining = outbox.filter { post ->
        val seen = post.seen ?: return@filter true
        val used = claimed.getOrPut(post.wire) { mutableSetOf() }
        val key = history.confirmation(seen + used, post.wire, post.fromSecond, post.afterRoomId) ?: return@filter true
        used.add(key)
        false
    }
    if (remaining.size == outbox.size) return this
    return copy(outbox = remaining.map { post ->
        if (post.seen == null) post else post.copy(seen = post.seen.orEmpty() + claimed[post.wire].orEmpty())
    })
}

internal fun DollarsMessage.addressedTo(viewer: Int, history: DollarsHistory) =
    !mine && (mentions(viewer) || replyTo?.let { history.resolve(it)?.mine } == true)

internal fun DollarsState.canManage(row: DollarsMessage) =
    connected && viewer > 0 && row.mine && row.uid == viewer && !row.removed && (row.roomId ?: 0) > 0

// 文字也是本地消息键的一部分。用组件编号跟踪同一条消息，编辑后保留收藏和阅读位置。
internal fun RoomNotes.afterRevision(old: DollarsMessage, updated: DollarsMessage): RoomNotes {
    val key = updated.key.takeUnless { updated.removed }
    return copy(
        saved = if (old.key in saved) (saved - old.key) + listOfNotNull(key) else saved,
        anchor = if (anchor == old.key) key else anchor,
        read = if (read == old.key) key else read,
        reply = if (updated.removed && reply == old.roomId) null else reply,
    )
}

internal class DollarsViewModel(private val room: DollarsRoom) :
    StateViewModel<DollarsState>(DollarsState(viewer = room.viewer)) {
    val failures = FailureNotices()
    private val queue = Mutex()
    private val storage = Mutex()
    private var cooldown = 0

    /** 只由 RESUMED 页面收集。断开、切后台和更改共享开关都会先取消旧的连接。 */
    suspend fun observePresence() {
        val users = uiState.map { state ->
            state.history.valueOrNull()?.messages.orEmpty().asSequence()
                .filter { !it.removed && it.uid > 0 && it.uid !in state.notes.blocked && it.uid != state.viewer }
                .map { it.uid }.toSet()
        }.distinctUntilChanged()
        uiState.map { it.notes.sharePresence.takeIf { _ -> it.connected } }.distinctUntilChanged().collectLatest { share ->
            if (share == null) return@collectLatest
            try {
                room.presence(share, users).collect { online -> updateState { it.copy(online = online) } }
            } finally {
                updateState { it.copy(online = null) }
            }
        }
    }

    private fun change(transform: (RoomNotes) -> RoomNotes) {
        val before = currentState.notes
        val changed = transform(before)
        val notes = if (changed.enhanced == true) changed else changed.copy(sharePresence = false)
        if (before == notes) return
        updateState { it.copy(notes = notes) }
        saveCurrent()
    }

    private fun saveCurrent() {
        viewModelScope.launch {
            withContext(NonCancellable) { storage.withLock { persist(currentState.notes) } }
        }
    }

    private suspend fun persist(notes: RoomNotes): Boolean {
        val result = room.save(notes)
        if (result is Outcome.Failed) failures.post(result.failure)
        return result is Outcome.Success
    }

    // 只有本地写入和附件上传占用本次提交。前一条网络请求等多久都不能阻止下一条入队。
    private suspend fun prepare(post: RoomPost, original: RoomNotes, id: SubmissionId) = storage.withLock {
        fun RoomNotes.staged() = copy(
            outbox = outbox + post,
            draft = if (draft == original.draft) "" else draft,
            reply = if (reply == original.reply) null else reply,
            masked = masked && !original.masked,
            mentions = if (mentions == original.mentions) emptyMap() else mentions,
        )
        if (!persist(currentState.notes.staged())) return@withLock false
        updateState { it.copy(notes = it.notes.staged(), persisted = id, submitting = null, activePosts = it.activePosts + post.id) }
        true
    }

    suspend fun watch() {
        updateState { it.copy(progress = emptyMap()) }
        if (!currentState.loaded) {
            when (val result = room.notes()) {
                is Outcome.Failed -> {
                    updateState { it.copy(history = Load.Failed(result.failure)) }
                    return
                }
                is Outcome.Success -> updateState { it.copy(notes = result.value, loaded = true) }
            }
        }
        if (currentState.notes.enhanced == null) return
        var failed = false
        while (currentCoroutineContext().isActive) {
            val error = queue.withLock { read() }
            if (error != null) {
                if (currentState.history is Load.Failed || error == Failure.SessionChanged) return
                if (!failed) failures.post(error)
            }
            failed = error != null
            delay(when {
                failed -> 10_000L
                currentState.connected -> 3_000L
                else -> 1_500L
            })
        }
    }

    private suspend fun read(older: Boolean = false, refresh: Boolean = false, site: Boolean = false): Failure? {
        val previous = currentState.history.valueOrNull() ?: DollarsHistory()
        val useService = currentState.notes.enhanced == true && !site && (refresh || older || cooldown-- <= 0)
        val enhanced = if (useService) room.sync(previous, older, refresh) else null
        if (enhanced is Outcome.Failed) {
            if (older || enhanced.failure == Failure.SessionChanged) return enhanced.failure
            cooldown = 12
        }
        val batch = if (enhanced is Outcome.Success) enhanced else room.read(previous)
        when (batch) {
            is Outcome.Failed -> {
                if (currentState.history !is Load.Ready) updateState { it.copy(history = Load.Failed(batch.failure)) }
                return batch.failure
            }
            is Outcome.Success -> {
                if (useService && currentState.notes.enhanced != true) return null
                val next = batch.value.copy(connected = batch.value.connected || site && previous.connected)
                val before = currentState.notes
                val after = if (older) before.beforePaging(previous) else before.reconciled(next)
                val count = before.outbox.size - after.outbox.size
                // 回执和气泡同帧替换，不能让本地待发和已确认消息同时出现。
                updateState { it.copy(history = Load.Ready(next), notes = after, sent = it.sent + count) }
                if (after != before) saveCurrent()
            }
        }
        return null
    }

    fun handle(event: ChatEvent) {
        when (event) {
            is ChatEvent.BeginEdit -> {
                if (event.message == null || currentState.canManage(event.message) && currentState.authorized) {
                    updateState { it.copy(editing = event.message) }
                }
            }
            is ChatEvent.Edit -> {
                val before = currentState.notes.enhanced
                change(event.change)
                if (currentState.notes.enhanced != before) {
                    if (currentState.notes.enhanced != true) handle(ChatEvent.Logout)
                    cooldown = 0
                }
            }
            is ChatEvent.MediaFailure -> failures.post(event.resource)
            is ChatEvent.Subject -> if (event.id !in currentState.progress) {
                updateState { it.copy(progress = it.progress + (event.id to null)) }
                viewModelScope.launch {
                    val entry = room.collection(event.id).valueOrNull()
                    if (entry != null) updateState { it.copy(progress = it.progress + (event.id to entry)) }
                }
            }
            is ChatEvent.Send -> send(event)
            is ChatEvent.Retry -> {
                val post = currentState.notes.outbox.firstOrNull { it.id == event.id } ?: return
                if (post.seen != null || post.id in currentState.activePosts) return
                updateState { it.copy(activePosts = it.activePosts + post.id) }
                viewModelScope.launch { deliver(post) }
            }
            is ChatEvent.Dismiss -> if (event.id !in currentState.activePosts) {
                change { notes -> notes.copy(outbox = notes.outbox.filterNot { it.id == event.id }) }
            }
            ChatEvent.Logout -> {
                room.disconnect()
                updateState { it.copy(authorized = false, editing = null) }
            }
            else -> {
                if (currentState.working) return
                updateState { it.copy(working = true) }
                viewModelScope.launch {
                    try {
                        queue.withLock { perform(event) }?.let { failures.post(it) }
                    } finally {
                        updateState { it.copy(working = false) }
                    }
                }
            }
        }
    }

    private suspend fun perform(event: ChatEvent): Failure? {
        when (event) {
            is ChatEvent.Revise -> return revise(event)
            is ChatEvent.Login -> {
                if (currentState.notes.enhanced != true) return null
                val result = room.authorize(event.token.trim(), event.oauth)
                if (result is Outcome.Failed) return result.failure
                if (currentState.notes.enhanced != true) room.disconnect()
                updateState { it.copy(authorized = it.notes.enhanced == true) }
                return null
            }
            is ChatEvent.Reaction -> {
                if (!currentState.authorized || !currentState.connected) return null
                val result = room.react(event.id, event.emoji)
                if (result is Outcome.Failed) return result.failure
            }
            ChatEvent.Older -> if (currentState.connected) return read(older = true)
            else -> Unit
        }
        return read(refresh = true)
    }

    private suspend fun revise(event: ChatEvent.Revise): Failure? {
        val state = currentState
        val original = event.message
        val id = original.roomId ?: return Failure.BadResponse
        val history = state.history.valueOrNull() ?: return Failure.Offline
        val row = history.resolve(id) ?: return Failure.BadResponse
        if (!state.authorized || !state.canManage(row) || row.key != original.key) return Failure.BadResponse
        val content = event.replacement?.trim()
        if (content != null && (content.isBlank() || state.editing?.key != row.key)) return Failure.BadResponse
        val result = room.revise(row, content)
        if (result is Outcome.Failed) {
            if ((result.failure as? Failure.Http)?.status == 401) {
                room.disconnect()
                updateState { it.copy(authorized = false) }
            }
            return result.failure
        }
        // PUT/DELETE 即使针对首屏以外的历史也要立刻生效，不能只刷新最近一页。
        val updated = if (content == null) row.copy(body = "", removed = true, reactions = emptyMap())
            else row.copy(body = content, edited = true)
        val next = history.merge(listOf(updated))
        updateState {
            it.copy(
                history = Load.Ready(next),
                notes = it.notes.afterRevision(row, updated),
                editing = it.editing?.takeUnless { target -> target.roomId == id },
            )
        }
        saveCurrent()
        return null
    }

    suspend fun voice(address: String): ByteArray? {
        if (!currentState.connected) return null
        return room.voice(address).valueOrNull()?.takeIf { currentState.connected }
    }

    private fun send(event: ChatEvent.Send) {
        val state = currentState
        val text = event.text
        val file = event.file
        val pending = event.pending
        val id = pending.id
        if (state.sending || state.history !is Load.Ready || text.isBlank() && file == null || file != null && !state.connected) {
            updateState { it.copy(failedSubmission = id) }
            return
        }
        updateState { it.copy(submitting = pending) }
        viewModelScope.launch {
            val post = try {
                val tag = if (file != null) {
                    when (val upload = room.upload(file, event.audio)) {
                        is Outcome.Success -> upload.value
                        is Outcome.Failed -> {
                            failures.post(upload.failure)
                            return@launch
                        }
                    }
                } else ""
                val entry = RoomPost(listOf(text.trim(), tag).filter(String::isNotBlank).joinToString("\n"))
                if (!prepare(entry, state.notes.copy(draft = pending.body), id)) return@launch
                entry
            } finally {
                if (currentState.persisted !== id) updateState { it.copy(submitting = null, failedSubmission = id) }
            }
            deliver(post)
        }
    }

    // 串行提交，每次都使用上一条回读之后的历史。只有明确失败的记录可以由用户再次提交。
    private suspend fun deliver(post: RoomPost) {
        try {
            queue.withLock {
                val history = currentState.history.valueOrNull() ?: return@withLock
                val tracked = post.tracked(history)
                fun RoomNotes.replacePost(next: RoomPost) = copy(outbox = outbox.map { if (it.id == post.id) next else it })
                val ready = storage.withLock {
                    val saved = persist(currentState.notes.replacePost(tracked))
                    if (saved) updateState { it.copy(notes = it.notes.replacePost(tracked)) }
                    saved
                }
                if (!ready) return@withLock
                val result = room.post(post.wire)
                if (result is Outcome.Failed && !result.failure.mayHaveReachedServer()) {
                    change { it.replacePost(post) }
                    failures.post(result.failure)
                    return@withLock
                }
                // 核对不明的结果交给前台轮询。不能为了等回执把下一条也堵在锁外。
                read(site = true)
            }
        } finally {
            updateState { it.copy(activePosts = it.activePosts - post.id) }
        }
    }
}
