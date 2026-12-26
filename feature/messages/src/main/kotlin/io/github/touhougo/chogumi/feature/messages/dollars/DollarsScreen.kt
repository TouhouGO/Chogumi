package io.github.touhougo.chogumi.feature.messages.dollars

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import io.github.touhougo.chogumi.core.common.notice.FailureNotices
import io.github.touhougo.chogumi.core.data.repository.RoomNotes
import io.github.touhougo.chogumi.core.foundation.Load
import io.github.touhougo.chogumi.core.foundation.valueOrNull
import io.github.touhougo.chogumi.core.model.DollarsMessage
import io.github.touhougo.chogumi.core.reader.UserCardSheet
import io.github.touhougo.chogumi.core.reader.rememberUserCardState
import io.github.touhougo.chogumi.core.res.R
import io.github.touhougo.chogumi.core.ui.common.LocalAppFeatures
import io.github.touhougo.chogumi.core.ui.common.LoginGate
import io.github.touhougo.chogumi.core.ui.common.rememberLoginGate
import io.github.touhougo.chogumi.core.ui.composables.AppDropdownMenu
import io.github.touhougo.chogumi.core.ui.composables.AppMenuItem
import io.github.touhougo.chogumi.core.ui.composables.EmptyLine
import io.github.touhougo.chogumi.core.ui.composables.FailureNoticeEffect
import io.github.touhougo.chogumi.core.ui.composables.PageScaffold
import io.github.touhougo.chogumi.core.ui.composables.RetryError
import io.github.touhougo.chogumi.core.ui.composables.SkeletonCrossfade
import io.github.touhougo.chogumi.feature.messages.chat.ChatInput
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun DollarsScreen(
    isLoggedIn: Boolean,
    onLogin: () -> Unit,
    onBack: () -> Unit,
    onUserClick: (String) -> Unit,
    onSubject: (Int) -> Unit,
) {
    if (!LocalAppFeatures.current.dollars) {
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME, onEvent = onBack)
        return
    }
    val model = koinViewModel<DollarsViewModel>()
    val state by model.uiState.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(owner, isLoggedIn, attempt, model, state.notes.enhanced) {
        if (isLoggedIn) owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            launch { model.observePresence() }
            model.watch()
        }
    }
    DollarsPage(state, model.failures, rememberLoginGate(isLoggedIn, onLogin), onBack, onUserClick, { attempt++ }, onSubject, model::handle, model::voice)
}

private class SubmittedDraft(val pending: PendingDraft, val file: ByteArray?)

internal enum class Panel { Options, Search, Authorize, Consent, Blocked, Saved, Media }

@Composable
private fun AttachmentMenu(
    enabled: Boolean,
    connected: Boolean,
    masked: Boolean,
    media: RoomMedia,
    onToggleMask: () -> Unit,
    onConnect: () -> Unit,
) {
    var expanded by remember(enabled) { mutableStateOf(false) }
    val dismiss = { expanded = false }
    // 菜单以加号自己的触控区为锚点，位置随输入区和软键盘一起变化。
    Box {
        FilledTonalIconButton(enabled = enabled, onClick = { expanded = true }) {
            Icon(painterResource(R.drawable.add_24), stringResource(R.string.dollars_add))
        }
        AppDropdownMenu(expanded = expanded, onDismissRequest = dismiss) {
            val canAttach = connected && !media.recording
            AppMenuItem(stringResource(R.string.dollars_choose_image), dismiss, icon = R.drawable.image_24, enabled = canAttach) {
                media.choosePhoto()
            }
            AppMenuItem(stringResource(R.string.dollars_record), dismiss, icon = R.drawable.mic_24, enabled = canAttach) {
                media.startVoice()
            }
            AppMenuItem(
                stringResource(if (masked) R.string.dollars_unmask else R.string.dollars_mask),
                dismiss,
                icon = if (masked) R.drawable.visibility_24 else R.drawable.visibility_off_24,
                onClick = onToggleMask,
            )
            if (!connected) {
                AppMenuItem(stringResource(R.string.dollars_connect_media), dismiss, icon = R.drawable.link_24, onClick = onConnect)
            }
        }
    }
}

@Composable
internal fun DollarsPage(
    state: DollarsState,
    failures: FailureNotices,
    gate: LoginGate,
    onBack: () -> Unit,
    onUserClick: (String) -> Unit,
    onRetry: () -> Unit,
    onSubject: (Int) -> Unit,
    event: (ChatEvent) -> Unit,
    voice: suspend (String) -> ByteArray? = { null },
    media: RoomMedia = rememberRoomMedia(event),
) {
    val snackbar = remember { SnackbarHostState() }
    FailureNoticeEffect(failures, snackbar)
    val history = state.history.valueOrNull()
    val rows = remember(history, state.notes.blocked) {
        history?.messages.orEmpty().filter { !it.removed && it.uid !in state.notes.blocked }
    }
    var panel by remember { mutableStateOf<Panel?>(null) }
    val card = rememberUserCardState()
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val body = remember(state.loaded) { TextFieldState(state.notes.draft) }
    val reader = remember { RoomReader() }
    var mentionIds by remember(state.loaded) { mutableStateOf(state.notes.mentions) }
    fun edit(action: (RoomNotes) -> RoomNotes) = event(ChatEvent.Edit(action))
    fun mention(author: DollarsMessage) {
        panel = null
        body.edit {
            val prefix = asCharSequence().subSequence(0, selection.min).toString()
            val start = Regex("""(?:^|\s)@[^@\s]*$""").find(prefix)?.let { prefix.lastIndexOf('@') } ?: selection.min
            val gap = if (start > 0 && !charAt(start - 1).isWhitespace()) " " else ""
            val text = "$gap@${author.name} "
            replace(start, selection.max, text)
            selection = TextRange(start + text.length)
        }
        mentionIds = mentionIds + (author.name to author.uid)
        edit { it.copy(mentions = mentionIds) }
        focus.requestFocus()
        keyboard?.show()
    }
    fun reply(row: DollarsMessage) {
        if (row.roomId == null || !state.connected) return
        panel = null
        edit { it.copy(reply = row.roomId) }
        focus.requestFocus()
        keyboard?.show()
    }
    LaunchedEffect(state.loaded) {
        if (state.loaded) {
            if (state.notes.enhanced == null) panel = Panel.Consent
            snapshotFlow { body.text.toString() }.collect { draft -> edit { it.copy(draft = draft) } }
        }
    }
    // 页面重建后仍按提交时的输入原文核对。附件只属于原页面，不能清掉新选的文件。
    var submitted by remember { mutableStateOf(state.submitting?.let { SubmittedDraft(it, null) }) }
    LaunchedEffect(state.persisted, state.failedSubmission) {
        val draft = submitted ?: return@LaunchedEffect
        if (draft.pending.id === state.persisted) {
            if (draft.pending.body == body.text.toString()) {
                body.clearText()
                mentionIds = emptyMap()
            }
            if (draft.file != null && draft.file === media.bytes) media.clear()
            submitted = null
        } else if (draft.pending.id === state.failedSubmission) {
            submitted = null
        }
    }
    PageScaffold(
        title = stringResource(R.string.dollars_title),
        collapseTopBar = false,
        onBack = onBack,
        snackbarHost = { SnackbarHost(snackbar) },
        actions = {
            IconButton(enabled = state.canSearch, onClick = { panel = Panel.Search }) { Icon(painterResource(R.drawable.search_24), stringResource(R.string.dollars_search)) }
            IconButton(onClick = { panel = Panel.Options }) { Icon(painterResource(R.drawable.tune_24), stringResource(R.string.dollars_settings)) }
        },
        floatingActionButton = { RoomNavigation(state, rows, reader) },
        bottomBar = {
            if (history != null || state.history == Load.Pending) {
                Column {
                    if (history != null) RoomStatus(state, event)
                    val target = state.notes.reply?.let { history?.resolve(it) }?.takeUnless { it.uid in state.notes.blocked }
                    val mask = state.notes.masked
                    if (mask) RoomStrip(stringResource(R.string.dollars_spoiler_warning), stringResource(R.string.cancel)) { edit { it.copy(masked = false) } }
                    media.Preview()
                    val typed = body.text.toString()
                    val query = Regex("""(?:^|\s)@([^@\s]{0,24})$""").find(typed.take(body.selection.min))?.groupValues?.get(1)
                    if (query != null && history != null) {
                        Row(Modifier.horizontalScroll(rememberScrollState())) {
                            rows.asReversed().distinctBy { it.uid }.filter { !it.mine && it.uid > 0 && it.name.contains(query) }.take(10).forEach { user ->
                                TextButton(onClick = { mention(user) }) { Text("@${user.name}（#${user.uid}）") }
                            }
                        }
                    }
                    ChatInput(
                        body, stringResource(R.string.dollars_hint),
                        enabled = history != null && !media.recording, sendEnabled = !state.sending && submitted == null,
                        focus = focus, hasAttachment = media.bytes != null,
                        send = gate.guard {
                            when {
                                submitted != null -> Unit
                                state.notes.reply != null && (target == null || !state.connected) -> panel = Panel.Options
                                media.bytes != null && !state.connected -> panel = Panel.Options
                                else -> {
                                    val raw = typed.trim().let { if (state.connected) encodeMentions(it, mentionIds) else it }
                                    val text = if (mask && raw.isNotBlank()) "[mask]$raw[/mask]" else raw
                                    val quote = target?.let { "[quote=${it.roomId}][/quote]" }.orEmpty()
                                    val submission = ChatEvent.Send(quote + text, media.bytes, media.audio, draft = typed)
                                    submitted = SubmittedDraft(submission.pending, submission.file)
                                    event(submission)
                                }
                            }
                        },
                        header = {
                            if (state.notes.reply != null) {
                                RoomReplyPreview(target, loading = history == null, jump = reader::jump) { edit { it.copy(reply = null) } }
                            }
                        },
                        attachment = {
                            AttachmentMenu(
                                enabled = history != null, connected = state.connected, masked = mask, media = media,
                                onToggleMask = { edit { it.copy(masked = !it.masked) } },
                                onConnect = { panel = Panel.Consent },
                            )
                        },
                    )
                }
            }
        },
    ) { padding ->
        SkeletonCrossfade(
            loading = state.history == Load.Pending,
            modifier = Modifier.fillMaxSize().roomBackdrop(padding).padding(padding),
            skeleton = { RoomSkeleton() },
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                when (val load = state.history) {
                    Load.Pending -> Unit
                    is Load.Failed -> RetryError(load.failure, onRetry = onRetry, Modifier.fillMaxWidth(), compact = true)
                    is Load.Ready -> if (rows.isEmpty() && state.notes.outbox.isEmpty()) EmptyLine(stringResource(R.string.dollars_empty)) else {
                        RoomStream(state, rows, load.value, reader, event, onUserClick, onSubject,
                            onAudio = { media.Voice(it, voice) }, onAuthor = { card.open(it.uid) }, onMention = ::mention, onReply = ::reply,
                            onAuthorize = { panel = Panel.Authorize })
                    }
                }
            }
        }
    }
    state.editing?.let { message ->
        RoomRevision(message, state, snackbar, event, covered = panel != null, authorize = { panel = Panel.Authorize })
    }
    panel?.let { page ->
        RoomPanel(page, state, rows, snackbar, event, open = { panel = it },
            onJump = { reader.jump(it.key); panel = null })
    }
    val author = rows.lastOrNull { it.uid == card.openId } ?: return
    val key = author.userKey ?: return
    UserCardSheet(
        nickname = author.name, avatarUrl = author.avatar, sign = "", username = key, userId = author.uid,
        isOwn = author.mine, onDismiss = card::close, onOpenProfile = { onUserClick(key) }, onModerate = null,
    )
}

internal fun encodeMentions(text: String, users: Map<String, Int>): String =
    users.entries.sortedByDescending { it.key.length }.fold("$text ") { value, (name, uid) ->
        if (name.any { it == '[' || it == ']' } || uid <= 0) value
        else value.replace("@$name ", "[user=$uid]$name[/user] ")
    }.trimEnd()
