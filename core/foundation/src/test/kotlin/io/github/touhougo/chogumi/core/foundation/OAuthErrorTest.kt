package io.github.touhougo.chogumi.core.foundation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OAuthErrorTest {

    @Test
    fun `OAuthError 识别标准错误码与新站 Fastify 错误码且不区分大小写`() {
        assertEquals(OAuthError.INVALID_GRANT, OAuthError.of("invalid_grant"))
        assertEquals(OAuthError.INVALID_GRANT, OAuthError.of("INVALID_AUTHORIZATION_CODE"))
        assertEquals(OAuthError.INVALID_GRANT, OAuthError.of("invalid_refresh_token"))
        assertEquals(OAuthError.INVALID_CLIENT, OAuthError.of("INVALID_CLIENT_ID"))
        assertEquals(OAuthError.INVALID_CLIENT, OAuthError.of("INVALID_CLIENT_SECRET"))
        assertEquals(OAuthError.INVALID_CLIENT, OAuthError.of("APP_NONEXISTENCE"))
        assertEquals(OAuthError.INVALID_REQUEST, OAuthError.of("REDIRECT_URI_MISMATCH"))
        assertEquals(OAuthError.INVALID_REQUEST, OAuthError.of("INVALID_RESPONSE_TYPE"))
        assertEquals(OAuthError.INVALID_REQUEST, OAuthError.of("MISSING_AUTHORIZATION_CODE"))
        assertEquals(OAuthError.INVALID_REQUEST, OAuthError.of("MISSING_REFRESH_TOKEN"))
        assertEquals(OAuthError.INVALID_REQUEST, OAuthError.of("INVALID_GRANT_TYPE"))
        assertEquals(OAuthError.ACCESS_DENIED, OAuthError.of("ACCESS_DENIED"))
        assertNull(OAuthError.of("invalid_scope"))
        assertNull(OAuthError.of(null))
    }

    @Test
    fun `oauthCallbackFailure 只将有专门文案的 OAuth 错误码映射为 Http_其余落回 BadResponse`() {
        assertEquals(Failure.Http(403, OAuthError.ACCESS_DENIED), oauthCallbackFailure("access_denied"))
        assertEquals(Failure.Http(400, OAuthError.INVALID_CLIENT), oauthCallbackFailure("invalid_client"))
        assertEquals(Failure.Http(400, OAuthError.INVALID_GRANT), oauthCallbackFailure("invalid_grant"))
        assertEquals(Failure.BadResponse, oauthCallbackFailure("invalid_request"))
        assertEquals(Failure.BadResponse, oauthCallbackFailure("unauthorized"))
        assertEquals(Failure.BadResponse, oauthCallbackFailure("invalid_scope"))
        assertEquals(Failure.BadResponse, oauthCallbackFailure(null))
    }
}
