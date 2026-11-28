package io.github.touhougo.chogumi.core.data.repository

import io.github.touhougo.chogumi.core.foundation.Failure
import io.github.touhougo.chogumi.core.foundation.RejectReason
import io.github.touhougo.chogumi.core.foundation.oauthCallbackFailure
import io.github.touhougo.chogumi.core.data.token.AccountSession
import io.github.touhougo.chogumi.core.data.token.OAuthStateMatch
import io.github.touhougo.chogumi.core.data.token.TokenStore
import io.github.touhougo.chogumi.core.data.util.outcomeOf
import io.github.touhougo.chogumi.core.data.util.recoverStorageReads
import io.github.touhougo.chogumi.core.data.util.storageOutcomeOf
import io.github.touhougo.chogumi.core.data.web.WebSessionRepository
import io.github.touhougo.chogumi.core.foundation.Outcome
import io.github.touhougo.chogumi.core.model.SessionState
import io.github.touhougo.chogumi.core.model.SignedInAccount
import io.github.touhougo.chogumi.core.network.api.AuthApi
import io.github.touhougo.chogumi.core.network.api.UserApi
import io.github.touhougo.chogumi.core.network.api.WebLoginApi
import io.github.touhougo.chogumi.core.network.api.WebLoginAttempt
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 一次账号密码登录（不透明）：网页登录途中的状态留在数据层，界面只把它原样交回 [AuthRepository]。 */
class LoginAttempt internal constructor(internal val web: WebLoginAttempt)

/** 账号密码登录的一张验证码图（GIF），连同它所属的那次登录：提交时把 [attempt] 交回 [AuthRepository.loginWithPassword]。 */
class PasswordCaptcha(val attempt: LoginAttempt, val image: ByteArray)

/** 等待交给登录页的一次失败；原因相同的两次失败也有不同身份。 */
class PendingLoginFailure internal constructor(val reason: Failure)

/** 本地会话唯一来源；初始化失败与确认游客严格区分，业务网络不阻塞启动。 */
class AuthRepository(
    private val authApi: AuthApi,
    private val userApi: UserApi,
    private val webLoginApi: WebLoginApi,
    private val webSessions: WebSessionRepository,
    private val tokenStore: TokenStore,
    private val scope: CoroutineScope,
) {
    private val _sessionState = MutableStateFlow<SessionState>(SessionState.Initializing)
    val sessionState: StateFlow<SessionState> = _sessionState.asStateFlow()
    private val _isLoggedIn = MutableStateFlow(false)
    val isLoggedIn: StateFlow<Boolean> = _isLoggedIn.asStateFlow()
    private val _loginProcessing = MutableStateFlow(false)
    val loginProcessing: StateFlow<Boolean> = _loginProcessing.asStateFlow()
    /** 当前待交付的失败，开始登录或登出时清空；登录页通过 [claimLoginError] 取走。 */
    private val _loginError = MutableStateFlow<PendingLoginFailure?>(null)
    val loginError: StateFlow<PendingLoginFailure?> = _loginError.asStateFlow()
    private val initializationMutex = Mutex()
    private val loginMutex = Mutex()
    private val oauthStateMutex = Mutex()
    private class LoginRound(var browserState: String?)
    private enum class CallbackPrecheck { IGNORE, MISMATCH, CHECK_STORE }
    private val restoredRound = LoginRound(null)
    private val statePrefix = "${UUID.randomUUID()}."
    @Volatile private var round = restoredRound

    fun claimLoginError(pending: PendingLoginFailure): Boolean = _loginError.compareAndSet(pending, null)

    @Synchronized
    private fun beginRound(browserState: String? = null): LoginRound {
        val next = LoginRound(browserState)
        round = next
        _loginError.value = null
        return next
    }

    @Synchronized
    private fun isActiveBrowserRound(owner: LoginRound, state: String): Boolean =
        owner === round && owner.browserState == state

    @Synchronized
    private fun currentBrowserState(): String? = round.browserState

    @Synchronized
    private fun clearPendingBrowserState() {
        round.browserState = null
    }

    @Synchronized
    private fun precheckCallbackState(owner: LoginRound, state: String): CallbackPrecheck {
        if (_sessionState.value !is SessionState.Unauthenticated || owner !== round) return CallbackPrecheck.IGNORE
        if (owner === restoredRound) return CallbackPrecheck.CHECK_STORE
        val expected = owner.browserState ?: return CallbackPrecheck.IGNORE
        if (expected == state) return CallbackPrecheck.CHECK_STORE
        return if (state.startsWith(statePrefix)) CallbackPrecheck.IGNORE else CallbackPrecheck.MISMATCH
    }

    @Synchronized
    private fun finishCallbackMatch(owner: LoginRound): Boolean {
        if (_sessionState.value !is SessionState.Unauthenticated || owner !== round) return false
        owner.browserState = null
        _loginError.value = null
        return true
    }

    @Synchronized
    private fun updateLoginError(owner: LoginRound, reason: Failure?): Boolean {
        if (owner !== round) return false
        _loginError.value = reason?.let(::PendingLoginFailure)
        return true
    }

    /** 离开登录流程时使在途结果失去提示资格；只清本次浏览器授权，不动随后发起的授权。 */
    @Synchronized
    fun abandonLogin() {
        val hadPending = round === restoredRound || round.browserState != null
        beginRound()
        if (hadPending) scope.launch(start = CoroutineStart.UNDISPATCHED) {
            storageOutcomeOf {
                oauthStateMutex.withLock {
                    if (currentBrowserState() == null) tokenStore.clearOAuthState()
                }
            }
        }
    }

    init {
        scope.launch {
            // 凭证读不出：报成启动失败，退避后接着跟（跟随停了，刷新令牌被拒时清掉的凭证就到不了登录状态）
            tokenStore.sessionFlow.catch { e ->
                setState(SessionState.InitializationError)
                throw e
            }.recoverStorageReads().collect { session ->
                // 启动还没读完、或读失败之后：只由 ensureInitialized 定状态（它还要清掉登录到一半留下的令牌），这里不抢先。
                val state = _sessionState.value
                if (state != SessionState.Initializing && state != SessionState.InitializationError && !_loginProcessing.value) {
                    // 这一拍已被后一次写入盖掉时 commit 会抛（取消的子类），不接住收集器就悄悄停了：丢掉，下一拍照常同步
                    outcomeOf { tokenStore.commitForSession(session) { setState(session.toState()) } }
                }
            }
        }
    }

    suspend fun ensureInitialized() = initializationMutex.withLock {
        if (_sessionState.value != SessionState.Initializing &&
            _sessionState.value !is SessionState.InitializationError) return@withLock
        val initialized = outcomeOf {
            val session = tokenStore.session()
            // 有令牌却没有账号信息：上次登录在途中被打断（进程被杀）。按未登录处理并清掉残留令牌，
            // 否则每次启动都卡在「登录信息不完整」，重试也走不出去。
            if (session.hasToken && !session.authenticated) {
                tokenStore.clear(session)
                setState(SessionState.Unauthenticated)
                return@withLock
            }
            tokenStore.commitForSession(session) { setState(session.toState()) }
        }
        // 换了号：登录 / 登出已抢先完成，下次调用可以读取新的本地状态。
        if (initialized is Outcome.Failed && initialized.failure != Failure.SessionChanged) setState(SessionState.InitializationError)
    }

    /** 后台读取的操作归属：恢复本机会话后捕获一次，游客也是明确的会话；读不出来是本机存储失败。 */
    suspend fun currentSession(): Outcome<AccountSession> = storageOutcomeOf {
        ensureInitialized()
        tokenStore.session()
    }

    /** 只提交本机结果：归属校验与提交共用会话写锁，不在这里等待网络。 */
    suspend fun <T> withSession(session: AccountSession, block: suspend () -> T): T =
        tokenStore.commitForSession(session, block)

    /** 只有令牌与账号信息都齐才算登录；登录途中（令牌已写、账号信息未到）不算。 */
    private fun AccountSession.toState(): SessionState =
        if (authenticated) SessionState.Authenticated(SignedInAccount(userId!!, username!!)) else SessionState.Unauthenticated

    private fun setState(state: SessionState) {
        _sessionState.value = state
        _isLoggedIn.value = state is SessionState.Authenticated
    }

    /** 每次浏览器授权发独立的随机 state。同进程前缀只用来静默丢弃过期回调；授权始终取决于一次性核对完整的持久 state。 */
    suspend fun buildAuthorizeUrl(): String {
        val state = "$statePrefix${UUID.randomUUID()}"
        val owner = beginRound(state)
        oauthStateMutex.withLock {
            if (isActiveBrowserRound(owner, state)) tokenStore.saveOAuthState(state)
        }
        return authApi.authorizeUrl(state)
    }

    /**
     * 账号密码登录的一张新验证码。[attempt] 是这张图要接着用的那次登录；为 null 时先打开网站登录页，开始新的一次
     * （头一回，或上次没登录上：网站要的是新的一次）。
     */
    suspend fun passwordCaptcha(attempt: LoginAttempt?): Outcome<PasswordCaptcha> = outcomeOf {
        val current = attempt ?: LoginAttempt(webLoginApi.start())
        PasswordCaptcha(current, webLoginApi.captcha(current.web))
    }

    /**
     * 账号密码登录：提交网站的登录表单，再用登录后的网页会话替用户授权本应用、换令牌。
     * 成功后令牌与网页会话（Cookie）都存下，结果与失败原因同其他登录方式（[isLoggedIn] / [loginError]）。
     * 授权在应用内直接完成，不经浏览器回调，所以 state 不必存下核对。
     */
    suspend fun loginWithPassword(attempt: LoginAttempt, email: String, password: String, captcha: String): Boolean {
        val owner = beginRound()
        return loginMutex.withLock {
            login(owner, withWeb = attempt.web) {
                webLoginApi.signIn(attempt.web, email, password, captcha)
                val code = webLoginApi.authorize(attempt.web, authApi.authorizeUrl(UUID.randomUUID().toString()))
                val before = tokenStore.session()
                val token = authApi.exchangeCode(code)
                tokenStore.requireCurrent(before)
                tokenStore.beginSession(token.accessToken, token.refreshToken)
            }
        }
    }

    /**
     * 浏览器 OAuth 回调交到这里：在 App 级作用域里换令牌。回调到达的时刻正是旋转、切深浅色最常见的时候，
     * 界面重建不会打断这次登录；结果照常由 [sessionState] / [loginError] 给出。本机写入（核对并消耗 state）抛了也只记为登录失败，
     * 不冲出 [scope]（它没有异常处理器）。
     */
    fun handleCallback(code: String, state: String) {
        scope.launch { onCallback(code, state) }
    }

    internal suspend fun onCallback(code: String, state: String): Boolean {
        val owner = round
        return loginMutex.withLock {
            // 核对 state 与换令牌同在登录权里：等着的回调核对时，前一次登录已经结束、作废了它之前和途中发起的授权（见 [login]）。
            if (!verifyCallbackState(owner, state)) return@withLock false
            login(owner) {
                val before = tokenStore.session()
                val token = authApi.exchangeCode(code)
                tokenStore.requireCurrent(before)
                tokenStore.beginSession(token.accessToken, token.refreshToken)
            }
        }
    }

    /**
     * 浏览器 OAuth 回调带回错误参数时交到这里：在 App 级作用域里核对并消费 state 后记为登录失败，
     * 防止伪造或过期的深链冒充授权失败；本机读写失败同样收成登录失败，不冲出 [scope]。
     */
    fun handleCallbackError(error: String, state: String) {
        scope.launch { onCallbackError(error, state) }
    }

    internal suspend fun onCallbackError(error: String, state: String) {
        val owner = round
        loginMutex.withLock {
            if (verifyCallbackState(owner, state)) updateLoginError(owner, oauthCallbackFailure(error))
        }
    }

    private suspend fun verifyCallbackState(owner: LoginRound, state: String): Boolean {
        ensureInitialized()
        return oauthStateMutex.withLock {
            when (precheckCallbackState(owner, state)) {
                CallbackPrecheck.IGNORE -> false
                CallbackPrecheck.MISMATCH -> {
                    updateLoginError(owner, Failure.Rejected(RejectReason.LOGIN_CALLBACK_MISMATCH))
                    false
                }
                CallbackPrecheck.CHECK_STORE -> when (val stored = storageOutcomeOf { tokenStore.consumeOAuthState(state) }) {
                    is Outcome.Success -> when (stored.value) {
                        OAuthStateMatch.MATCHED -> finishCallbackMatch(owner)
                        OAuthStateMatch.MISMATCH -> {
                            updateLoginError(owner, Failure.Rejected(RejectReason.LOGIN_CALLBACK_MISMATCH))
                            false
                        }
                        OAuthStateMatch.NO_PENDING -> false
                    }
                    is Outcome.Failed -> {
                        updateLoginError(owner, stored.failure)
                        false
                    }
                }
            }
        }
    }

    suspend fun loginWithToken(token: String): Boolean {
        if (token.isBlank()) return false
        val owner = beginRound()
        return loginMutex.withLock { login(owner) { tokenStore.beginSession(token.trim()) } }
    }

    /**
     * [withWeb]：同时拿网页会话的那次网页登录。它的 Cookie 在 [begin] 提交登录表单之后才齐，所以账号信息到齐后才从它取出、
     * 随会话存下。
     *
     * 每种登录（账号密码、浏览器回调、令牌）都经过这里，且都在 [loginMutex] 里：这次尝试结束时（成败、取消都算）作废还没回来的
     * 浏览器授权——它们发起在这次尝试之前或途中，迟到的回调不能再覆盖这次的结果。
     */
    private suspend fun login(owner: LoginRound, withWeb: WebLoginAttempt? = null, begin: suspend () -> AccountSession): Boolean {
        _loginProcessing.value = true
        var pending: AccountSession? = null
        var outcome: Outcome<Unit>? = null
        try {
            outcome = outcomeOf {
                val session = begin().also { pending = it }
                val me = userApi.getMe(tokenStore.tokenFor(session))
                val completed = tokenStore.completeSession(session, me.id, me.username).also { pending = it }
                if (withWeb != null) webSessions.save(completed, withWeb.session)
                tokenStore.commitForSession(completed) { setState(completed.toState()) }
            }
            (outcome as? Outcome.Failed)?.let { updateLoginError(owner, it.failure) }
            return outcome is Outcome.Success
        } finally {
            clearPendingBrowserState()
            try {
                // 没登成就清掉写了一半的令牌：失败时，以及途中被取消时（outcome 还是 null）。换了号时令牌已归新的那次登录，不动。
                // 取消时协程已停，清理放在 NonCancellable 里才做得完。
                val failure = (outcome as? Outcome.Failed)?.failure
                val cleaned = withContext(NonCancellable) {
                    storageOutcomeOf {
                        if (outcome == null || (failure != null && failure != Failure.SessionChanged)) {
                            pending?.let { tokenStore.clear(it) }
                        }
                    }
                }
                val synced = outcomeOf {
                    // 本机一次写入；写不进去和下面的同步一样按本地存储出错处理。取消时也要做完，否则旧授权还能回来。
                    withContext(NonCancellable) {
                        oauthStateMutex.withLock {
                            if (currentBrowserState() == null) tokenStore.clearOAuthState()
                        }
                    }
                    val current = tokenStore.session()
                    tokenStore.commitForSession(current) { setState(current.toState()) }
                }
                // 换了号：随后的 sessionFlow 负责同步最新身份。
                if (cleaned is Outcome.Failed) {
                    updateLoginError(owner, cleaned.failure)
                    setState(SessionState.InitializationError)
                } else if (synced is Outcome.Failed && synced.failure != Failure.SessionChanged) {
                    setState(SessionState.InitializationError)
                }
            } finally {
                _loginProcessing.value = false
            }
        }
    }

    suspend fun logout() {
        tokenStore.clear()
        // 收藏按 accountId 隔离，登出不删除任何账户的持久缓存。
        setState(SessionState.Unauthenticated)
        beginRound()
    }
}
