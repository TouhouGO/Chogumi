package io.github.touhougo.chogumi.core.network.api

import io.github.touhougo.chogumi.core.network.OkHttpCustomizer
import io.github.touhougo.chogumi.core.network.customizedBy
import io.github.touhougo.chogumi.core.network.requestTimeouts
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/** 只有主动共享才发 join。查看在线状态不需要 identify、Cookie 或令牌。 */
internal fun presenceJoin(viewer: Int?): String? = viewer?.takeIf { it > 0 }?.let {
    buildJsonObject {
        put("type", "join")
        put("user", buildJsonObject { put("id", it.toString()) })
    }.toString()
}

internal fun presenceChanges(text: String): Map<Int, Boolean> {
    val payload = try {
        Json.parseToJsonElement(text) as? JsonObject
    } catch (_: SerializationException) {
        null
    } ?: return emptyMap()
    val users = when (payload.scalar("type")) {
        "presence_result" -> payload["users"] as? JsonArray ?: return emptyMap()
        "presence_update" -> listOfNotNull(payload["user"])
        else -> return emptyMap()
    }
    return users.mapNotNull { item ->
        val user = item as? JsonObject ?: return@mapNotNull null
        val uid = user.scalar("id")?.toIntOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
        uid to (user.scalar("active")?.toBooleanStrictOrNull() ?: return@mapNotNull null)
    }.toMap()
}

private fun WebSocket.users(type: String, ids: Set<Int>) {
    if (ids.isEmpty()) return
    send(buildJsonObject {
        put("type", type)
        put("uids", JsonArray(ids.map { JsonPrimitive(it.toString()) }))
    }.toString())
}

class DollarsPresence(customizers: List<OkHttpCustomizer>) {
    private val client by lazy {
        OkHttpClient.Builder().requestTimeouts().customizedBy(customizers)
            .followRedirects(false).followSslRedirects(false)
            .pingInterval(25, TimeUnit.SECONDS).build()
    }

    /** null 表示连接中断。组件没有撤销 join 的命令，关闭共享时必须取消整条旧连接。 */
    fun observe(sharingUid: Int?, users: Flow<Set<Int>>): Flow<Set<Int>?> = flow {
        while (currentCoroutineContext().isActive) {
            emitAll(connection(sharingUid, users))
            emit(null)
            delay(10_000)
        }
    }

    private fun connection(sharingUid: Int?, users: Flow<Set<Int>>) = callbackFlow<Set<Int>> {
        val request = Request.Builder().url("wss://rd.ry.mk/ws").build()
        val lock = Any()
        val subscription = kotlinx.coroutines.CompletableDeferred<WebSocket>()
        val listener = object : WebSocketListener() {
            private var watching = emptySet<Int>()
            private val active = mutableSetOf<Int>()

            override fun onOpen(webSocket: WebSocket, response: Response) {
                subscription.complete(webSocket)
            }

            suspend fun subscribe() {
                val webSocket = subscription.await()
                // open 只控制订阅推送，服务端的在线可见性只由 join 决定。
                webSocket.send("""{"type":"presence","open":true}""")
                presenceJoin(sharingUid)?.let { webSocket.send(it) }
                users.collect { ids ->
                    synchronized(lock) {
                        val added = ids - watching
                        webSocket.users("presence_unsubscribe", watching - ids)
                        watching = ids
                        active.retainAll(ids)
                        trySend(active.toSet())
                        webSocket.users("presence_subscribe", added)
                        webSocket.users("presence_query", added)
                    }
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val changes = presenceChanges(text)
                if (changes.isEmpty()) return
                synchronized(lock) {
                    for ((id, online) in changes) {
                        if (online && id in watching) active.add(id) else active.remove(id)
                    }
                    trySend(active.toSet())
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { channel.close() }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { channel.close() }
        }
        val socket = client.newWebSocket(request, listener)
        val sender = launch { listener.subscribe() }
        awaitClose {
            sender.cancel()
            socket.cancel()
        }
    }.conflate()
}
