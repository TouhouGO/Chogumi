package io.github.touhougo.chogumi.feature.messages.dollars

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.touhougo.chogumi.core.data.repository.RoomNotes
import io.github.touhougo.chogumi.core.foundation.valueOrNull
import io.github.touhougo.chogumi.core.model.DollarsMessage
import io.github.touhougo.chogumi.core.res.R
import io.github.touhougo.chogumi.core.ui.composables.EmptyLine
import io.github.touhougo.chogumi.core.ui.composables.FormTextField
import io.github.touhougo.chogumi.core.ui.composables.SecretTextField
import io.github.touhougo.chogumi.core.ui.composables.SelectableChip
import io.github.touhougo.chogumi.core.ui.composables.PageModalSheet
import io.github.touhougo.chogumi.core.ui.composables.SheetTitleRow

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RoomPanel(
    root: Panel,
    state: DollarsState,
    rows: List<DollarsMessage>,
    snackbar: SnackbarHostState,
    event: (ChatEvent) -> Unit,
    open: (Panel?) -> Unit,
    onJump: (DollarsMessage) -> Unit,
) {
    var panel by remember(root) { mutableStateOf(root) }
    var closing by remember(root) { mutableStateOf(false) }
    var query by remember(panel) { mutableStateOf("") }
    var loginRequested by remember(panel) { mutableStateOf(false) }
    var oauth by remember(panel) { mutableStateOf(false) }
    var oauthFailed by remember(panel) { mutableStateOf(false) }
    val initialFilter = when (panel) {
        Panel.Search -> 0
        Panel.Saved -> 2
        Panel.Media -> 3
        else -> null
    }
    val notes = state.notes
    fun edit(change: (RoomNotes) -> RoomNotes) = event(ChatEvent.Edit(change))
    fun dismiss() {
        if (panel == Panel.Consent && notes.enhanced == null) edit { it.copy(enhanced = false) }
        open(null)
    }
    // 长列表保留半屏和展开两档。实测能放下全部结果时按内容收短，打字时固定搜索框的位置。
    val results = key(panel.name) { rememberLazyListState() }
    val scrollable by remember(results) {
        derivedStateOf { results.layoutInfo.totalItemsCount == 0 || results.canScrollBackward || results.canScrollForward }
    }
    val keyboardOpen = WindowInsets.isImeVisible
    val fullHeight = oauth || initialFilter != null && state.canSearch && (keyboardOpen || scrollable)
    // 仅本次面板发起的授权成功后自动收起。验证失败保留输入，已授权时仍能打开面板断开连接。
    val verified = loginRequested && state.authorized
    PageModalSheet(onDismiss = ::dismiss, fullHeight = fullHeight, growsWithContent = true, hideRequested = closing || verified, snackbar = snackbar) {
        val nested = root != panel
        fun back() { if (oauth) oauth = false else panel = root }
        BackHandler(enabled = nested || oauth) { back() }
        val title = when (panel) {
            Panel.Consent -> stringResource(if (nested) R.string.dollars_privacy else R.string.dollars_connect)
            Panel.Authorize -> stringResource(R.string.dollars_authorize)
            Panel.Options -> stringResource(R.string.dollars_settings)
            Panel.Blocked -> stringResource(R.string.dollars_blocked)
            else -> stringResource(R.string.dollars_search)
        }
        SheetTitleRow(title = {
            if (nested || oauth) {
                IconButton(onClick = ::back) { Icon(painterResource(R.drawable.arrow_back_24), stringResource(R.string.back)) }
            }
            Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }, trailing = {
            IconButton(onClick = { closing = true }) { Icon(painterResource(R.drawable.close_24), stringResource(R.string.close)) }
        })
        if (oauth) {
            RoomOAuth { token ->
                if (oauth && !closing) {
                    oauth = false
                    oauthFailed = token == null
                    if (token != null) {
                        loginRequested = true
                        event(ChatEvent.Login(token, oauth = true))
                    }
                }
            }
            return@PageModalSheet
        }
        if (initialFilter != null) {
            var filter by remember(panel) { mutableIntStateOf(initialFilter) }
            val history = state.history.valueOrNull() ?: return@PageModalSheet
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                FormTextField(value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(),
                    placeholder = stringResource(R.string.dollars_search_hint))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(stringResource(R.string.all), stringResource(R.string.dollars_mentions), stringResource(R.string.dollars_saved_filter), stringResource(R.string.dollars_media)).forEachIndexed { index, name ->
                        SelectableChip(selected = filter == index, onClick = { filter = index }, label = name)
                    }
                }
                val hits = rows.asReversed().filter {
                    val matches = when (filter) {
                        1 -> it.addressedTo(state.viewer, history)
                        2 -> it.key in notes.saved
                        3 -> it.media && !it.masked
                        else -> true
                    }
                    matches && (it.name.contains(query, true) || it.preview.contains(query, true) || !it.masked && it.content.contains(query, true))
                }
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = fullHeight),
                    state = results,
                    verticalArrangement = if (hits.isEmpty()) Arrangement.Center else Arrangement.Top,
                ) {
                    if (hits.isEmpty()) item { EmptyLine(stringResource(R.string.dollars_no_matches)) }
                    items(hits, key = { it.key }) { row ->
                        Column(Modifier.fillMaxWidth().clickable { onJump(row) }.padding(vertical = 12.dp)) {
                            Text(row.name, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                            Text(row.preview, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        HorizontalDivider()
                    }
                    if (state.connected && !history.oldestReached && rows.size < 2_000) {
                        item {
                            TextButton(onClick = { event(ChatEvent.Older) }, enabled = !state.working, modifier = Modifier.fillMaxWidth()) {
                                Text(stringResource(R.string.dollars_load_older))
                            }
                        }
                    }
                }
            }
            return@PageModalSheet
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (panel) {
                Panel.Search, Panel.Saved, Panel.Media -> Unit
                Panel.Consent -> {
                    Text(stringResource(R.string.dollars_public_notice))
                    Text(stringResource(R.string.dollars_service_notice))
                    Button(modifier = Modifier.fillMaxWidth(), onClick = { edit { it.copy(enhanced = true) }; closing = true }) { Text(stringResource(R.string.dollars_connect)) }
                    TextButton(modifier = Modifier.fillMaxWidth(), onClick = { edit { it.copy(enhanced = false) }; closing = true }) { Text(stringResource(R.string.dollars_basic)) }
                }
                Panel.Authorize -> if (state.authorized) {
                    Text(stringResource(R.string.dollars_authorized))
                    Button(onClick = { event(ChatEvent.Logout); if (nested) panel = root else closing = true }) {
                        Text(stringResource(R.string.dollars_disconnect))
                    }
                } else {
                    Text(stringResource(R.string.dollars_oauth_notice))
                    Button(modifier = Modifier.fillMaxWidth(), enabled = !state.working, onClick = {
                        oauthFailed = false
                        oauth = true
                    }) { Text(stringResource(R.string.dollars_oauth)) }
                    if (oauthFailed) Text(stringResource(R.string.dollars_oauth_failed), color = MaterialTheme.colorScheme.error)
                    Text(stringResource(R.string.dollars_token_hint))
                    SecretTextField(value = query, onValueChange = { query = it }, enabled = !state.working, label = stringResource(R.string.dollars_token),
                        showLabel = stringResource(R.string.dollars_show_token), hideLabel = stringResource(R.string.dollars_hide_token))
                    Button(
                        modifier = Modifier.fillMaxWidth(),
                        enabled = query.isNotBlank() && !state.working,
                        onClick = {
                            loginRequested = true
                            event(ChatEvent.Login(query))
                        },
                    ) { Text(stringResource(R.string.dollars_verify)) }
                }
                Panel.Options -> RoomSettings(state,
                    onAlert = { level -> edit { it.copy(alerts = level) } },
                    onShare = { share -> edit { it.copy(sharePresence = share) } },
                    open = { panel = it },
                )
                Panel.Blocked -> {
                    if (notes.blocked.isEmpty()) EmptyLine(stringResource(R.string.dollars_none_blocked))
                    notes.blocked.forEach { id ->
                        val user = state.history.valueOrNull()?.messages?.firstOrNull { it.uid == id }
                        TextButton(onClick = { edit { it.copy(blocked = it.blocked - id) } }) { Text(stringResource(R.string.dollars_unblock, user?.name.orEmpty(), id)) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun RoomRevision(
    row: DollarsMessage, state: DollarsState, snackbar: SnackbarHostState, event: (ChatEvent) -> Unit,
    covered: Boolean, authorize: () -> Unit,
) {
    var draft by rememberSaveable(row.key) { mutableStateOf(row.content) }
    if (covered) return
    val stale = row.roomId?.let { state.history.valueOrNull()?.resolve(it)?.key } != row.key
    fun close() = event(ChatEvent.BeginEdit(null))
    PageModalSheet(onDismiss = ::close, fullHeight = false, growsWithContent = true, snackbar = snackbar) {
        SheetTitleRow(title = {
            Text(stringResource(R.string.dollars_edit_title), style = MaterialTheme.typography.titleLarge)
        }, trailing = {
            IconButton(onClick = ::close) { Icon(painterResource(R.drawable.close_24), stringResource(R.string.close)) }
        })
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.dollars_edit_detail))
            FormTextField(value = draft, onValueChange = { draft = it }, modifier = Modifier.fillMaxWidth(),
                enabled = !state.working, minLines = 3)
            when {
                stale -> Text(stringResource(R.string.dollars_edit_stale), color = MaterialTheme.colorScheme.error)
                !state.authorized -> Button(onClick = authorize) { Text(stringResource(R.string.dollars_authorize)) }
                else -> Button(
                    enabled = !state.working && state.connected && draft.isNotBlank() && draft.trim() != row.content,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        val quote = DollarsMessage.quotedId(row.body)?.let { "[quote=$it][/quote]" }.orEmpty()
                        event(ChatEvent.Revise(row, quote + draft.trim()))
                    },
                ) { Text(stringResource(R.string.save)) }
            }
        }
    }
}
