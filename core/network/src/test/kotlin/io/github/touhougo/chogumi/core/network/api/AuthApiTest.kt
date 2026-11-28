package io.github.touhougo.chogumi.core.network.api

import io.github.touhougo.chogumi.core.foundation.Failure
import io.github.touhougo.chogumi.core.foundation.OAuthError
import io.github.touhougo.chogumi.core.network.AuthConfig
import io.github.touhougo.chogumi.core.network.createTokenHttpClient
import io.github.touhougo.chogumi.core.network.toFailure
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.ClientRequestException
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class AuthApiTest {

    private val config = AuthConfig(
        clientId = "bgmtest",
        clientSecret = "secret",
        redirectUri = "chogumi://oauth/callback",
    )

    private val tokenJson =
        """{"access_token":"at123","expires_in":1209600,"token_type":"Bearer",
            "scope":"read:user write:user","refresh_token":"rt456","user_id":"42"}"""

    private fun makeApi(status: HttpStatusCode, content: String): Pair<AuthApi, MockEngine> {
        val engine = MockEngine {
            respond(
                content = content,
                status = status,
                headers = headersOf("Content-Type", ContentType.Application.Json.toString()),
            )
        }
        val client = createTokenHttpClient("test", engine, customizers = emptyList())
        return AuthApi(client, config) to engine
    }

    @Test
    fun `授权码换 token 请求路径与响应解析`() = runTest {
        val (api, engine) = makeApi(HttpStatusCode.OK, tokenJson)
        val result = api.exchangeCode("the_code")
        assertEquals("at123", result.accessToken)
        assertEquals("rt456", result.refreshToken)
        assertEquals(1209600, result.expiresIn)
        assertEquals("read:user write:user", result.scope)
        assertEquals("42", result.userId)
        val request = engine.requestHistory.single()
        assertEquals("next.bgm.tv", request.url.host)
        assertEquals("/oauth/access_token", request.url.encodedPath)
    }

    @Test
    fun `授权页地址_路径与参数`() {
        val (api, _) = makeApi(HttpStatusCode.OK, tokenJson)
        val raw = api.authorizeUrl("st-1")
        val url = io.ktor.http.Url(raw)
        assertEquals("next.bgm.tv", url.host)
        assertEquals("/oauth/authorize", url.encodedPath)
        assertEquals("bgmtest", url.parameters["client_id"])
        assertEquals("code", url.parameters["response_type"])
        assertEquals("chogumi://oauth/callback", url.parameters["redirect_uri"])
        assertEquals(
            "read:collection,write:collection,read:indices,write:indices,read:topic,write:topic," +
                "read:relationship,write:relationship,read:notify,write:notify,read:user,write:user",
            url.parameters["scope"],
        )
        assertEquals("st-1", url.parameters["state"])
        assertEquals("st-1", raw.substringAfter("state="))
    }

    @Test
    fun `refresh 请求带齐文档要求的参数`() = runTest {
        val (api, engine) = makeApi(HttpStatusCode.OK, tokenJson)
        api.refresh("old_rt")
        val request = engine.requestHistory.single()
        assertEquals("next.bgm.tv", request.url.host)
        assertEquals("/oauth/access_token", request.url.encodedPath)
        val body = Json.parseToJsonElement(request.body.toByteArray().decodeToString()).jsonObject
        assertEquals("refresh_token", body["grant_type"]?.jsonPrimitive?.content)
        assertEquals("bgmtest", body["client_id"]?.jsonPrimitive?.content)
        assertEquals("secret", body["client_secret"]?.jsonPrimitive?.content)
        assertEquals("old_rt", body["refresh_token"]?.jsonPrimitive?.content)
        assertEquals("chogumi://oauth/callback", body["redirect_uri"]?.jsonPrimitive?.content)
    }

    @Test
    fun `token 端点 401 抛出客户端异常`() = runTest {
        val (api, _) = makeApi(
            HttpStatusCode.Unauthorized,
            """{"error":"invalid_client","error_description":"bad secret"}""",
        )
        assertFailsWith<ClientRequestException> { api.exchangeCode("code") }
    }

    @Test
    fun `新站 token 端点 400 Fastify 错误体经 toFailure 认出授权失效`() = runTest {
        val (exchangeApi, _) = makeApi(
            HttpStatusCode.BadRequest,
            """{"statusCode":400,"code":"INVALID_AUTHORIZATION_CODE","error":"Bad Request","message":"invalid authorization code"}""",
        )
        val exchangeEx = assertFailsWith<ClientRequestException> { exchangeApi.exchangeCode("expired_code") }
        assertEquals(Failure.Http(400, OAuthError.INVALID_GRANT), exchangeEx.toFailure())

        val (refreshApi, _) = makeApi(
            HttpStatusCode.BadRequest,
            """{"statusCode":400,"code":"INVALID_REFRESH_TOKEN","error":"Bad Request","message":"invalid refresh token"}""",
        )
        val refreshEx = assertFailsWith<ClientRequestException> { refreshApi.refresh("expired_rt") }
        assertEquals(Failure.Http(400, OAuthError.INVALID_GRANT), refreshEx.toFailure())
    }
}
