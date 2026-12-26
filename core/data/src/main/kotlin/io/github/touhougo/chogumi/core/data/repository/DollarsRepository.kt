package io.github.touhougo.chogumi.core.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.touhougo.chogumi.core.common.bbcode.bbcodeOfHtml
import io.github.touhougo.chogumi.core.data.db.mapper.unescapeHtmlEntities
import io.github.touhougo.chogumi.core.data.token.TokenStore
import io.github.touhougo.chogumi.core.data.token.authenticatedOutcomeIn
import io.github.touhougo.chogumi.core.data.util.outcomeOf
import io.github.touhougo.chogumi.core.data.web.WebSessionRepository
import io.github.touhougo.chogumi.core.foundation.Failure
import io.github.touhougo.chogumi.core.foundation.Outcome
import io.github.touhougo.chogumi.core.foundation.valueOrNull
import io.github.touhougo.chogumi.core.model.BgmWeb
import io.github.touhougo.chogumi.core.model.DollarsHistory
import io.github.touhougo.chogumi.core.model.DollarsMessage
import io.github.touhougo.chogumi.core.model.DollarsReaction
import io.github.touhougo.chogumi.core.model.UserCollectionBo
import io.github.touhougo.chogumi.core.network.api.ReDollarsApi
import io.github.touhougo.chogumi.core.network.model.web.DollarsRow
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** seen 为空指针表示尚未提交或已明确拒绝。写入回读基线之后即使进程退出，也只能核对，不能自动重发。 */
data class RoomPost(
    val wire: String,
    val id: String = UUID.randomUUID().toString(),
    val seen: Set<String>? = null,
    val fromSecond: Long? = null,
    val afterRoomId: Long? = null,
) {
    fun encode() = buildJsonObject {
        put("id", id)
        put("wire", wire)
        seen?.let { keys -> put("seen", JsonArray(keys.map { JsonPrimitive(it) })) }
        fromSecond?.let { put("fromSecond", it) }
        afterRoomId?.let { put("afterRoomId", it) }
    }
}

private fun JsonObject.seenKeys() = (this["seen"] as? JsonArray)?.map { it.jsonPrimitive.content }?.toSet()

private fun JsonObject.outbox(): List<RoomPost> {
    val posts = this["outbox"] as? JsonArray
    if (posts != null) return posts.map { element ->
        val post = element as JsonObject
        RoomPost(
            post.getValue("wire").jsonPrimitive.content, post.getValue("id").jsonPrimitive.content, post.seenKeys(),
            post["fromSecond"]?.jsonPrimitive?.longOrNull, post["afterRoomId"]?.jsonPrimitive?.longOrNull,
        )
    }
    // 单条待核对记录也属于当前账号。迁移时保留「结果未知」和「可重试」的区别。
    val pending = this["pending"]?.jsonPrimitive?.content ?: return emptyList()
    val rejected = this["rejected"]?.jsonPrimitive?.booleanOrNull == true
    return listOf(RoomPost(pending, seen = if (rejected) null else seenKeys().orEmpty()))
}

data class RoomNotes(
    val enhanced: Boolean? = null,
    val draft: String = "",
    val read: String? = null,
    val saved: Set<String> = emptySet(),
    val blocked: Set<Int> = emptySet(),
    val alerts: Int = 1,
    val reply: Long? = null,
    val masked: Boolean = false,
    val outbox: List<RoomPost> = emptyList(),
    val anchor: String? = null,
    val mentions: Map<String, Int> = emptyMap(),
    val sharePresence: Boolean = false,
) {
    fun resumeIndex(rows: List<DollarsMessage>): Int {
        val savedIndex = rows.indexOfFirst { it.key == anchor }
        if (savedIndex >= 0) return savedIndex
        val seenIndex = rows.indexOfFirst { it.key == read }
        return if (seenIndex in 0 until rows.lastIndex) seenIndex + 1 else rows.lastIndex
    }

    fun encode() = buildJsonObject {
        anchor?.let { put("anchor", it) }
        put("mentions", JsonObject(mentions.mapValues { JsonPrimitive(it.value) }))
        enhanced?.let { put("enhanced", it) }
        put("draft", draft)
        read?.let { put("read", it) }
        put("saved", JsonArray(saved.map { JsonPrimitive(it) }))
        put("blocked", JsonArray(blocked.map { JsonPrimitive(it) }))
        put("alerts", alerts)
        reply?.let { put("reply", it) }
        put("masked", masked)
        put("sharePresence", sharePresence && enhanced == true)
        put("outbox", JsonArray(outbox.map(RoomPost::encode)))
    }.toString()

    companion object {
        fun decode(raw: String?): RoomNotes {
            val o = raw?.let { Json.parseToJsonElement(it) as? JsonObject } ?: return RoomNotes()
            return RoomNotes(
                o["enhanced"]?.jsonPrimitive?.booleanOrNull,
                o["draft"]?.jsonPrimitive?.content.orEmpty(),
                o["read"]?.jsonPrimitive?.content,
                (o["saved"] as? JsonArray).orEmpty().map { it.jsonPrimitive.content }.toSet(),
                (o["blocked"] as? JsonArray).orEmpty().mapNotNull { it.jsonPrimitive.intOrNull }.toSet(),
                o["alerts"]?.jsonPrimitive?.intOrNull?.coerceIn(0, 2) ?: 1,
                o["reply"]?.jsonPrimitive?.longOrNull,
                o["masked"]?.jsonPrimitive?.booleanOrNull ?: false,
                o.outbox(),
                o["anchor"]?.jsonPrimitive?.content,
                (o["mentions"] as? JsonObject).orEmpty().mapNotNull { (name, id) ->
                    id.jsonPrimitive.intOrNull?.let { name to it }
                }.toMap(),
                o["sharePresence"]?.jsonPrimitive?.booleanOrNull == true && o["enhanced"]?.jsonPrimitive?.booleanOrNull == true,
            )
        }
    }
}

// 组件采集原站时只取编号中的数字并解一层实体。回读也在这里对齐，保留前导零、空引用和同秒不同正文。
internal fun DollarsRow.toRoomMessage(viewer: Int): DollarsMessage {
    val siteId = if (roomId == null) id.filter { it in '0'..'9' }.ifEmpty { id } else id
    val body = when {
        isHtml -> bbcodeOfHtml(message)
        roomId == null -> message.replace("&nbsp;", " ").unescapeHtmlEntities()
        else -> message
    }
    return DollarsMessage(
        siteId, uid, nickname, BgmWeb.dollarsAvatar(avatar), timestamp, body, uid == viewer,
        roomId, replyTo, reactions.mapValues { (_, reaction) ->
            DollarsReaction(reaction.code, reaction.nickname, BgmWeb.dollarsAvatar(reaction.avatar))
        }, removed, edited,
    )
}

interface DollarsRoom {
    val viewer: Int
    fun presence(share: Boolean, users: Flow<Set<Int>>): Flow<Set<Int>?>
    suspend fun revise(message: DollarsMessage, replacement: String?): Outcome<Unit>
    suspend fun collection(subjectId: Int): Outcome<UserCollectionBo?>
    suspend fun notes(): Outcome<RoomNotes>
    suspend fun save(notes: RoomNotes): Outcome<Unit>
    suspend fun sync(history: DollarsHistory, older: Boolean, refresh: Boolean): Outcome<DollarsHistory>
    suspend fun authorize(token: String, oauth: Boolean): Outcome<Unit>
    fun disconnect()
    suspend fun react(id: Long, emoji: String): Outcome<Unit>
    suspend fun voice(address: String): Outcome<ByteArray>
    suspend fun upload(bytes: ByteArray, audio: Boolean): Outcome<String>
    suspend fun read(previous: DollarsHistory): Outcome<DollarsHistory>
    suspend fun post(message: String): Outcome<Unit>
}

class DollarsRepository(
    private val tokens: TokenStore,
    private val web: WebSessionRepository,
    private val api: ReDollarsApi,
    private val store: DataStore<Preferences>,
    private val computation: CoroutineDispatcher,
    private val collections: CollectionObserver,
) : DollarsRoom {
    private val owner = tokens.captureSession()
    override val viewer = owner.valueOrNull()?.userId ?: 0
    private val key = stringPreferencesKey("dollars.$viewer")
    private var updates = 0
    private var identity: Pair<String, String>? = null

    override suspend fun collection(subjectId: Int) = tokens.authenticatedOutcomeIn(owner) { session, _ ->
        outcomeOf { collections.cachedCollection(subjectId, session) }
    }

    override suspend fun notes() = tokens.authenticatedOutcomeIn(owner) { _, _ ->
        outcomeOf { RoomNotes.decode(store.data.first()[key]) }
    }

    override suspend fun save(notes: RoomNotes) = tokens.authenticatedOutcomeIn(owner) { session, _ ->
        outcomeOf {
            val snapshot = notes.encode()
            tokens.commitForSession(session) { store.edit { it[key] = snapshot } }
            Unit
        }
    }

    private suspend fun merge(history: DollarsHistory, rows: List<DollarsRow>, older: Boolean = false) = withContext(computation) {
        history.merge(rows.map { it.toRoomMessage(viewer) }, older)
    }

    override suspend fun read(previous: DollarsHistory) = tokens.authenticatedOutcomeIn(owner) { session, _ ->
        outcomeOf { merge(previous, web.dollars(session, previous.since)).copy(connected = false) }
    }

    override suspend fun sync(history: DollarsHistory, older: Boolean, refresh: Boolean) = tokens.authenticatedOutcomeIn(owner) { _, _ ->
        outcomeOf {
            val before = if (older) history.messages.mapNotNull { it.roomId }.minOrNull() else null
            val after = if (older || refresh || !history.connected || ++updates % 10 == 0) null else history.cursor
            val batch = api.timeline(after, before)
            // 只有首批和向前翻页能判断是否到头。合并时若裁掉了旧消息，以裁剪后的边界为准。
            val base = if (older || history.cursor == null) history.copy(oldestReached = batch.size < 100) else history
            merge(base, batch, older).copy(connected = true)
        }
    }

    override suspend fun authorize(token: String, oauth: Boolean) = tokens.authenticatedOutcomeIn(owner) { _, accessToken ->
        if (token == accessToken || token.isEmpty() || token.any { it.isWhitespace() }) {
            Outcome.Failed(Failure.BadResponse)
        } else outcomeOf {
            val credential = if (oauth) api.exchange(token, viewer) else token
            identity = credential to api.authorize(credential, viewer)
        }
    }

    override fun disconnect() { identity = null }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun presence(share: Boolean, users: Flow<Set<Int>>): Flow<Set<Int>?> =
        tokens.sessionFlow.flatMapLatest { session ->
            if (owner.valueOrNull() != session || viewer <= 0) flowOf(null)
            else api.presence.observe(viewer.takeIf { share }, users)
        }

    override suspend fun revise(message: DollarsMessage, replacement: String?) = tokens.authenticatedOutcomeIn(owner) { _, _ ->
        val token = identity?.first ?: return@authenticatedOutcomeIn Outcome.Failed(Failure.NotLoggedIn)
        val id = message.roomId
        if (id == null || id <= 0 || !message.mine || message.uid != viewer || message.removed || replacement?.isBlank() == true) {
            return@authenticatedOutcomeIn Outcome.Failed(Failure.BadResponse)
        }
        outcomeOf {
            if (replacement == null) api.withdraw(id, token) else api.edit(id, replacement, token)
        }
    }

    override suspend fun react(id: Long, emoji: String) = tokens.authenticatedOutcomeIn(owner) { _, _ ->
        outcomeOf {
            val (token, nickname) = requireNotNull(identity)
            api.react(id, viewer, nickname, emoji, token)
        }
    }

    override suspend fun voice(address: String) = tokens.authenticatedOutcomeIn(owner) { _, _ ->
        outcomeOf { api.voice(address) }
    }

    override suspend fun upload(bytes: ByteArray, audio: Boolean) = tokens.authenticatedOutcomeIn(owner) { _, _ ->
        outcomeOf { api.upload(bytes, audio, identity?.first) }
    }

    override suspend fun post(message: String) = tokens.authenticatedOutcomeIn(owner) { session, _ ->
        outcomeOf { web.postDollars(session, message) }
    }
}
