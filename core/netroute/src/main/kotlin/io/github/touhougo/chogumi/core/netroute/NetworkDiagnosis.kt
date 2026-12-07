package io.github.touhougo.chogumi.core.netroute

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 连接诊断结论类型：纯函数 [diagnoseNetwork] 的唯一判定结果，界面卡片与脱敏报告共用。 */
enum class DiagnosisVerdict {
    /** 四个站点与当前线路均正常（已登录且令牌有效，或为游客）。 */
    ALL_OK,

    /** 四个站点与当前线路均正常，但授权令牌已被服务端拒绝（HTTP 401）。 */
    AUTH_EXPIRED,

    /** 四个公开站点均正常，但本机凭据读取失败或 `/v0/me` 核对出现异常。 */
    AUTH_CHECK_FAILED,

    /** 仅单个站点返回服务端异常（5xx / 52x 等局部故障）。 */
    PARTIAL_SERVER_ERROR,

    /** 两个及以上站点返回服务端异常（Bangumi 服务端异常）。 */
    SERVER_OUTAGE,

    /** 至少一个站点返回访问受限或限流（403 / 429 / 451）。 */
    BLOCKED_OR_RATE_LIMITED,

    /** 当前线路无法连上站点（DNS / TLS / 超时 / 代理或直连不可用）。 */
    NETWORK_BLOCKED,
}

/** 诊断结论卡片的语义色调（对应 `MaterialTheme.colorScheme` 容器角色）。 */
enum class DiagnosisTone {
    /** 正常（`secondaryContainer`）。 */
    OK,

    /** 注意 / 局部异常 / 防护限流 / 登录态问题（`tertiaryContainer`）。 */
    WARNING,

    /** 整站异常或当前线路不可达（`errorContainer`）。 */
    ERROR,
}

/** 诊断结论卡片推荐的主操作。 */
enum class DiagnosisAction {
    /** 仅在系统网络、设备支持直连且网络层受阻时出现：打开直连确认弹窗。 */
    ENABLE_DIRECT,
}

/** 一次完整诊断的结构化结论。 */
data class NetworkDiagnosis(
    val verdict: DiagnosisVerdict,
    val tone: DiagnosisTone,
    val route: RouteMode,
    val affectedSites: List<CheckSite> = emptyList(),
    val statusCodes: List<Int> = emptyList(),
    val failureReasons: List<NetworkFailureReason> = emptyList(),
    val primaryAction: DiagnosisAction? = null,
)

/**
 * 纯函数诊断判定引擎：按四个站点探测结果、当前线路、设备是否支持直连与登录态结果推导唯一结论。
 *
 * 优先级：
 * 1. 网络层受阻（2 个及以上站点传输失败，或仅有传输失败且无服务端 / 防护响应，或无探测结果）→ [DiagnosisVerdict.NETWORK_BLOCKED]；
 * 2. 多数站点服务端 5xx/52x（2 个及以上）→ [DiagnosisVerdict.SERVER_OUTAGE]；
 * 3. 任一站点 403/429/451 → [DiagnosisVerdict.BLOCKED_OR_RATE_LIMITED]；
 * 4. 单个站点 5xx/52x → [DiagnosisVerdict.PARTIAL_SERVER_ERROR]；
 * 5. 全站正常但 OAuth 令牌返回 401 → [DiagnosisVerdict.AUTH_EXPIRED]；
 * 6. 全站正常但本机凭据不可读或 `/v0/me` 核对失败 → [DiagnosisVerdict.AUTH_CHECK_FAILED]；
 * 7. 其余 → [DiagnosisVerdict.ALL_OK]。
 */
fun diagnoseNetwork(
    results: Map<CheckSite, SiteProbeResult>,
    route: RouteMode,
    directSupported: Boolean,
    auth: AuthCheckResult,
): NetworkDiagnosis {
    val entries = CheckSite.entries.mapNotNull { site -> results[site]?.let { site to it } }
    if (entries.isEmpty()) {
        return NetworkDiagnosis(
            verdict = DiagnosisVerdict.NETWORK_BLOCKED,
            tone = DiagnosisTone.ERROR,
            route = route,
            primaryAction = enableDirectActionIfEligible(route, directSupported),
        )
    }

    val netFails = entries.filter { it.second is SiteProbeResult.NetworkFailed }
    val serverFails = entries.filter { it.second is SiteProbeResult.ServerError }
    val blockedFails = entries.filter { it.second is SiteProbeResult.Blocked }

    if (netFails.size >= 2 || (netFails.isNotEmpty() && serverFails.isEmpty() && blockedFails.isEmpty())) {
        return NetworkDiagnosis(
            verdict = DiagnosisVerdict.NETWORK_BLOCKED,
            tone = DiagnosisTone.ERROR,
            route = route,
            affectedSites = netFails.map { it.first },
            failureReasons = netFails.map { (it.second as SiteProbeResult.NetworkFailed).reason }.distinct(),
            primaryAction = enableDirectActionIfEligible(route, directSupported),
        )
    }

    if (serverFails.size >= 2) {
        return NetworkDiagnosis(
            verdict = DiagnosisVerdict.SERVER_OUTAGE,
            tone = DiagnosisTone.ERROR,
            route = route,
            affectedSites = serverFails.map { it.first },
            statusCodes = serverFails.map { (it.second as SiteProbeResult.ServerError).statusCode }.distinct(),
        )
    }

    if (blockedFails.isNotEmpty()) {
        return NetworkDiagnosis(
            verdict = DiagnosisVerdict.BLOCKED_OR_RATE_LIMITED,
            tone = DiagnosisTone.WARNING,
            route = route,
            affectedSites = blockedFails.map { it.first },
            statusCodes = blockedFails.map { (it.second as SiteProbeResult.Blocked).statusCode }.distinct(),
        )
    }

    if (serverFails.size == 1) {
        val (site, result) = serverFails.single()
        val server = result as SiteProbeResult.ServerError
        return NetworkDiagnosis(
            verdict = DiagnosisVerdict.PARTIAL_SERVER_ERROR,
            tone = DiagnosisTone.WARNING,
            route = route,
            affectedSites = listOf(site),
            statusCodes = listOf(server.statusCode),
        )
    }

    if (auth is AuthCheckResult.LoggedIn && auth.token is TokenCheckStatus.Expired) {
        return NetworkDiagnosis(
            verdict = DiagnosisVerdict.AUTH_EXPIRED,
            tone = DiagnosisTone.WARNING,
            route = route,
            statusCodes = listOf(auth.token.statusCode),
        )
    }

    if (auth is AuthCheckResult.StorageError || (auth is AuthCheckResult.LoggedIn && auth.token is TokenCheckStatus.Error)) {
        val errorCode = (auth as? AuthCheckResult.LoggedIn)?.token
            ?.let { it as? TokenCheckStatus.Error }
            ?.statusCode
        val errorReason = (auth as? AuthCheckResult.LoggedIn)?.token
            ?.let { it as? TokenCheckStatus.Error }
            ?.failureReason
        return NetworkDiagnosis(
            verdict = DiagnosisVerdict.AUTH_CHECK_FAILED,
            tone = DiagnosisTone.WARNING,
            route = route,
            statusCodes = listOfNotNull(errorCode),
            failureReasons = listOfNotNull(errorReason),
        )
    }

    return NetworkDiagnosis(
        verdict = DiagnosisVerdict.ALL_OK,
        tone = DiagnosisTone.OK,
        route = route,
    )
}

private fun enableDirectActionIfEligible(route: RouteMode, directSupported: Boolean): DiagnosisAction? =
    if (route == RouteMode.SYSTEM && directSupported) DiagnosisAction.ENABLE_DIRECT else null

/**
 * 脱敏诊断报告的本地化文案表：由界面层按当前语言从 `core:res` 填充。
 * [formatDiagnosticReport] 只消费这份文案表与结构化诊断结果，从接口签名上隔离用户名、UID、令牌、Cookie、代理地址与本机路径。
 */
data class DiagnosticReportLabels(
    val header: String,
    val versionLabel: String,
    val timeLabel: String,
    val routeLabel: String,
    val verdictLabel: String,
    val sitesSectionHeader: String,
    val authSectionHeader: String,
    val tokenLabel: String,
    val webSessionLabel: String,
    /** 键值分隔符（如中文 `：`、英文 `: `）。 */
    val fieldSeparator: String,
    val routeName: (RouteMode) -> String,
    val verdictTitle: (NetworkDiagnosis) -> String,
    val siteName: (CheckSite) -> String,
    val siteOkStatus: String,
    val siteServerErrorStatus: String,
    val siteBlockedStatus: String,
    val siteUntestedStatus: String,
    val failureReasonName: (NetworkFailureReason) -> String,
    val authTokenSummary: (AuthCheckResult) -> String,
    val webSessionSummary: (AuthCheckResult) -> String,
)

/**
 * 生成可复制的脱敏诊断报告（纯函数）。
 *
 * 仅输出版本号、按 [zone] 格式化的本地时间、线路类型（不含代理主机与端口）、四站状态/状态码/耗时、登录态摘要与诊断结论；
 * 不接收也不输出用户名、UID、OAuth 令牌、Cookie、代理地址或本机文件路径。
 */
fun formatDiagnosticReport(
    appVersion: String,
    checkedAtMillis: Long,
    zone: ZoneId,
    results: Map<CheckSite, SiteProbeResult>,
    auth: AuthCheckResult,
    diagnosis: NetworkDiagnosis,
    labels: DiagnosticReportLabels,
): String {
    val sep = labels.fieldSeparator
    val sectionColon = sep.trimEnd()
    val timestamp = REPORT_TIME_FORMATTER.format(Instant.ofEpochMilli(checkedAtMillis).atZone(zone))
    val cleanVersion = sanitizeSingleLine(appVersion).ifEmpty { "-" }
    return buildString {
        appendLine(labels.header)
        appendLine("${labels.versionLabel}$sep$cleanVersion")
        appendLine("${labels.timeLabel}$sep$timestamp")
        appendLine("${labels.routeLabel}$sep${labels.routeName(diagnosis.route)}")
        appendLine("${labels.verdictLabel}$sep${labels.verdictTitle(diagnosis)}")
        appendLine()
        appendLine("${labels.sitesSectionHeader}$sectionColon")
        CheckSite.entries.forEach { site ->
            val summary = when (val result = results[site]) {
                null -> labels.siteUntestedStatus
                is SiteProbeResult.Ok ->
                    "${labels.siteOkStatus} (HTTP ${result.statusCode}, ${result.millis} ms)"
                is SiteProbeResult.ServerError ->
                    "${labels.siteServerErrorStatus} (HTTP ${result.statusCode}, ${result.millis} ms)"
                is SiteProbeResult.Blocked ->
                    "${labels.siteBlockedStatus} (HTTP ${result.statusCode}, ${result.millis} ms)"
                is SiteProbeResult.NetworkFailed ->
                    "${labels.failureReasonName(result.reason)} (${result.reason.name})"
            }
            appendLine("- ${labels.siteName(site)} (${site.host})$sep$summary")
        }
        appendLine()
        appendLine("${labels.authSectionHeader}$sectionColon")
        appendLine("- ${labels.tokenLabel}$sep${labels.authTokenSummary(auth)}")
        append("- ${labels.webSessionLabel}$sep${labels.webSessionSummary(auth)}")
    }
}

private fun sanitizeSingleLine(value: String): String =
    value.replace('\r', ' ').replace('\n', ' ').trim()

private val REPORT_TIME_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
