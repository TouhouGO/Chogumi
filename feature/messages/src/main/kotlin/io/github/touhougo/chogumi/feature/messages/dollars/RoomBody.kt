package io.github.touhougo.chogumi.feature.messages.dollars

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.touhougo.chogumi.core.common.bbcode.BBCodeAst
import io.github.touhougo.chogumi.core.common.bbcode.BBCodeNode
import io.github.touhougo.chogumi.core.common.bbcode.BBCodeParser
import io.github.touhougo.chogumi.core.res.R
import io.github.touhougo.chogumi.core.ui.composables.PressArea
import io.github.touhougo.chogumi.feature.messages.chat.ChatBody

/** 只替换整条剧透的占位，部分遮罩仍由阅读器逐段处理。展开状态不进入摘要或引用。 */
@Composable
internal fun RoomBody(body: String, onUserClick: (String) -> Unit) {
    val ast = remember(body) {
        val parsed = BBCodeParser.parse(body)
        // 组件的提及只保存昵称。给聊天室正文补齐可见的 @，保留阅读器的用户链接。
        BBCodeAst(parsed.nodes.map { node ->
            if (node is BBCodeNode.User && (node.children.firstOrNull() as? BBCodeNode.Text)?.value?.startsWith('@') == false) {
                node.copy(children = listOf(BBCodeNode.Text("@")) + node.children)
            } else node
        })
    }
    val mask = ast.nodes.singleOrNull() as? BBCodeNode.Mask
    if (mask == null) {
        ChatBody(ast, onUserClick)
        return
    }
    // 外层懒列表按消息键保存这一行。相同正文的另一条发言也要独立折叠。
    var open by rememberSaveable { mutableStateOf(false) }
    val shape = MaterialTheme.shapes.medium
    PressArea(onClick = { open = !open }, role = Role.Button, shape = shape) {
        if (open) {
            ChatBody(remember(mask) { BBCodeAst(mask.children) }, onUserClick)
        } else {
            Row(
                Modifier.background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f), shape)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.visibility_off_24), null, Modifier.size(18.dp))
                Text(stringResource(R.string.dollars_spoiler_hidden), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
