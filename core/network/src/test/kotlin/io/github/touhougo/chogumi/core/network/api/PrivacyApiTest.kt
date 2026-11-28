package io.github.touhougo.chogumi.core.network.api

import io.github.touhougo.chogumi.core.foundation.Failure
import io.github.touhougo.chogumi.core.foundation.RejectReason
import io.github.touhougo.chogumi.core.network.testApiClient
import io.github.touhougo.chogumi.core.network.toFailure
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

/** 经真实 PATCH 请求和统一错误映射区分账号限制、令牌权限与未知拒绝。 */
class PrivacyApiTest {

    private suspend fun patchFailure(status: HttpStatusCode, body: String = "{}"): Failure {
        val api = PrivacyApi(
            testApiClient(
                MockEngine {
                    respond(
                        content = body,
                        status = status,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                },
            ),
        )
        return runCatching { api.patchShowNsfw("token-a", value = true) }.exceptionOrNull()!!.toFailure()
    }

    @Test
    fun `403 只有明确拒绝修改 NSFW 偏好才是账号限制`() = runTest {
        val prose = """{"code":"NOT_ALLOWED","error":"Forbidden","message":"you don't have permission to set nsfw subject preference","statusCode":403}"""
        assertEquals(Failure.Rejected(RejectReason.NSFW_SETTING_NOT_ALLOWED), patchFailure(HttpStatusCode.Forbidden, prose))
        assertEquals(Failure.Http(403), patchFailure(HttpStatusCode.Forbidden))
    }

    @Test
    fun `403 缺少令牌权限是授权缺少权限_不当成账号注册未满 60 天`() = runTest {
        val missingScope = """{"code":"NOT_ALLOWED","error":"Forbidden","message":"you don't have permission to write:user","statusCode":403}"""
        assertEquals(Failure.Rejected(RejectReason.TOKEN_SCOPE_MISSING), patchFailure(HttpStatusCode.Forbidden, missingScope))
    }

    @Test
    fun `5xx 原样是服务端故障_由数据层改走网页`() = runTest {
        assertEquals(Failure.Http(500), patchFailure(HttpStatusCode.InternalServerError))
    }

    @Test
    fun `其余 4xx 按状态码`() = runTest {
        assertEquals(Failure.Http(401), patchFailure(HttpStatusCode.Unauthorized))
    }
}
