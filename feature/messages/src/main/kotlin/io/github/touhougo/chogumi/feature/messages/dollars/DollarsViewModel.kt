package io.github.touhougo.chogumi.feature.messages.dollars

import androidx.lifecycle.viewModelScope
import io.github.touhougo.chogumi.core.common.notice.FailureNotices
import io.github.touhougo.chogumi.core.common.viewmodel.StateViewModel
import io.github.touhougo.chogumi.core.data.repository.DollarsRoom
import io.github.touhougo.chogumi.core.data.repository.RoomNotes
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 仅标识本次提交，状态中不持有附件或编辑框。重试和回执都不生成新的清稿信号。 */
internal class SubmissionId

internal data class DollarsState(
    val history: Load<DollarsHistory> = Load.Pending,
    val sending: Boolean = false,
    val sent: Int = 0,
    val persisted: SubmissionId? = null,
    val notes: RoomNotes = RoomNotes(),
    val loaded: Boolean = false,
    val viewer: Int = 0,
    val authorized: Boolean = false,
    val working: Boolean = false,
    val progress: Map<Int, UserCollectionBo?> = emptyMap(),
) {
    val connected get() = notes.enhanced == true && history.valueOrNull()?.connected == true
}

internal sealed interface ChatEvent {
    class Edit(val change: (RoomNotes) -> RoomNotes) : ChatEvent
    class MediaFailure(val resource: Int) : ChatEvent
    class Subject(val id: Int) : ChatEvent
    class Login(val token: String) : ChatEvent
    class Reaction(val id: Long, val emoji: String) : ChatEvent
    class Send(val text: String, val file: ByteArray? = null, val audio: Boolean = false) : ChatEvent {
        val id = SubmissionId()
    }
    data object Logout : ChatEvent
    data object Older : ChatEvent
    data object Check : ChatEvent
    data object Retry : ChatEvent
    data object Dismiss : ChatEvent
}

internal fun RoomNotes.clearReceipt() = copy(pending = null, seen = emptySet(), rejected = false)

internal fun DollarsMessage.addressedTo(viewer: Int, history: DollarsHistory) =
    !mine && (mentions(viewer) || replyTo?.let { history.resolve(it)?.mine } == true)

internal class DollarsViewModel(private val room: DollarsRoom) :
    StateViewModel<DollarsState>(DollarsState(viewer = room.viewer)) {
    val failures = FailureNotices()
    private val queue = Mutex()
    private val storage = Mutex()
    private var cooldown = 0

    private fun change(transform: (RoomNotes) -> RoomNotes) {
        val before = currentState.notes
        val notes = transform(before)
        if (before == notes) return
        updateState { it.copy(notes = notes) }
        viewModelScope.launch {
            withContext(NonCancellable) { storage.withLock { persist(currentState.notes) } }
        }
    }

    private suspend fun persist(notes: RoomNotes): Boolean {
        val result = room.save(notes)
        if (result is Outcome.Failed) failures.post(result.failure)
        return result is Outcome.Success
    }

    // 先把待核对内容写入存储。写入期间其他编辑可能已经发生，完成时只合并本次提交负责的字段。
    private suspend fun prepare(wire: String, seen: Set<String>, original: RoomNotes, id: SubmissionId?): Boolean =
        storage.withLock {
            fun RoomNotes.staged(): RoomNotes {
                val next = copy(pending = wire, seen = seen, rejected = false)
                if (id == null) return next
                return next.copy(
                    draft = if (draft == original.draft) "" else draft,
                    reply = if (reply == original.reply) null else reply,
                    masked = masked && !original.masked,
                    mentions = if (mentions == original.mentions) emptyMap() else mentions,
                )
            }
            if (!persist(currentState.notes.staged())) return@withLock false
            updateState { it.copy(notes = it.notes.staged(), persisted = id ?: it.persisted) }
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
                updateState { it.copy(history = Load.Ready(next)) }
                val notes = currentState.notes
                if (!notes.rejected && notes.pending != null && next.messages.any {
                        it.mine && !it.removed && it.key !in notes.seen && it.body.trim() == notes.pending
                    }
                ) {
                    change { it.clearReceipt() }
                    updateState { it.copy(sent = it.sent + 1) }
                }
            }
        }
        return null
    }

    fun handle(event: ChatEvent) {
        when (event) {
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
            is ChatEvent.Send -> send(event.text, event.file, event.audio, id = event.id)
            ChatEvent.Retry -> currentState.notes.takeIf { it.rejected }?.pending?.let { send(it, id = null) }
            ChatEvent.Dismiss -> if (!currentState.sending) change { it.clearReceipt() }
            ChatEvent.Logout -> {
                room.disconnect()
                updateState { it.copy(authorized = false) }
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
            is ChatEvent.Login -> {
                if (currentState.notes.enhanced != true) return null
                val result = room.authorize(event.token.trim())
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

    suspend fun voice(address: String): ByteArray? {
        if (!currentState.connected) return null
        return room.voice(address).valueOrNull()?.takeIf { currentState.connected }
    }

    fun send(text: String, file: ByteArray? = null, audio: Boolean = false, id: SubmissionId? = SubmissionId()) {
        val state = currentState
        if (state.sending || state.history !is Load.Ready || text.isBlank() && file == null) return
        if (state.notes.pending != null && id != null || file != null && !state.connected) return
        updateState { it.copy(sending = true) }
        viewModelScope.launch {
            try {
                val tag = if (file != null) {
                    when (val upload = room.upload(file, audio)) {
                        is Outcome.Success -> upload.value
                        is Outcome.Failed -> {
                            failures.post(upload.failure)
                            return@launch
                        }
                    }
                } else ""
                val wire = listOf(text.trim(), tag).filter(String::isNotBlank).joinToString("\n")
                queue.withLock {
                    val history = currentState.history.valueOrNull() ?: return@withLock
                    val seen = history.messages.filter { it.mine && it.body.trim() == wire }.map { it.key }.toSet()
                    if (!prepare(wire, seen, state.notes, id)) return@withLock
                    val result = room.post(wire)
                    if (result is Outcome.Failed && !result.failure.mayHaveReachedServer()) {
                        change { it.copy(rejected = true) }
                        failures.post(result.failure)
                        return@withLock
                    }
                    if (read(site = true) == Failure.SessionChanged || currentState.notes.pending == null) return@withLock
                    delay(1_500)
                    read(refresh = true)
                }
            } finally {
                updateState { it.copy(sending = false) }
            }
        }
    }
}
