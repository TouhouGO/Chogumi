package io.github.touhougo.chogumi.core.network.api

import io.github.touhougo.chogumi.core.foundation.BGM_SITE
import io.github.touhougo.chogumi.core.network.AuthConfig
import io.github.touhougo.chogumi.core.network.NEXT_API_HOST
import io.github.touhougo.chogumi.core.network.model.TokenRequestDto
import io.github.touhougo.chogumi.core.network.model.TokenResponseDto
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import java.net.URLEncoder

/** OAuth token 端点（已实测：JSON 请求体，字段 client_id/client_secret/...） */
class AuthApi(
    private val client: HttpClient,
    private val config: AuthConfig,
) {

    /** OAuth 授权页地址（浏览器登录与账号密码登录共用）；[state] 由调用方生成，放在末尾供回调核对。 */
    fun authorizeUrl(state: String): String = AUTHORIZE_ENDPOINT +
        "?client_id=${config.clientId}&response_type=code" +
        "&redirect_uri=${URLEncoder.encode(config.redirectUri, "UTF-8")}" +
        "&scope=${URLEncoder.encode(OAUTH_SCOPE, "UTF-8")}&state=$state"

    /** 授权码换取 token */
    suspend fun exchangeCode(code: String): TokenResponseDto =
        client.post("$NEXT_API_HOST$TOKEN_PATH") {
            contentType(ContentType.Application.Json)
            setBody(
                TokenRequestDto(
                    clientId = config.clientId,
                    clientSecret = config.clientSecret,
                    grantType = "authorization_code",
                    code = code,
                    redirectUri = config.redirectUri,
                )
            )
        }.body()

    /** 用 refresh_token 换新 token。bgm.tv 的授权文档把 redirect_uri 列为刷新的必填参数，和换授权码时同一个值。 */
    suspend fun refresh(refreshToken: String): TokenResponseDto =
        client.post("$BGM_SITE$TOKEN_PATH") {
            contentType(ContentType.Application.Json)
            setBody(
                TokenRequestDto(
                    clientId = config.clientId,
                    clientSecret = config.clientSecret,
                    grantType = "refresh_token",
                    refreshToken = refreshToken,
                    redirectUri = config.redirectUri,
                )
            )
        }.body()
}

/** OAuth 授权页的路径：浏览器登录打开它，账号密码登录在网页会话里提交它的表单（WebLoginApi）。 */
internal const val AUTHORIZE_PATH = "/oauth/authorize"
internal const val AUTHORIZE_ENDPOINT = "$NEXT_API_HOST$AUTHORIZE_PATH"
private const val TOKEN_PATH = "/oauth/access_token"

/**
 * 新站授权页按半角逗号切分权限（缺省的 `EpochDefaultScope` 不含 `write:topic`）；
 * 应用不调用维基接口，不请求 `read:wiki` 与 `write:wiki`。
 */
private const val OAUTH_SCOPE =
    "read:collection,write:collection,read:indices,write:indices,read:topic,write:topic," +
        "read:relationship,write:relationship,read:notify,write:notify,read:user,write:user"
