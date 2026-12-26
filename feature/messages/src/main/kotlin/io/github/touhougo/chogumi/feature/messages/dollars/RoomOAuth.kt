package io.github.touhougo.chogumi.feature.messages.dollars

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Message
import android.view.View
import android.webkit.WebChromeClient
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import io.github.touhougo.chogumi.core.foundation.BGM_SITE
import java.net.URI
import java.net.URLEncoder
import java.util.UUID

private const val AUTH = "https://auth.ry.mk"

internal fun roomAuthDestination(url: String): Boolean {
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    return uri.scheme == "https" && uri.rawAuthority in setOf("bgm.tv", "auth.ry.mk", "bangumi.tv", "chii.in")
}

internal fun roomAuthStart(nonce: String) =
    "$AUTH/api/auth/bangumi/start?mode=popup&client=re-dollars&origin=${URLEncoder.encode(BGM_SITE, "UTF-8")}&state=$nonce"

@Composable
internal fun RoomOAuth(onResult: (String?) -> Unit) {
    val result by rememberUpdatedState(onResult)
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            runCatching { AuthWindow(context) { result(it) }.apply { start() } }
                .getOrElse { View(context).also { view -> view.post { result(null) } } }
        },
        onRelease = { (it as? AuthWindow)?.release() },
    )
}

/**
 * 组件只支持站内 popup 回传。先加载真实的 Bangumi 主文档，禁用该文档自己的脚本。
 * 只向这个来源移交一次性的消息端口。授权窗口不装原生桥，也不注入应用账号的 Cookie 或令牌。
 */
private class AuthWindow(context: Context, private val result: (String?) -> Unit) : FrameLayout(context) {
    private val opener = WebView(context)
    private val popup = WebView(context)
    private val nonce = UUID.randomUUID().toString()
    private var port: WebMessagePort? = null
    private var opened = false
    private var done = false

    private fun finish(value: String?) {
        if (done) return
        done = true
        result(value?.takeIf { it.isNotBlank() })
    }

    private val client = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame) return false
            val blocked = view == opener || !roomAuthDestination(request.url.toString())
            if (blocked) finish(null)
            return blocked
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) finish(null)
        }

        override fun onPageFinished(view: WebView, url: String) {
            if (view !== opener || done || port != null) return
            if (url.removeSuffix("/") != BGM_SITE) return finish(null)
            runCatching { begin() }.onFailure { finish(null) }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun start() {
        for (view in listOf(opener, popup)) {
            view.settings.allowFileAccess = false
            view.settings.allowContentAccess = false
            view.settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            view.settings.cacheMode = WebSettings.LOAD_NO_CACHE
            view.webViewClient = client
        }
        opener.settings.setSupportMultipleWindows(true)
        opener.settings.javaScriptCanOpenWindowsAutomatically = true
        opener.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, message: Message): Boolean {
                if (done || opened || view !== opener || port == null) return false
                opened = true
                (message.obj as WebView.WebViewTransport).webView = popup
                message.sendToTarget()
                return true
            }
        }
        popup.settings.javaScriptEnabled = true
        popup.settings.domStorageEnabled = true
        addView(opener, 1, 1)
        addView(popup, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        opener.loadUrl(BGM_SITE)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun begin() {
        val channels = opener.createWebMessageChannel()
        port = channels[0]
        channels[0].setWebMessageCallback(object : WebMessagePort.WebMessageCallback() {
            override fun onMessage(port: WebMessagePort, message: WebMessage) {
                finish(message.data)
            }
        })
        opener.settings.javaScriptEnabled = true
        opener.evaluateJavascript(
            """
            (() => {
              window.addEventListener('message', function start(e) {
                if (e.data !== '$nonce' || !e.ports[0]) return;
                window.removeEventListener('message', start);
                const port = e.ports[0];
                const child = window.open('${roomAuthStart(nonce)}', '_blank');
                if (!child) { port.postMessage(''); return; }
                window.addEventListener('message', event => {
                  const data = event.data;
                  if (event.source !== child || event.origin !== '$AUTH' ||
                      !data || data.type !== 'rymk_auth' || data.state !== '$nonce') return;
                  port.postMessage(data.ok === true && typeof data.token === 'string' ? data.token : '');
                });
              });
              return true;
            })()
            """.trimIndent(),
        ) { ready ->
            if (!done && ready == "true") {
                runCatching {
                    opener.postWebMessage(WebMessage(nonce, arrayOf(channels[1])), Uri.parse(BGM_SITE))
                }.onFailure { finish(null) }
            } else finish(null)
        }
    }

    fun release() {
        done = true
        port?.close()
        removeAllViews()
        for (view in listOf(popup, opener)) {
            view.stopLoading()
            view.destroy()
        }
    }
}
