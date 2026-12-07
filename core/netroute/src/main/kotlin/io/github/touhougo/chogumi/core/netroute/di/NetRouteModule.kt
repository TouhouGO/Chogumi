package io.github.touhougo.chogumi.core.netroute.di

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Log
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.preferencesDataStoreFile
import io.github.touhougo.chogumi.core.data.web.WebSessionRepository
import io.github.touhougo.chogumi.core.netroute.AndroidLocalNetworkAccess
import io.github.touhougo.chogumi.core.netroute.AndroidNetworkChanges
import io.github.touhougo.chogumi.core.netroute.AndroidWebViewProxy
import io.github.touhougo.chogumi.core.netroute.BuiltinEdgeAddresses
import io.github.touhougo.chogumi.core.netroute.CoreRoutes
import io.github.touhougo.chogumi.core.netroute.DirectRouteHint
import io.github.touhougo.chogumi.core.netroute.DirectRouting
import io.github.touhougo.chogumi.core.netroute.EdgeAddresses
import io.github.touhougo.chogumi.core.netroute.GoDirectCore
import io.github.touhougo.chogumi.core.netroute.LocalNetworkAccess
import io.github.touhougo.chogumi.core.netroute.NetRoute
import io.github.touhougo.chogumi.core.netroute.OkHttpProxyProbe
import io.github.touhougo.chogumi.core.netroute.OkHttpRouteCheck
import io.github.touhougo.chogumi.core.netroute.ProxyRouting
import io.github.touhougo.chogumi.core.netroute.RouteCheck
import io.github.touhougo.chogumi.core.netroute.TokenStoreDiagnosticCredentials
import io.github.touhougo.chogumi.core.netroute.directRouteSupported
import io.github.touhougo.chogumi.core.network.ApiUserAgent
import io.github.touhougo.chogumi.core.network.OkHttpCustomizer
import org.koin.android.ext.koin.androidContext
import org.koin.core.qualifier.named
import org.koin.dsl.module

/** 调试包里核心的运行记录写进 logcat（`adb logcat -s ChogumiDirect`）；正式包不记。 */
private fun directCoreLog(context: Context): ((String) -> Unit)? =
    if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) { line -> Log.d(DIRECT_LOG_TAG, line) } else null

private const val DIRECT_LOG_TAG = "ChogumiDirect"

/**
 * 网络线路：设置、直连核心与代理（[NetRoute]）、给网络层的调整（[DirectRouting] 与 [ProxyRouting] 合成一份）、
 * 「检查连接」（[RouteCheck]，套上同一份调整）、给登录页的提示条件（[DirectRouteHint]）。
 */
val netRouteModule = module {
    single<EdgeAddresses> { BuiltinEdgeAddresses }
    single {
        NetRoute(
            PreferenceDataStoreFactory.create { androidContext().preferencesDataStoreFile("netroute") },
            get(named("appScope")),
            get(),
            directRouteSupported,
            GoDirectCore,
            AndroidNetworkChanges(androidContext()),
            directCoreLog(androidContext()),
            OkHttpProxyProbe,
            AndroidWebViewProxy,
        )
    }
    single<OkHttpCustomizer> {
        val route = get<NetRoute>()
        val routes = CoreRoutes { route.route() }
        val direct = DirectRouting(routes)
        val proxy = ProxyRouting(routes)
        OkHttpCustomizer { builder ->
            direct.customize(builder)
            proxy.customize(builder)
        }
    }
    single<RouteCheck> {
        val webSessions = get<WebSessionRepository>()
        OkHttpRouteCheck(
            customizers = getAll(),
            userAgent = get<ApiUserAgent>().value,
            credentials = TokenStoreDiagnosticCredentials(get(), webSessions::localStatus),
        )
    }
    single<LocalNetworkAccess> { AndroidLocalNetworkAccess(androidContext()) }
    single<DirectRouteHint> {
        val route = get<NetRoute>()
        DirectRouteHint { route.directAvailable }
    }
}
