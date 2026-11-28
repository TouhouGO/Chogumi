package io.github.touhougo.chogumi.core.data.token

import io.github.touhougo.chogumi.core.data.util.outcomeOf
import io.github.touhougo.chogumi.core.foundation.Failure
import io.github.touhougo.chogumi.core.foundation.FailureException
import io.github.touhougo.chogumi.core.foundation.OAuthError
import io.github.touhougo.chogumi.core.foundation.Outcome
import io.github.touhougo.chogumi.core.network.TokenRefresher
import io.github.touhougo.chogumi.core.network.api.AuthApi
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 401 时的刷新。
 *
 * - 只有令牌端点以 400 / 401 明确拒绝刷新授权才清空会话；其余 4xx 由原请求报告具体原因，网络和服务端故障均保留凭据。
 * - 并发的 401 排队：轮到时当前令牌已经不是挨拒的那张（前一个刚刷新过，或已换号），就不再发刷新请求。
 * - 会话与令牌出自同一个快照（[TokenStore.refreshGrant]），途中换号时刷新结果不写给新账号（[TokenStore.refreshSession]）。
 */
class TokenRefresherImpl(
    private val authApi: AuthApi,
    private val tokenStore: TokenStore,
) : TokenRefresher {

    private val mutex = Mutex()

    override suspend fun refresh(rejectedAccessToken: String?): Boolean = mutex.withLock {
        // 请求没带令牌，挨 401 说明不了令牌过期
        if (rejectedAccessToken == null) return@withLock false
        val grant = tokenStore.refreshGrant() ?: return@withLock false
        if (grant.accessToken != rejectedAccessToken) return@withLock grant.accessToken != null
        when (val result = outcomeOf { authApi.refresh(grant.refreshToken) }) {
            is Outcome.Success -> tokenStore.refreshSession(grant.session, result.value.accessToken, result.value.refreshToken)
            is Outcome.Failed -> {
                val failure = result.failure
                if (failure.rejectsRefreshToken()) {
                    tokenStore.clear(grant.session)
                } else if (failure is Failure.Http && failure.status in 400..499) {
                    tokenStore.requireCurrent(grant.session)
                    throw FailureException(failure)
                }
                false
            }
        }
    }
}

private fun Failure.rejectsRefreshToken(): Boolean = this is Failure.Http && status in 400..401 && oauth == OAuthError.INVALID_GRANT
