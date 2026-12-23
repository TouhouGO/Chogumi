package io.github.touhougo.chogumi.feature.messages.dollars

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.touhougo.chogumi.core.common.notice.FailureNotices
import io.github.touhougo.chogumi.core.foundation.Load
import io.github.touhougo.chogumi.core.foundation.valueOrNull
import io.github.touhougo.chogumi.core.model.DollarsMessage
import io.github.touhougo.chogumi.core.reader.UserCardSheet
import io.github.touhougo.chogumi.core.reader.rememberUserCardState
import io.github.touhougo.chogumi.core.res.R
import io.github.touhougo.chogumi.core.ui.common.LocalAppFeatures
import io.github.touhougo.chogumi.core.ui.common.LoginGate
import io.github.touhougo.chogumi.core.ui.common.ReaderTypography
import io.github.touhougo.chogumi.core.ui.common.rememberLoginGate
import io.github.touhougo.chogumi.core.ui.composables.CircleAvatar
import io.github.touhougo.chogumi.core.ui.composables.EmptyLine
import io.github.touhougo.chogumi.core.ui.composables.FailureNoticeEffect
import io.github.touhougo.chogumi.core.ui.composables.MetaText
import io.github.touhougo.chogumi.core.ui.composables.PageScaffold
import io.github.touhougo.chogumi.core.ui.composables.RetryError
import io.github.touhougo.chogumi.core.ui.composables.relativeTimeText
import io.github.touhougo.chogumi.feature.messages.chat.AvatarSize
import io.github.touhougo.chogumi.feature.messages.chat.BubbleFrame
import io.github.touhougo.chogumi.feature.messages.chat.BubbleRowFrame
import io.github.touhougo.chogumi.feature.messages.chat.ChatBody
import io.github.touhougo.chogumi.feature.messages.chat.ChatInput
import io.github.touhougo.chogumi.feature.messages.chat.ChatSkeleton
import io.github.touhougo.chogumi.feature.messages.chat.RunGap
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun DollarsScreen(isLoggedIn: Boolean, onLogin: () -> Unit, onBack: () -> Unit, onUserClick: (String) -> Unit) {
    if (!LocalAppFeatures.current.dollars) {
        // 旧版恢复的页面或在另一页关掉入口的会话，回到前台时退出，不启动轮询。
        LifecycleEventEffect(Lifecycle.Event.ON_RESUME, onEvent = onBack)
        return
    }
    val viewModel: DollarsViewModel = koinViewModel()
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val gate = rememberLoginGate(isLoggedIn, onLogin)
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(viewModel, lifecycle, attempt, isLoggedIn) {
        if (isLoggedIn) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { viewModel.watch() }
    }
    DollarsPage(state, viewModel.failures, gate, onBack, onUserClick, onRetry = { attempt++ }, onSend = viewModel::send)
}

@Composable
internal fun DollarsPage(
    state: DollarsState,
    failures: FailureNotices,
    gate: LoginGate,
    onBack: () -> Unit,
    onUserClick: (String) -> Unit,
    onRetry: () -> Unit,
    onSend: (String) -> Unit,
) {
    val userCard = rememberUserCardState()
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val body = rememberTextFieldState()
    val list = rememberLazyListState()
    val snackbar = remember { SnackbarHostState() }
    var handled by rememberSaveable { mutableIntStateOf(state.sent) }
    FailureNoticeEffect(failures, snackbar)
    val pinned by remember { derivedStateOf { !list.canScrollBackward } }
    val followLatest = pinned
    LaunchedEffect(state.history.valueOrNull()?.messages?.lastOrNull()?.key) {
        if (followLatest) list.scrollToItem(0)
    }
    LaunchedEffect(state.sent) {
        if (state.sent > handled) {
            handled = state.sent
            body.clearText()
            list.scrollToItem(0)
        }
    }
    PageScaffold(
        title = stringResource(R.string.dollars_title),
        subtitle = stringResource(R.string.dollars_public),
        onBack = onBack,
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (state.history is Load.Ready) {
                ChatInput(
                    body = body,
                    hint = stringResource(R.string.dollars_hint),
                    enabled = !state.sending,
                    send = gate.guard { onSend(body.text.toString().trim()) },
                    focus = focus,
                )
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
            when (val result = state.history) {
                Load.Pending -> ChatSkeleton(Modifier.fillMaxSize())
                is Load.Failed -> RetryError(result.failure, onRetry = onRetry, Modifier.fillMaxWidth(), compact = true)
                is Load.Ready -> {
                    val messages = result.value.messages
                    if (messages.isEmpty()) EmptyLine(stringResource(R.string.dollars_empty))
                    // 稳定键保持阅读位置。只有停在底部和本人刚发言时跟随最新一条。
                    LazyColumn(state = list, reverseLayout = true, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 8.dp)) {
                        items(messages.asReversed(), key = { it.key }) { message ->
                            DollarsBubble(message, onUserClick, onAvatarClick = { userCard.open(message.uid) }) {
                                if (!state.sending) {
                                    body.mention(message.name)
                                    focus.requestFocus()
                                    keyboard?.show()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    // 卡片跟着用户而非某一条懒列表项，滚动和增量更新都不会重新选人。
    val selected = userCard.openId ?: return
    val author = state.history.valueOrNull()?.messages?.lastOrNull { it.uid == selected } ?: return
    val key = author.userKey ?: return
    UserCardSheet(
        nickname = author.name,
        avatarUrl = author.avatar,
        sign = "",
        username = key,
        userId = author.uid,
        isOwn = author.mine,
        onDismiss = userCard::close,
        onOpenProfile = { onUserClick(key) },
        onModerate = null,
    )
}

private fun TextFieldState.mention(name: String) {
    edit {
        val start = selection.min
        val separator = if (start > 0 && !charAt(start - 1).isWhitespace()) " " else ""
        val text = "$separator@$name "
        replace(start, selection.max, text)
        selection = androidx.compose.ui.text.TextRange(start + text.length)
    }
}

@Composable
private fun DollarsBubble(
    message: DollarsMessage,
    onUserClick: (String) -> Unit,
    onAvatarClick: () -> Unit,
    onMention: () -> Unit,
) {
    BubbleRowFrame(
        mine = message.mine,
        avatar = {
            val avatarModifier = if (message.userKey == null) {
                Modifier
            } else {
                Modifier.clip(CircleShape).combinedClickable(
                    role = Role.Button,
                    onClick = onAvatarClick,
                    onLongClickLabel = stringResource(R.string.dollars_mention, message.name),
                    onLongClick = onMention,
                )
            }
            Box(avatarModifier) {
                CircleAvatar(message.avatar, message.name, AvatarSize)
            }
        },
        top = RunGap,
    ) {
        MetaText(
            parts = listOfNotNull(message.name.takeUnless { message.mine }, relativeTimeText(message.timestamp * 1000)),
            style = ReaderTypography.meta,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 4.dp, start = 4.dp, end = 4.dp),
        )
        BubbleFrame(mine = message.mine) { ChatBody(message.body, onUserClick) }
    }
}
