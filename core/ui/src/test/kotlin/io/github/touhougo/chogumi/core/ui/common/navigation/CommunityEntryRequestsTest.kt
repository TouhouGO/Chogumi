package io.github.touhougo.chogumi.core.ui.common.navigation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CommunityEntryRequestsTest {

    @Test
    fun `请求只消费一次_之后可再次发起`() {
        val requests = CommunityEntryRequests()
        assertNull(requests.pending.value)
        assertNull(requests.take())

        requests.open(CommunityPage.FEED)
        assertEquals(CommunityPage.FEED, requests.pending.value)
        assertEquals(CommunityPage.FEED, requests.take())
        assertNull(requests.pending.value)
        assertNull(requests.take())

        requests.open(CommunityPage.FEED)
        assertEquals(CommunityPage.FEED, requests.take())
    }
}
