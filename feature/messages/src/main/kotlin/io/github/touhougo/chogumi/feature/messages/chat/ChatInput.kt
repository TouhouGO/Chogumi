package io.github.touhougo.chogumi.feature.messages.chat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.touhougo.chogumi.core.reader.ComposerSmileys
import io.github.touhougo.chogumi.core.res.R
import io.github.touhougo.chogumi.core.ui.common.Gated
import io.github.touhougo.chogumi.core.ui.composables.FormTextField
import io.github.touhougo.chogumi.core.ui.theme.ChogumiDimens

/** 仅负责输入、表情、键盘和发送手势。主题、发言权限与提交结果各归所属页面。 */
@Composable
internal fun ChatInput(
    body: TextFieldState,
    hint: String,
    enabled: Boolean,
    send: Gated<() -> Unit>,
    sendEnabled: Boolean = true,
    maxLength: Int? = null,
    focus: FocusRequester = remember { FocusRequester() },
    hasAttachment: Boolean = false,
    attachment: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    header: (@Composable () -> Unit)? = null,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    var smileys by remember { mutableStateOf(false) }
    val over = maxLength != null && body.text.length > maxLength
    val smileyButton: @Composable () -> Unit = {
        IconButton(
            enabled = enabled,
            onClick = {
                if (smileys) {
                    focus.requestFocus()
                    keyboard?.show()
                } else {
                    keyboard?.hide()
                }
                smileys = !smileys
            },
        ) {
            Icon(
                painterResource(if (smileys) R.drawable.keyboard_24 else R.drawable.mood_24),
                stringResource(if (smileys) R.string.composer_keyboard else R.string.composer_smileys),
            )
        }
    }
    BackHandler(enabled = smileys) { smileys = false }
    Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = ChogumiDimens.ScreenPadding)) {
        Row(
            modifier = Modifier.padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = if (header == null) Alignment.CenterVertically else Alignment.Bottom,
        ) {
            val buttonAlignment = if (header == null) Modifier else Modifier.padding(bottom = 4.dp)
            if (attachment != null) Box(buttonAlignment) { attachment() }
            FormTextField(
                state = body,
                modifier = Modifier.weight(1f),
                inputModifier = Modifier.focusRequester(focus),
                shape = if (attachment == null) MaterialTheme.shapes.large else MaterialTheme.shapes.extraLarge,
                header = header,
                placeholder = hint,
                enabled = enabled,
                lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 5),
                isError = over,
                leadingIcon = if (attachment == null) smileyButton else null,
                trailingIcon = if (attachment == null) trailing else smileyButton,
            )
            // 在页面基色上合成禁用色，保留私信的原有明暗，隔开聊天室壁纸。
            val sendColors = IconButtonDefaults.filledIconButtonColors()
            FilledIconButton(
                onClick = send.action,
                modifier = buttonAlignment,
                colors = sendColors.copy(
                    disabledContainerColor = sendColors.disabledContainerColor.compositeOver(MaterialTheme.colorScheme.surface),
                ),
                enabled = enabled && sendEnabled && !over && (body.text.isNotBlank() || hasAttachment),
            ) {
                Icon(
                    painterResource(if (attachment == null) R.drawable.arrow_upward_24 else R.drawable.send_24),
                    stringResource(R.string.composer_send),
                )
            }
        }
        if (over) Text(stringResource(R.string.text_length_count, body.text.length, maxLength))
        ComposerSmileys(body, open = smileys, enabled = enabled, onKeyboardRising = { smileys = false })
    }
}
