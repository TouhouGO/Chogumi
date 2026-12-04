package io.github.touhougo.chogumi.core.ui.common.navigation

import androidx.annotation.StringRes
import io.github.touhougo.chogumi.core.res.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate

/** 社区 tab 的三页：「小组」在前（默认），「超展开」居中，「动态」在后。 */
enum class CommunityPage(@param:StringRes val labelRes: Int) {
    GROUPS(R.string.community_page_groups),
    RAKUEN(R.string.community_page_rakuen),
    FEED(R.string.timeline_title),
}

/**
 * 「从别处进入社区指定页」请求的唯一真源，属于导航状态，与 [AppNavigator] 同处。
 *
 * 只有 app 的路由接线（`appEntries`）[open]：首页点了好友在看或动态入口以语义回调交给它，
 * 它在同一处写请求并切到社区 tab；社区页（`CommunityViewModel`）在建页时或运行中经 [take] 原子取走并切换，
 * 取走之后清掉，回到社区页或重建时不再重放。
 */
class CommunityEntryRequests {
    private val _pending = MutableStateFlow<CommunityPage?>(null)
    val pending: StateFlow<CommunityPage?> = _pending.asStateFlow()

    fun open(page: CommunityPage) {
        _pending.value = page
    }

    /** 原子取走并清掉待处理的入口请求：同一请求只消费一次。 */
    fun take(): CommunityPage? = _pending.getAndUpdate { null }
}
