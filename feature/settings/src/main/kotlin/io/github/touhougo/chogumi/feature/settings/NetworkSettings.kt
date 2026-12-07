package io.github.touhougo.chogumi.feature.settings

import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.touhougo.chogumi.core.common.notice.FailureNotices
import io.github.touhougo.chogumi.core.foundation.displayZone
import io.github.touhougo.chogumi.core.model.WebSessionStatus
import io.github.touhougo.chogumi.core.netroute.AuthCheckResult
import io.github.touhougo.chogumi.core.netroute.CheckSite
import io.github.touhougo.chogumi.core.netroute.DiagnosisAction
import io.github.touhougo.chogumi.core.netroute.DiagnosisTone
import io.github.touhougo.chogumi.core.netroute.DiagnosisVerdict
import io.github.touhougo.chogumi.core.netroute.DiagnosticReportLabels
import io.github.touhougo.chogumi.core.netroute.LOCAL_NETWORK_PERMISSION
import io.github.touhougo.chogumi.core.netroute.NetworkDiagnosis
import io.github.touhougo.chogumi.core.netroute.NetworkFailureReason
import io.github.touhougo.chogumi.core.netroute.ProxyType
import io.github.touhougo.chogumi.core.netroute.RouteMode
import io.github.touhougo.chogumi.core.netroute.SiteProbeResult
import io.github.touhougo.chogumi.core.netroute.TokenCheckStatus
import io.github.touhougo.chogumi.core.netroute.formatDiagnosticReport
import io.github.touhougo.chogumi.core.res.R
import io.github.touhougo.chogumi.core.ui.common.navigation.SettingsSection
import io.github.touhougo.chogumi.core.ui.common.rememberTextCopier
import io.github.touhougo.chogumi.core.ui.composables.ConfirmDialog
import io.github.touhougo.chogumi.core.ui.composables.FormTextField
import io.github.touhougo.chogumi.core.ui.composables.MetaText
import io.github.touhougo.chogumi.core.ui.composables.SegmentedItem
import io.github.touhougo.chogumi.core.ui.composables.SkeletonStandIn
import io.github.touhougo.chogumi.core.ui.composables.SkeletonText
import io.github.touhougo.chogumi.core.ui.composables.SkeletonTextDigits
import io.github.touhougo.chogumi.core.ui.composables.SkeletonTextSample
import io.github.touhougo.chogumi.core.ui.composables.TextPill
import io.github.touhougo.chogumi.core.ui.composables.rememberTextLinesHeight
import io.github.touhougo.chogumi.core.ui.theme.raisedContainer
import java.time.ZoneId
import org.koin.compose.viewmodel.koinViewModel

/**
 * 「网络」分类页，三块分开：直连（设备支持时；打开前先确认实验性功能，关掉不问）、代理（打开后才有类型、地址、端口与「连接」）、
 * 连接诊断（按现在的线路测 bgm.tv 四个站点与登录态，测完后给出归因结论、按需直连入口与脱敏报告复制）。直连与代理互斥，
 * 打开一个另一个就关掉（开关在同一屏上翻过去，不另外提示）；两个都关是系统网络。
 */
@Composable
internal fun NetworkSettingsScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val viewModel: NetworkSettingsViewModel = koinViewModel()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = LocalActivity.current
    val appVersion = remember(context) { versionSummaryOf(context) }
    val zone = displayZone()
    // 这一页里拒绝过局域网权限：系统不再弹框时（拒绝过两次），再点「连接」只剩系统设置里本应用的那一页
    var deniedOnce by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            viewModel.onProxyConnect()
        } else {
            deniedOnce = true
            viewModel.onLocalNetworkDenied()
        }
    }
    val connect = {
        when {
            !viewModel.localNetworkMissing() -> viewModel.onProxyConnect()
            deniedOnce && activity?.shouldShowRequestPermissionRationale(LOCAL_NETWORK_PERMISSION) == false -> openAppDetails(context)
            else -> permission.launch(LOCAL_NETWORK_PERMISSION)
        }
    }
    NetworkSettingsContent(
        state = uiState,
        actions = viewModel,
        failures = viewModel.failures,
        appVersion = appVersion,
        zone = zone,
        onBack = onBack,
        onConnect = connect,
        modifier = modifier,
    )
}

/** 系统设置里本应用的那一页（权限在那里打开）。 */
private fun openAppDetails(context: Context) {
    context.startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
}

/** 「网络」分类页的无状态内容层。 */
@Composable
internal fun NetworkSettingsContent(
    state: NetworkSettingsUiState,
    actions: NetworkSettingsActions,
    failures: FailureNotices,
    /** 安装包版本名与版本号（如 `0.3.4 (304)`），写入脱敏诊断报告。 */
    appVersion: String,
    /** 脱敏报告里时间的显示时区（本机时区）。 */
    zone: ZoneId,
    onBack: () -> Unit,
    /** 点「连接」：页面先看要不要局域网权限，再交给 [NetworkSettingsActions.onProxyConnect]。 */
    onConnect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    // 留在懒列表之上：按轮次序号加完成时刻记住已完成复制的那一轮，滚走再滚回不丢，进程重建后重跑的新轮次也不撞键
    var copiedRoundKey by rememberSaveable { mutableStateOf<String?>(null) }
    val copyText = rememberTextCopier()
    val resources = LocalResources.current
    SettingsListPage(
        title = stringResource(SettingsSection.NETWORK.title),
        failures = failures,
        onBack = onBack,
        modifier = modifier,
    ) {
        settingsGroups(
            listOfNotNull(
                if (state.directSupported) {
                    SettingsGroup(
                        key = "direct",
                        title = null,
                        rows = listOf<SettingsRow>(
                            { index, count ->
                                SwitchRow(
                                    index = index,
                                    count = count,
                                    title = stringResource(R.string.network_direct),
                                    checked = state.mode == RouteMode.DIRECT,
                                    onCheckedChange = { on -> if (on) confirming = true else actions.onDirectChange(false) },
                                    switchTag = DirectSwitchTag,
                                    details = { Text(stringResource(R.string.network_direct_details)) },
                                )
                            },
                        ),
                    )
                } else {
                    null
                },
                SettingsGroup(key = "proxy", title = null, rows = proxyRows(state, actions, onConnect)),
                SettingsGroup(
                    key = "check",
                    title = null,
                    rows = diagnosticRows(
                        state = state,
                        actions = actions,
                        copiedRoundKey = copiedRoundKey,
                        onEnableDirect = { confirming = true },
                        onCopyReport = { completed ->
                            copyText(buildDiagnosticReport(resources, appVersion, zone, completed))
                            copiedRoundKey = completed.copyKey
                        },
                    ),
                ),
            ),
        )
    }
    if (confirming) {
        ConfirmDialog(
            target = Unit,
            confirmLabel = stringResource(R.string.network_direct_confirm),
            onConfirm = { actions.onDirectChange(true) },
            onDismiss = { confirming = false },
            title = stringResource(R.string.network_direct_confirm_title),
            text = stringResource(R.string.network_direct_confirm_text),
        )
    }
}

/** 代理那一块：开关；打开时下面是类型、地址与端口、状态行与「连接」。 */
private fun proxyRows(state: NetworkSettingsUiState, actions: NetworkSettingsActions, onConnect: () -> Unit): List<SettingsRow> {
    val switch: SettingsRow = { index, count ->
        SwitchRow(
            index = index,
            count = count,
            title = stringResource(R.string.network_proxy),
            checked = state.mode == RouteMode.PROXY,
            onCheckedChange = actions::onProxyChange,
            switchTag = ProxySwitchTag,
            details = { Text(stringResource(R.string.network_proxy_details)) },
        )
    }
    if (state.mode != RouteMode.PROXY) return listOf(switch)
    return listOf(
        switch,
        { index, count ->
            ChoiceRow(
                index = index,
                count = count,
                title = stringResource(R.string.network_proxy_type),
                options = ProxyType.entries,
                selected = state.draft.type,
                label = { stringResource(if (it == ProxyType.HTTP) R.string.network_proxy_type_http else R.string.network_proxy_type_socks5) },
                onSelect = actions::onProxyType,
            )
        },
        { index, count -> ProxyFieldsRow(index, count, state, actions, onConnect) },
        { index, count -> ProxyConnectRow(index, count, state, onConnect) },
    )
}

/** 连接诊断分段列表：标题与按钮 → 四站 2×2 格 → 登录态核对 → 诊断结论与操作（本轮完成后出现）。 */
private fun diagnosticRows(
    state: NetworkSettingsUiState,
    actions: NetworkSettingsActions,
    copiedRoundKey: String?,
    onEnableDirect: () -> Unit,
    onCopyReport: (DiagnosticState.Completed) -> Unit,
): List<SettingsRow> = buildList {
    add { index, count -> CheckHeaderRow(index, count, state, actions) }
    add { index, count -> CheckTilesRow(index, count, state.diagnostic) }
    add { index, count -> CheckAuthRow(index, count, state) }
    val completed = state.diagnostic as? DiagnosticState.Completed
    if (completed != null) {
        add { index, count ->
            CheckVerdictRow(
                index = index,
                count = count,
                completed = completed,
                directSupported = state.directSupported,
                copied = copiedRoundKey == completed.copyKey,
                onEnableDirect = onEnableDirect,
                onCopyReport = { onCopyReport(completed) },
            )
        }
    }
}

private val DiagnosticState.Completed.copyKey: String get() = "$roundId:$checkedAtMillis"

/** 地址与端口并排：地址只收主机，端口只收数字（过滤在 ViewModel，规则在 core:netroute）。 */
@Composable
private fun ProxyFieldsRow(index: Int, count: Int, state: NetworkSettingsUiState, actions: NetworkSettingsActions, onConnect: () -> Unit) {
    val failed = state.connecting == ProxyConnecting.FAILED
    SegmentedItem(index = index, count = count, onClick = null, modifier = Modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            FormTextField(
                value = state.draft.host,
                onValueChange = actions::onProxyHost,
                label = stringResource(R.string.network_proxy_host),
                placeholder = "127.0.0.1",
                isError = failed,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next, autoCorrectEnabled = false),
                modifier = Modifier.weight(1f),
            )
            FormTextField(
                value = state.draft.port,
                onValueChange = actions::onProxyPort,
                label = stringResource(R.string.network_proxy_port),
                placeholder = "1080",
                isError = failed,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (state.canConnect) onConnect() }),
                modifier = Modifier.width(PortFieldWidth),
            )
        }
    }
}

/** 状态行与「连接」：在连、点不了（没填好、或就是正在用的那一组）时按钮不可点。 */
@Composable
private fun ProxyConnectRow(index: Int, count: Int, state: NetworkSettingsUiState, onConnect: () -> Unit) {
    val status = state.proxyStatus
    SegmentedItem(
        index = index,
        count = count,
        onClick = null,
        modifier = Modifier.fillMaxWidth(),
        trailingContent = {
            Button(onClick = onConnect, enabled = state.canConnect) { Text(stringResource(R.string.network_proxy_connect)) }
        },
    ) {
        Text(
            stringResource(
                when (status) {
                    ProxyStatus.CONNECTING -> R.string.network_proxy_connecting
                    ProxyStatus.UNREACHABLE -> R.string.network_proxy_unreachable
                    ProxyStatus.NO_LOCAL_NETWORK -> R.string.network_proxy_no_local_network
                    ProxyStatus.CONNECTED -> R.string.network_proxy_connected
                    ProxyStatus.CHANGED -> R.string.network_proxy_changed
                    ProxyStatus.FILL_IN -> R.string.network_proxy_fill
                },
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = when (status) {
                ProxyStatus.UNREACHABLE, ProxyStatus.NO_LOCAL_NETWORK -> MaterialTheme.colorScheme.error
                ProxyStatus.CONNECTED -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}

/** 「连接诊断」的标题行：说明用的是哪条线路，尾部是开始诊断 / 诊断中… / 再测一次（测着的时候不可点）。 */
@Composable
private fun CheckHeaderRow(index: Int, count: Int, state: NetworkSettingsUiState, actions: NetworkSettingsActions) {
    val route = stringResource(state.mode.labelRes)
    val buttonLabel = when (state.diagnostic) {
        DiagnosticState.Idle -> R.string.network_check_start
        is DiagnosticState.Running -> R.string.network_check_running
        is DiagnosticState.Completed -> R.string.network_check_again
    }
    SegmentedItem(
        index = index,
        count = count,
        onClick = null,
        modifier = Modifier.fillMaxWidth().testTag(DiagnosticHeaderRowTag),
        trailingContent = {
            FilledTonalButton(
                onClick = actions::onCheck,
                enabled = !state.checking,
                modifier = Modifier.testTag(DiagnosticRunButtonTag),
            ) {
                Text(stringResource(buttonLabel), maxLines = 1, softWrap = false)
            }
        },
        details = { Text(stringResource(R.string.network_check_details, route)) },
    ) { Text(stringResource(R.string.network_check)) }
}

/** 四个站点两两一排（格数属于内容：应用连的就是这四个主机），结果在原位填上，测着时是与结果同高的占位。 */
@Composable
private fun CheckTilesRow(index: Int, count: Int, diagnostic: DiagnosticState) {
    SegmentedItem(index = index, count = count, onClick = null, modifier = Modifier.fillMaxWidth().testTag(DiagnosticTilesRowTag)) {
        Column(verticalArrangement = Arrangement.spacedBy(TileGap), modifier = Modifier.fillMaxWidth()) {
            listOf(CheckSite.WEB to CheckSite.API, CheckSite.NEXT to CheckSite.IMAGES).forEach { (left, right) ->
                Row(horizontalArrangement = Arrangement.spacedBy(TileGap), modifier = Modifier.fillMaxWidth()) {
                    CheckTile(left, diagnostic.siteStateOf(left), Modifier.weight(1f))
                    CheckTile(right, diagnostic.siteStateOf(right), Modifier.weight(1f))
                }
            }
        }
    }
}

private fun DiagnosticState.siteStateOf(site: CheckSite): DiagnosticSiteState? = when (this) {
    DiagnosticState.Idle -> null
    is DiagnosticState.Running -> sites[site]
    is DiagnosticState.Completed -> sites[site]?.let { DiagnosticSiteState.Done(it) }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CheckTile(site: CheckSite, state: DiagnosticSiteState?, modifier: Modifier = Modifier) {
    val result = (state as? DiagnosticSiteState.Done)?.result
    val borderColor = when (result) {
        is SiteProbeResult.ServerError, is SiteProbeResult.NetworkFailed -> MaterialTheme.colorScheme.error.copy(alpha = 0.32f)
        is SiteProbeResult.Blocked -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f)
        else -> null
    }
    val shape = MaterialTheme.shapes.medium
    val numberStyle = MaterialTheme.typography.titleLargeEmphasized
    val statusStyle = MaterialTheme.typography.titleMediumEmphasized
    val valueSlotMinHeight = rememberTextLinesHeight(numberStyle, lines = 1, sample = SkeletonTextSample)
    Column(
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = modifier
            .testTag(diagnosticSiteTileTag(site))
            .background(MaterialTheme.colorScheme.raisedContainer, shape)
            .then(if (borderColor != null) Modifier.border(1.dp, borderColor, shape) else Modifier)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = stringResource(site.labelRes),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            when (result) {
                is SiteProbeResult.Ok -> TextPill(
                    text = result.statusCode.toString(),
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                is SiteProbeResult.ServerError -> TextPill(
                    text = stringResource(R.string.network_check_http_code, result.statusCode),
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                )
                is SiteProbeResult.Blocked -> TextPill(
                    text = stringResource(R.string.network_check_http_code, result.statusCode),
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                )
                is SiteProbeResult.NetworkFailed -> TextPill(
                    text = stringResource(R.string.network_check_failed_pill),
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                )
                null -> Unit
            }
        }
        Box(
            modifier = Modifier.fillMaxWidth().heightIn(min = valueSlotMinHeight),
            contentAlignment = Alignment.CenterStart,
        ) {
            when (state) {
                null -> Text(
                    text = stringResource(R.string.network_check_untested),
                    style = numberStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
                DiagnosticSiteState.Pending -> SkeletonText(
                    style = numberStyle,
                    sample = SkeletonTextDigits,
                    widthFraction = 0.55f,
                )
                is DiagnosticSiteState.Done -> when (val probe = state.result) {
                    is SiteProbeResult.Ok -> Text(
                        text = stringResource(R.string.network_check_millis, probe.millis),
                        style = numberStyle,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    is SiteProbeResult.ServerError -> Text(
                        text = stringResource(R.string.network_check_server_error),
                        style = statusStyle,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    is SiteProbeResult.Blocked -> Text(
                        text = stringResource(if (probe.statusCode == 429) R.string.network_check_rate_limited else R.string.network_check_access_blocked),
                        style = statusStyle,
                        color = MaterialTheme.colorScheme.tertiary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    is SiteProbeResult.NetworkFailed -> Text(
                        text = stringResource(probe.reason.labelRes),
                        style = statusStyle,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        val footerMillis = when (result) {
            is SiteProbeResult.ServerError -> result.millis
            is SiteProbeResult.Blocked -> result.millis
            else -> null
        }
        if (footerMillis != null) {
            MetaText(
                parts = listOf(site.host, stringResource(R.string.network_check_millis, footerMillis)),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                shrinkPart = 0,
            )
        } else {
            Text(
                text = site.host,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 登录态核对行：展示本机凭据 / 线上 `/v0/me` 核对结果与网页会话状态。 */
@Composable
private fun CheckAuthRow(index: Int, count: Int, state: NetworkSettingsUiState) {
    val resources = LocalResources.current
    val waitingAuth = state.diagnostic is DiagnosticState.Running && state.diagnostic.auth == null
    val shownAuth = when (val diagnostic = state.diagnostic) {
        is DiagnosticState.Completed -> diagnostic.auth
        is DiagnosticState.Running -> diagnostic.auth
        DiagnosticState.Idle -> state.localAuth
    }
    SegmentedItem(
        index = index,
        count = count,
        onClick = null,
        modifier = Modifier.fillMaxWidth().testTag(DiagnosticAuthRowTag),
        details = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
            ) {
                when {
                    waitingAuth -> {
                        Text(stringResource(R.string.network_check_auth_checking))
                        AuthChipSkeleton()
                    }
                    shownAuth == null -> {
                        SkeletonText(style = MaterialTheme.typography.bodyMedium, widthFraction = 0.72f)
                        AuthChipSkeleton()
                    }
                    else -> {
                        Text(authSubtitle(resources, shownAuth))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(ChipGap),
                            verticalArrangement = Arrangement.spacedBy(ChipGap),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            authChipsFor(resources, shownAuth).forEach { chip ->
                                AuthStatusChip(label = chip.label, icon = chip.icon, tone = chip.tone)
                            }
                        }
                    }
                }
            }
        },
    ) { Text(stringResource(R.string.network_check_auth_title)) }
}

private enum class AuthChipTone { OK, WARNING, ERROR, NEUTRAL }

private data class AuthChipSpec(
    val label: String,
    @param:DrawableRes val icon: Int,
    val tone: AuthChipTone,
)

@Composable
private fun AuthChipSkeleton() {
    SkeletonStandIn(shape = MaterialTheme.shapes.small) {
        AuthStatusChip(
            label = stringResource(R.string.network_check_auth_chip_token_valid),
            icon = R.drawable.check_24,
            tone = AuthChipTone.NEUTRAL,
        )
    }
}

@Composable
private fun AuthStatusChip(label: String, @DrawableRes icon: Int, tone: AuthChipTone, modifier: Modifier = Modifier) {
    val (container, content) = when (tone) {
        AuthChipTone.OK -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        AuthChipTone.WARNING -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        AuthChipTone.ERROR -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        AuthChipTone.NEUTRAL -> MaterialTheme.colorScheme.raisedContainer to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        color = container,
        contentColor = content,
        shape = MaterialTheme.shapes.small,
        modifier = modifier,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = content,
                modifier = Modifier.size(AuthChipIconSize),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 诊断结论行（仅在本轮完成后显示）：色调容器、图标、结论与白话说明、按需「打开直连」与「复制诊断结果」。 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CheckVerdictRow(
    index: Int,
    count: Int,
    completed: DiagnosticState.Completed,
    directSupported: Boolean,
    copied: Boolean,
    onEnableDirect: () -> Unit,
    onCopyReport: () -> Unit,
) {
    val resources = LocalResources.current
    val diagnosis = completed.diagnosis
    val (containerColor, contentColor) = when (diagnosis.tone) {
        DiagnosisTone.OK -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        DiagnosisTone.WARNING -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        DiagnosisTone.ERROR -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
    }
    SegmentedItem(
        index = index,
        count = count,
        onClick = null,
        containerColor = containerColor,
        modifier = Modifier.fillMaxWidth().testTag(DiagnosticVerdictRowTag),
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(
                        painter = painterResource(diagnosis.verdict.iconRes),
                        contentDescription = null,
                        tint = contentColor,
                        modifier = Modifier.padding(top = 2.dp).size(VerdictIconSize),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                        Text(
                            text = verdictTitle(resources, diagnosis),
                            style = MaterialTheme.typography.titleSmallEmphasized,
                            color = contentColor,
                        )
                        Text(
                            text = verdictBody(resources, diagnosis, completed.auth, directSupported),
                            style = MaterialTheme.typography.bodyMedium,
                            color = contentColor,
                        )
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (diagnosis.primaryAction == DiagnosisAction.ENABLE_DIRECT) {
                        Button(
                            onClick = onEnableDirect,
                            colors = verdictPrimaryButtonColors(diagnosis.tone),
                            modifier = Modifier.testTag(DiagnosticEnableDirectButtonTag),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.bolt_24),
                                contentDescription = null,
                                modifier = Modifier.size(ButtonDefaults.IconSize),
                            )
                            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                            Text(stringResource(R.string.network_check_action_enable_direct))
                        }
                    }
                    OutlinedButton(
                        onClick = onCopyReport,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = contentColor),
                        border = BorderStroke(1.dp, contentColor.copy(alpha = 0.36f)),
                        modifier = Modifier.testTag(DiagnosticCopyButtonTag),
                    ) {
                        Icon(
                            painter = painterResource(if (copied) R.drawable.check_24 else R.drawable.content_copy_24),
                            contentDescription = null,
                            modifier = Modifier.size(ButtonDefaults.IconSize),
                        )
                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                        Text(stringResource(if (copied) R.string.network_check_copied else R.string.network_check_copy_report))
                    }
                }
            }
        }
    }
}

@Composable
private fun verdictPrimaryButtonColors(tone: DiagnosisTone): ButtonColors = when (tone) {
    DiagnosisTone.ERROR -> ButtonDefaults.buttonColors(
        containerColor = MaterialTheme.colorScheme.error,
        contentColor = MaterialTheme.colorScheme.onError,
    )
    DiagnosisTone.WARNING -> ButtonDefaults.buttonColors(
        containerColor = MaterialTheme.colorScheme.tertiary,
        contentColor = MaterialTheme.colorScheme.onTertiary,
    )
    DiagnosisTone.OK -> ButtonDefaults.buttonColors()
}

/** 生成可复制的脱敏诊断报告：所有标签与页面共享同一组资源映射。 */
internal fun buildDiagnosticReport(
    resources: Resources,
    appVersion: String,
    zone: ZoneId,
    completed: DiagnosticState.Completed,
): String = formatDiagnosticReport(
    appVersion = appVersion,
    checkedAtMillis = completed.checkedAtMillis,
    zone = zone,
    results = completed.sites,
    auth = completed.auth,
    diagnosis = completed.diagnosis,
    labels = DiagnosticReportLabels(
        header = resources.getString(R.string.network_check_report_header),
        versionLabel = resources.getString(R.string.network_check_report_version),
        timeLabel = resources.getString(R.string.network_check_report_time),
        routeLabel = resources.getString(R.string.network_check_report_route),
        verdictLabel = resources.getString(R.string.network_check_report_verdict),
        sitesSectionHeader = resources.getString(R.string.network_check_report_sites),
        authSectionHeader = resources.getString(R.string.network_check_report_auth),
        tokenLabel = resources.getString(R.string.network_check_report_token),
        webSessionLabel = resources.getString(R.string.network_check_report_web_session),
        fieldSeparator = resources.getString(R.string.network_check_report_field_sep),
        routeName = { resources.getString(it.labelRes) },
        verdictTitle = { verdictTitle(resources, it) },
        siteName = { resources.getString(it.labelRes) },
        siteOkStatus = resources.getString(R.string.network_check_report_site_ok),
        siteServerErrorStatus = resources.getString(R.string.network_check_server_error),
        siteBlockedStatus = resources.getString(R.string.network_check_report_site_blocked),
        siteUntestedStatus = resources.getString(R.string.network_check_report_site_untested),
        failureReasonName = { resources.getString(it.labelRes) },
        authTokenSummary = { reportAuthTokenSummary(resources, it) },
        webSessionSummary = { reportWebSessionSummary(resources, it) },
    ),
)

@get:StringRes
private val RouteMode.labelRes: Int
    get() = when (this) {
        RouteMode.SYSTEM -> R.string.network_route_system
        RouteMode.DIRECT -> R.string.network_direct
        RouteMode.PROXY -> R.string.network_proxy
    }

@get:StringRes
private val CheckSite.labelRes: Int
    get() = when (this) {
        CheckSite.WEB -> R.string.network_check_web
        CheckSite.API -> R.string.network_check_api
        CheckSite.NEXT -> R.string.network_check_next
        CheckSite.IMAGES -> R.string.network_check_images
    }

@get:StringRes
private val CheckSite.impactRes: Int
    get() = when (this) {
        CheckSite.WEB -> R.string.network_check_impact_web
        CheckSite.API -> R.string.network_check_impact_api
        CheckSite.NEXT -> R.string.network_check_impact_next
        CheckSite.IMAGES -> R.string.network_check_impact_images
    }

@get:StringRes
private val NetworkFailureReason.labelRes: Int
    get() = when (this) {
        NetworkFailureReason.DNS_FAILED -> R.string.network_check_fail_dns
        NetworkFailureReason.TLS_FAILED -> R.string.network_check_fail_tls
        NetworkFailureReason.TIMEOUT -> R.string.network_check_fail_timeout
        NetworkFailureReason.PROXY_UNAVAILABLE -> R.string.network_check_fail_proxy
        NetworkFailureReason.DIRECT_UNAVAILABLE -> R.string.network_check_fail_direct
        NetworkFailureReason.CONNECTION_FAILED -> R.string.network_check_unreachable
    }

@get:DrawableRes
private val DiagnosisVerdict.iconRes: Int
    get() = when (this) {
        DiagnosisVerdict.ALL_OK -> R.drawable.check_circle_24
        DiagnosisVerdict.AUTH_EXPIRED -> R.drawable.key_24
        DiagnosisVerdict.AUTH_CHECK_FAILED -> R.drawable.warning_24
        DiagnosisVerdict.PARTIAL_SERVER_ERROR -> R.drawable.warning_24
        DiagnosisVerdict.SERVER_OUTAGE -> R.drawable.cloud_off_24
        DiagnosisVerdict.BLOCKED_OR_RATE_LIMITED -> R.drawable.shield_24
        DiagnosisVerdict.NETWORK_BLOCKED -> R.drawable.wifi_off_24
    }

@StringRes
private fun skipReasonRes(apiResult: SiteProbeResult): Int = when (apiResult) {
    is SiteProbeResult.ServerError -> R.string.network_check_auth_skip_server
    is SiteProbeResult.Blocked -> R.string.network_check_auth_skip_blocked
    is SiteProbeResult.NetworkFailed, is SiteProbeResult.Ok -> R.string.network_check_auth_skip_unreachable
}

private fun authSubtitle(resources: Resources, auth: AuthCheckResult): String = when (auth) {
    AuthCheckResult.Guest -> resources.getString(R.string.network_check_auth_guest_sub)
    AuthCheckResult.StorageError -> resources.getString(R.string.network_check_auth_storage_error_sub)
    is AuthCheckResult.LoggedIn -> when (val token = auth.token) {
        TokenCheckStatus.LocalPresent -> resources.getString(
            if (auth.webSession == WebSessionStatus.UNREADABLE) {
                R.string.network_check_auth_local_web_unreadable_sub
            } else {
                R.string.network_check_auth_local_sub
            },
        )
        is TokenCheckStatus.Skipped -> resources.getString(
            R.string.network_check_auth_skipped_sub,
            resources.getString(skipReasonRes(token.apiResult)),
        )
        is TokenCheckStatus.Expired -> resources.getString(R.string.network_check_auth_expired_sub, token.statusCode)
        is TokenCheckStatus.Error -> if (token.statusCode != null) {
            resources.getString(R.string.network_check_auth_error_http_sub, token.statusCode)
        } else {
            resources.getString(R.string.network_check_auth_error_net_sub)
        }
        is TokenCheckStatus.Valid -> resources.getString(
            when (auth.webSession) {
                WebSessionStatus.READY -> R.string.network_check_auth_valid_ready_sub
                WebSessionStatus.ABSENT -> R.string.network_check_auth_valid_no_web_sub
                WebSessionStatus.UNREADABLE -> R.string.network_check_auth_valid_web_unreadable_sub
            },
        )
    }
}

private fun authChipsFor(resources: Resources, auth: AuthCheckResult): List<AuthChipSpec> = when (auth) {
    AuthCheckResult.Guest -> listOf(
        AuthChipSpec(
            label = resources.getString(R.string.network_check_auth_chip_guest),
            icon = R.drawable.info_24,
            tone = AuthChipTone.NEUTRAL,
        ),
    )
    AuthCheckResult.StorageError -> listOf(
        AuthChipSpec(
            label = resources.getString(R.string.network_check_auth_chip_storage_error),
            icon = R.drawable.error_24,
            tone = AuthChipTone.ERROR,
        ),
    )
    is AuthCheckResult.LoggedIn -> {
        val tokenChip = when (val token = auth.token) {
            TokenCheckStatus.LocalPresent -> AuthChipSpec(
                label = resources.getString(R.string.network_check_auth_chip_token_local),
                icon = R.drawable.info_24,
                tone = AuthChipTone.NEUTRAL,
            )
            is TokenCheckStatus.Valid -> AuthChipSpec(
                label = resources.getString(R.string.network_check_auth_chip_token_valid),
                icon = R.drawable.check_24,
                tone = AuthChipTone.OK,
            )
            is TokenCheckStatus.Expired -> AuthChipSpec(
                label = resources.getString(R.string.network_check_auth_chip_token_expired, token.statusCode),
                icon = R.drawable.error_24,
                tone = AuthChipTone.ERROR,
            )
            is TokenCheckStatus.Skipped -> AuthChipSpec(
                label = resources.getString(R.string.network_check_auth_chip_token_skipped),
                icon = R.drawable.info_24,
                tone = AuthChipTone.NEUTRAL,
            )
            is TokenCheckStatus.Error -> AuthChipSpec(
                label = resources.getString(R.string.network_check_auth_chip_token_error),
                icon = R.drawable.error_24,
                tone = AuthChipTone.WARNING,
            )
        }
        val checkedOnline = auth.token is TokenCheckStatus.Valid || auth.token is TokenCheckStatus.Expired
        val webChip = when (auth.webSession) {
            WebSessionStatus.READY -> if (auth.token is TokenCheckStatus.Valid) {
                AuthChipSpec(
                    label = resources.getString(R.string.network_check_auth_chip_web_ready),
                    icon = R.drawable.check_24,
                    tone = AuthChipTone.OK,
                )
            } else {
                AuthChipSpec(
                    label = resources.getString(R.string.network_check_auth_chip_web_saved),
                    icon = R.drawable.check_24,
                    tone = AuthChipTone.NEUTRAL,
                )
            }
            WebSessionStatus.ABSENT -> AuthChipSpec(
                label = resources.getString(R.string.network_check_auth_chip_web_absent),
                icon = R.drawable.info_24,
                tone = if (checkedOnline) AuthChipTone.WARNING else AuthChipTone.NEUTRAL,
            )
            WebSessionStatus.UNREADABLE -> AuthChipSpec(
                label = resources.getString(R.string.network_check_auth_chip_web_unreadable),
                icon = R.drawable.error_24,
                tone = AuthChipTone.WARNING,
            )
        }
        listOf(tokenChip, webChip)
    }
}

private fun verdictTitle(resources: Resources, diagnosis: NetworkDiagnosis): String = when (diagnosis.verdict) {
    DiagnosisVerdict.ALL_OK -> resources.getString(R.string.network_check_verdict_all_ok_title)
    DiagnosisVerdict.AUTH_EXPIRED -> resources.getString(R.string.network_check_verdict_auth_expired_title)
    DiagnosisVerdict.AUTH_CHECK_FAILED -> resources.getString(R.string.network_check_verdict_auth_failed_title)
    DiagnosisVerdict.PARTIAL_SERVER_ERROR -> {
        val site = diagnosis.affectedSites.firstOrNull() ?: CheckSite.WEB
        val code = diagnosis.statusCodes.firstOrNull() ?: 500
        resources.getString(R.string.network_check_verdict_partial_title, resources.getString(site.labelRes), code)
    }
    DiagnosisVerdict.SERVER_OUTAGE -> resources.getString(R.string.network_check_verdict_outage_title)
    DiagnosisVerdict.BLOCKED_OR_RATE_LIMITED -> resources.getString(
        R.string.network_check_verdict_blocked_title,
        diagnosis.statusCodes.joinToString(" / "),
    )
    DiagnosisVerdict.NETWORK_BLOCKED -> resources.getString(R.string.network_check_verdict_net_blocked_title)
}

private fun verdictBody(
    resources: Resources,
    diagnosis: NetworkDiagnosis,
    auth: AuthCheckResult,
    directSupported: Boolean,
): String = when (diagnosis.verdict) {
    DiagnosisVerdict.ALL_OK -> {
        val route = resources.getString(diagnosis.route.labelRes)
        val bodyRes = when ((auth as? AuthCheckResult.LoggedIn)?.webSession) {
            WebSessionStatus.UNREADABLE -> R.string.network_check_verdict_all_ok_web_unreadable_body
            WebSessionStatus.ABSENT -> R.string.network_check_verdict_all_ok_no_web_body
            else -> R.string.network_check_verdict_all_ok_body
        }
        resources.getString(bodyRes, route)
    }
    DiagnosisVerdict.AUTH_EXPIRED -> resources.getString(R.string.network_check_verdict_auth_expired_body)
    DiagnosisVerdict.AUTH_CHECK_FAILED -> when {
        auth is AuthCheckResult.StorageError -> resources.getString(R.string.network_check_verdict_auth_failed_storage_body)
        diagnosis.statusCodes.isNotEmpty() -> resources.getString(
            R.string.network_check_verdict_auth_failed_http_body,
            diagnosis.statusCodes.joinToString(" / "),
        )
        else -> resources.getString(R.string.network_check_verdict_auth_failed_net_body)
    }
    DiagnosisVerdict.PARTIAL_SERVER_ERROR -> {
        val site = diagnosis.affectedSites.firstOrNull() ?: CheckSite.WEB
        val code = diagnosis.statusCodes.firstOrNull() ?: 500
        resources.getString(R.string.network_check_verdict_partial_body, site.host, code, resources.getString(site.impactRes))
    }
    DiagnosisVerdict.SERVER_OUTAGE -> resources.getString(
        R.string.network_check_verdict_outage_body,
        diagnosis.statusCodes.joinToString(" / "),
    )
    DiagnosisVerdict.BLOCKED_OR_RATE_LIMITED -> resources.getString(
        if (diagnosis.route == RouteMode.PROXY) {
            R.string.network_check_verdict_blocked_proxy_body
        } else {
            R.string.network_check_verdict_blocked_body
        },
    )
    DiagnosisVerdict.NETWORK_BLOCKED -> resources.getString(
        when (diagnosis.route) {
            RouteMode.SYSTEM -> if (directSupported) {
                R.string.network_check_verdict_net_system_direct_body
            } else {
                R.string.network_check_verdict_net_system_body
            }
            RouteMode.PROXY -> R.string.network_check_verdict_net_proxy_body
            RouteMode.DIRECT -> R.string.network_check_verdict_net_direct_body
        },
    )
}

private fun reportAuthTokenSummary(resources: Resources, auth: AuthCheckResult): String = when (auth) {
    AuthCheckResult.Guest -> resources.getString(R.string.network_check_auth_chip_guest)
    AuthCheckResult.StorageError -> resources.getString(R.string.network_check_auth_chip_storage_error)
    is AuthCheckResult.LoggedIn -> when (val token = auth.token) {
        TokenCheckStatus.LocalPresent -> resources.getString(R.string.network_check_report_token_local)
        is TokenCheckStatus.Valid -> resources.getString(R.string.network_check_report_token_valid, token.statusCode)
        is TokenCheckStatus.Expired -> resources.getString(R.string.network_check_report_token_expired, token.statusCode)
        is TokenCheckStatus.Skipped -> resources.getString(
            R.string.network_check_report_token_skipped,
            resources.getString(skipReasonRes(token.apiResult)),
        )
        is TokenCheckStatus.Error -> {
            val reason = token.failureReason
            when {
                token.statusCode != null -> resources.getString(R.string.network_check_report_token_error_http, token.statusCode)
                reason != null -> resources.getString(
                    R.string.network_check_report_token_error_net,
                    resources.getString(reason.labelRes),
                )
                else -> resources.getString(R.string.network_check_auth_chip_token_error)
            }
        }
    }
}

private fun reportWebSessionSummary(resources: Resources, auth: AuthCheckResult): String = when (auth) {
    AuthCheckResult.Guest -> resources.getString(R.string.network_check_report_web_none)
    AuthCheckResult.StorageError -> resources.getString(R.string.network_check_auth_chip_storage_error)
    is AuthCheckResult.LoggedIn -> resources.getString(
        when (auth.webSession) {
            WebSessionStatus.READY -> R.string.network_check_report_web_ready
            WebSessionStatus.ABSENT -> R.string.network_check_report_web_absent
            WebSessionStatus.UNREADABLE -> R.string.network_check_report_web_unreadable
        },
    )
}

/** 端口框宽：五位数字加框内标签，380dp 字号 1.1 也放得下（设计决定，not in M3）。 */
private val PortFieldWidth = 112.dp

/** 四格之间的间距，同筛选格（设计决定，not in M3）。 */
private val TileGap = 8.dp

/** 登录态状态标签之间的间距（设计决定，not in M3）。 */
private val ChipGap = 6.dp

/** 登录态状态标签前置图标边长（设计决定，not in M3）。 */
private val AuthChipIconSize = 16.dp

/** 诊断结论行前置图标边长（设计决定，not in M3）。 */
private val VerdictIconSize = 22.dp

/** 仪器与单测定位标记。 */
internal const val DirectSwitchTag = "network_direct_switch"
internal const val ProxySwitchTag = "network_proxy_switch"
internal const val DiagnosticHeaderRowTag = "network_diagnostic_header"
internal const val DiagnosticRunButtonTag = "network_diagnostic_run_button"
internal const val DiagnosticTilesRowTag = "network_diagnostic_tiles"
internal const val DiagnosticAuthRowTag = "network_diagnostic_auth"
internal const val DiagnosticVerdictRowTag = "network_diagnostic_verdict"
internal const val DiagnosticEnableDirectButtonTag = "network_diagnostic_enable_direct"
internal const val DiagnosticCopyButtonTag = "network_diagnostic_copy"

internal fun diagnosticSiteTileTag(site: CheckSite): String = "network_diagnostic_tile_${site.name.lowercase()}"
