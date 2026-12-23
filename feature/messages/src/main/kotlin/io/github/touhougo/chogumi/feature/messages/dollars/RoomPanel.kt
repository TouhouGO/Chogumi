package io.github.touhougo.chogumi.feature.messages.dollars

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.touhougo.chogumi.core.common.bbcode.copyTextOf
import io.github.touhougo.chogumi.core.data.repository.RoomNotes
import io.github.touhougo.chogumi.core.foundation.valueOrNull
import io.github.touhougo.chogumi.core.model.DollarsMessage
import io.github.touhougo.chogumi.core.ui.common.rememberTextCopier
import io.github.touhougo.chogumi.core.ui.composables.EmptyLine
import io.github.touhougo.chogumi.core.ui.composables.FormTextField
import io.github.touhougo.chogumi.core.ui.composables.SecretTextField
import io.github.touhougo.chogumi.core.ui.composables.PageModalSheet
import io.github.touhougo.chogumi.core.ui.composables.SheetTitleRow

@Composable
internal fun RoomPanel(
    panel: Panel,
    state: DollarsState,
    rows: List<DollarsMessage>,
    selected: DollarsMessage?,
    media: RoomMedia,
    snackbar: SnackbarHostState,
    event: (ChatEvent) -> Unit,
    open: (Panel?) -> Unit,
    onJump: (DollarsMessage) -> Unit,
    onMention: (DollarsMessage) -> Unit,
    onReply: (DollarsMessage) -> Unit,
) {
    val copy = rememberTextCopier()
    var query by remember(panel) { mutableStateOf("") }
    var filter by remember(panel) { mutableIntStateOf(when (panel) { Panel.Saved -> 2; Panel.Media -> 3; else -> 0 }) }
    val notes = state.notes
    fun edit(change: (RoomNotes) -> RoomNotes) = event(ChatEvent.Edit(change))
    fun dismiss() {
        if (panel == Panel.Consent && notes.enhanced == null) edit { it.copy(enhanced = false) }
        open(null)
    }
    PageModalSheet(onDismiss = ::dismiss, fullHeight = panel == Panel.Search, growsWithContent = true, snackbar = snackbar) {
        val title = when (panel) {
            Panel.Consent -> "连接 Re:Dollars"
            Panel.Authorize -> "组件独立授权"
            Panel.Options -> "聊天室设置"
            Panel.Attach -> "添加到消息"
            Panel.Blocked -> "已屏蔽用户"
            Panel.Actions -> selected?.name.orEmpty()
            else -> "查找消息"
        }
        SheetTitleRow(title = title)
        if (panel == Panel.Search || panel == Panel.Media || panel == Panel.Saved) {
            val history = state.history.valueOrNull() ?: return@PageModalSheet
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                FormTextField(value = query, onValueChange = { query = it }, modifier = Modifier.fillMaxWidth(),
                    placeholder = "搜索记录或发言人")
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("全部", "提及我", "收藏", "媒体").forEachIndexed { index, name ->
                        FilterChip(selected = filter == index, onClick = { filter = index }, label = { Text(name) })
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
                LazyColumn(Modifier.heightIn(max = 560.dp)) {
                    if (hits.isEmpty()) item { EmptyLine("已加载的消息中没有匹配结果") }
                    items(hits, key = { it.key }) { row ->
                        Column(Modifier.fillMaxWidth().clickable { onJump(row) }.padding(vertical = 12.dp)) {
                            Text(row.name, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                            Text(row.preview, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        HorizontalDivider()
                    }
                    if (state.connected && !history.oldestReached && rows.size < 2_000) {
                        item { TextButton(onClick = { event(ChatEvent.Older) }, enabled = !state.working) { Text("加载更早的消息") } }
                    }
                }
            }
            return@PageModalSheet
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (panel) {
                Panel.Consent -> {
                    Text("这里的发言对所有人公开，提交给 Bangumi 后也可能被第三方收录。")
                    Text("连接 rd.ry.mk 可同步历史、引用与回应。图片和语音由 up.ry.mk 公开托管。不会转交 Bangumi 登录凭据。")
                    Button(onClick = { edit { it.copy(enhanced = true) }; open(null) }) { Text("连接 Re:Dollars") }
                    TextButton(onClick = { edit { it.copy(enhanced = false) }; open(null) }) { Text("仅使用 Bangumi 原站") }
                }
                Panel.Authorize -> {
                    Text("输入 Re:Dollars 专用令牌以使用回应。只在本次聊天室中保留，授权身份必须匹配当前账号。请勿输入 Bangumi 令牌或 Cookie。")
                    SecretTextField(value = query, onValueChange = { query = it }, label = "Re:Dollars 令牌",
                        showLabel = "显示令牌", hideLabel = "隐藏令牌")
                    Button(enabled = query.isNotBlank() && !state.working, onClick = { event(ChatEvent.Login(query)); open(null) }) { Text("验证身份") }
                }
                Panel.Options -> {
                    Text(if (state.connected) "已连接 Re:Dollars" else "当前使用 Bangumi 原站")
                    TextButton(onClick = { open(Panel.Consent) }) { Text("服务与隐私") }
                    if (state.connected) {
                        TextButton(onClick = { if (state.authorized) event(ChatEvent.Logout) else open(Panel.Authorize) }) {
                            Text(if (state.authorized) "解除组件授权" else "授权回应功能")
                        }
                    }
                    HorizontalDivider()
                    Text("聊天室内提醒")
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("全部", "回复与提及", "静音").forEachIndexed { i, title ->
                            FilterChip(selected = notes.alerts == i, onClick = { edit { it.copy(alerts = i) } }, label = { Text(title) })
                        }
                    }
                    TextButton(onClick = { open(Panel.Saved) }) { Text("我的收藏") }
                    TextButton(onClick = { open(Panel.Media) }) { Text("图片与语音") }
                    TextButton(onClick = { open(Panel.Blocked) }) { Text("已屏蔽用户（${notes.blocked.size}）") }
                }
                Panel.Blocked -> {
                    if (notes.blocked.isEmpty()) EmptyLine("没有屏蔽的用户")
                    notes.blocked.forEach { id ->
                        val user = state.history.valueOrNull()?.messages?.firstOrNull { it.uid == id }
                        TextButton(onClick = { edit { it.copy(blocked = it.blocked - id) } }) { Text("解除屏蔽　${user?.name.orEmpty()} #$id") }
                    }
                }
                Panel.Attach -> {
                    Text("点发送才会把附件公开上传至 up.ry.mk。剧透标记仅遮住文字。")
                    TextButton(onClick = { open(null); media.choosePhoto() }, enabled = state.connected) { Text("选择图片") }
                    TextButton(onClick = { open(null); media.startVoice() }, enabled = state.connected) { Text("录制语音") }
                    TextButton(onClick = { edit { it.copy(masked = !it.masked) }; open(null) }) {
                        Text(if (notes.masked) "取消剧透标记" else "标记文字剧透")
                    }
                    if (!state.connected) TextButton(onClick = { open(Panel.Consent) }) { Text("连接组件以发送附件") }
                }
                Panel.Actions -> selected?.let { row ->
                    Text(row.preview, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val id = row.roomId
                    if (id != null && state.connected) {
                        Row(Modifier.horizontalScroll(rememberScrollState())) {
                            listOf("❤️", "👍", "😂", "✨", "👀", "😮").forEach { emoji ->
                                TextButton(onClick = {
                                    if (!state.authorized) open(Panel.Authorize)
                                    else { event(ChatEvent.Reaction(id, emoji)); open(null) }
                                }) { Text(emoji, style = MaterialTheme.typography.titleLarge) }
                            }
                        }
                        TextButton(onClick = { onReply(row) }) { Text("回复") }
                    }
                    if (row.uid > 0 && !row.mine) TextButton(onClick = { onMention(row) }) { Text("提及 ${row.name}") }
                    TextButton(onClick = { copy(copyTextOf(row.content)); open(null) }) { Text("复制文字") }
                    val saved = row.key in notes.saved
                    TextButton(onClick = {
                        edit { it.copy(saved = if (saved) it.saved - row.key else it.saved + row.key) }
                        open(null)
                    }) { Text(if (saved) "取消收藏" else "收藏") }
                    if (row.uid > 0 && !row.mine) TextButton(onClick = {
                        edit { it.copy(blocked = it.blocked + row.uid, reply = it.reply.takeUnless { _ -> row.roomId == it.reply }) }
                        open(null)
                    }) { Text("在聊天室屏蔽") }
                }
            }
        }
    }
}
