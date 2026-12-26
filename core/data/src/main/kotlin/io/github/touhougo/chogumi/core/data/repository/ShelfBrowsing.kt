package io.github.touhougo.chogumi.core.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.touhougo.chogumi.core.data.token.AccountSession
import io.github.touhougo.chogumi.core.data.token.TokenStore
import io.github.touhougo.chogumi.core.data.util.CacheTtl
import io.github.touhougo.chogumi.core.data.util.ObservedPreferences
import io.github.touhougo.chogumi.core.data.util.isCacheStale
import io.github.touhougo.chogumi.core.data.util.storageOutcomeOf
import io.github.touhougo.chogumi.core.foundation.AppClock
import io.github.touhougo.chogumi.core.foundation.Outcome
import io.github.touhougo.chogumi.core.foundation.map
import io.github.touhougo.chogumi.core.foundation.valueOrNull
import io.github.touhougo.chogumi.core.model.PagedResult
import io.github.touhougo.chogumi.core.model.SearchCriteria
import io.github.touhougo.chogumi.core.model.ShelfKey
import io.github.touhougo.chogumi.core.model.ShelfVisit
import io.github.touhougo.chogumi.core.model.SubjectBo
import io.github.touhougo.chogumi.core.model.presetKey
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** 预设与自建作品模块的浏览进度。只存顺序和游标，条目仍由 subjects 表提供，不改动收藏和观看状态。 */
class ShelfBrowsing internal constructor(
    private val search: SearchRepository,
    preferences: DataStore<Preferences>,
    private val enabled: Flow<Boolean>,
    private val tokens: TokenStore,
    private val filter: NsfwFilter,
    private val clock: AppClock,
    private val dispatcher: CoroutineDispatcher,
    private val appScope: CoroutineScope,
) {
    private val store = ObservedPreferences(preferences)
    // 两次打开是两个 Reading。滚动后立即返回再点继续，读取必须排在前一个页面最后一次保存之后。
    private val writes = Mutex()
    private val records = store.data.map { withContext(dispatcher) { it.records() } }

    /** null 表示关闭，连记录文件也不读。开启但还没浏览过时给空集合，箭头进入的列表才开始记位置。 */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun available(now: Flow<Long>): Flow<Set<ShelfKey>?> =
        enabled.flatMapLatest { on ->
            if (!on) return@flatMapLatest flowOf(null)
            combine(tokens.sessionFlow, records, now) { owner, entries, time ->
                if (entries.isEmpty()) return@combine emptySet<ShelfKey>()
                val visible = filter.showNsfw()
                if (!tokens.isCurrent(owner)) return@combine emptySet<ShelfKey>()
                entries.filter { it.matches(owner, visible, time) }.map { it.key }.toSet()
            }
        }.distinctUntilChanged()

    fun open(criteria: SearchCriteria, visit: ShelfVisit): Reading? {
        val type = criteria.subjectType ?: return null
        if (criteria.query.isNotEmpty()) return null
        return Reading(criteria, ShelfKey(type, visit.id, criteria.presetKey()), visit.resume)
    }

    /**
     * 一次从预设或自建作品模块进入的浏览。只在 Pager 初次显示该条件时恢复，重试及再次提交从头取。
     * 最后一批可能是多页补取、过滤、去重的结果，必须保存这次请求的起点和服务端返回的下一游标。
     */
    inner class Reading internal constructor(
        val criteria: SearchCriteria,
        private val key: ShelfKey,
        resume: Boolean,
    ) {
        private var owner: AccountSession? = null
        private var visibility = false
        private var boundary: Boundary? = null
        private var checkBoundary = false

        val tracking: Boolean get() = owner != null
        var resume = resume
            private set
        var anchor: Int? = null
            private set
        var changed = false
            private set

        suspend fun page(offset: Int, firstShown: Boolean): Outcome<PagedResult<SubjectBo>> {
            val opening = firstShown && resume
            resume = false
            if (offset == 0) {
                anchor = null
                boundary = null
                changed = false
                checkBoundary = false
                // 关闭前已经入栈的路由也可能被系统恢复，不能只靠探索页隐藏按钮。
                val identity = storageOutcomeOf { if (enabled.first()) tokens.session() to filter.showNsfw() else null }
                when (identity) {
                    is Outcome.Failed -> return identity
                    is Outcome.Success -> {
                        owner = identity.value?.first
                        visibility = identity.value?.second ?: false
                    }
                }
            }
            val session = owner ?: return search.search(criteria, offset, reuseFirstPage = firstShown)
            if (opening) {
                val restored = restore(session)
                if (restored != null) return Outcome.Success(restored)
            }
            val previous = boundary
            if (checkBoundary && previous != null) {
                when (val check = search.search(criteria, previous.offset, session)) {
                    is Outcome.Failed -> return check
                    is Outcome.Success -> if (!previous.matches(check.value)) {
                        changed = true
                        forget(session)
                        return Outcome.Success(PagedResult(emptyList(), previous.total, null))
                    }
                }
            }
            return search.search(criteria, offset, session, reuseFirstPage = firstShown).map { page ->
                checkBoundary = false
                boundary = page.boundary(offset)
                page
            }
        }

        private suspend fun restore(session: AccountSession): PagedResult<SubjectBo>? {
            val result = storageOutcomeOf {
                val entries = writes.withLock { records.first() }
                val saved = entries.find { it.key == key && it.matches(session, visibility, clock.nowMillis()) }
                    ?: return@storageOutcomeOf null
                val items = withContext(dispatcher) { search.cachedSubjects(saved.ids) }
                tokens.requireCurrent(session)
                if (items == null || items.size != saved.ids.size || saved.anchor !in saved.ids || filter.showNsfw() != visibility) {
                    forget(session)
                    return@storageOutcomeOf null
                }
                anchor = saved.anchor
                boundary = saved.tail
                checkBoundary = true
                PagedResult(items, saved.tail.total, saved.tail.nextOffset)
            }
            // 读不出缓存和没有记录同样处理。页面在恢复落空后给出提示并显示正常第一页。
            return result.valueOrNull()
        }

        /** 仅真实滚动停稳时调用。离开页面不取消最后一次写入，顺序与滚动一致。 */
        fun save(items: List<SubjectBo>, firstVisible: Int): Deferred<Outcome<Unit>>? {
            val session = owner ?: return null
            val tail = boundary ?: return null
            if (changed || items.isEmpty()) return null
            val visible = visibility
            val time = clock.nowMillis()
            return enqueue(session) {
                if (filter.showNsfw() != visible) return@enqueue
                // 未滚动的页面不会调用 save。主动回到首排时，按写入顺序撤掉上一次停留的位置。
                if (items.first().id == firstVisible) return@enqueue removeRecord(session, visible)
                val ids = items.map { it.id }
                if (firstVisible !in ids) return@enqueue
                val record = Record(key, session.viewerId, visible, firstVisible, ids, tail, time)
                store.edit { prefs ->
                    val others = prefs.records().filterNot { it.sameShelf(record) || it.expired(time) }
                    val updated = if (ids.size <= MAX_ITEMS) listOf(record) + others else others
                    prefs[RECORDS] = Json.encodeToString(updated.take(MAX_RECORDS))
                }
            }
        }

        private fun forget(session: AccountSession) {
            val visible = visibility
            enqueue(session) { removeRecord(session, visible) }
        }

        private suspend fun removeRecord(session: AccountSession, visible: Boolean) {
            store.edit { prefs ->
                val entries = prefs.records()
                val others = entries.filterNot { it.key == key && it.viewer == session.viewerId && it.visibility == visible }
                if (others.size != entries.size) prefs[RECORDS] = Json.encodeToString(others)
            }
        }

        private fun enqueue(session: AccountSession, write: suspend () -> Unit): Deferred<Outcome<Unit>> =
            appScope.async(start = CoroutineStart.UNDISPATCHED) {
                writes.withLock {
                    withContext(dispatcher) {
                        // 关闭后，旧页面既不再保存位置，也不能在续取时清除已有进度。
                        storageOutcomeOf { tokens.commitForSession(session) { if (enabled.first()) write() } }
                    }
                }
            }
    }
}

@Serializable
private data class Record(
    val key: ShelfKey,
    val viewer: Int,
    val visibility: Boolean,
    val anchor: Int,
    val ids: List<Int>,
    val tail: Boundary,
    val savedAt: Long,
) {
    fun matches(session: AccountSession, visible: Boolean, now: Long): Boolean =
        viewer == session.viewerId && visibility == visible && !expired(now)

    fun expired(now: Long): Boolean = isCacheStale(savedAt, CacheTtl.SHELF_BROWSING, now)

    fun sameShelf(other: Record): Boolean = viewer == other.viewer && key.type == other.key.type && key.id == other.key.id
}

@Serializable
private data class Boundary(val offset: Int, val ids: List<Int>, val total: Int, val nextOffset: Int?) {
    // 仅尾部追加作品也会改变 total，上一批顺序与下一游标未变就能照常接上。
    fun matches(page: PagedResult<SubjectBo>): Boolean =
        nextOffset == page.nextOffset && ids == page.items.map { it.id }
}

private fun PagedResult<SubjectBo>.boundary(offset: Int) = Boundary(offset, items.map { it.id }, total, nextOffset)

private fun Preferences.records(): List<Record> = try {
    this[RECORDS]?.let { Json.decodeFromString<List<Record>>(it) }.orEmpty()
} catch (_: SerializationException) {
    emptyList()
}

private val RECORDS = stringPreferencesKey("shelf_browsing_v1")
private const val MAX_RECORDS = 32
private const val MAX_ITEMS = 3000
