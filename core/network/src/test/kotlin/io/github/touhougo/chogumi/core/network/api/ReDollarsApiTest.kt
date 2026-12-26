package io.github.touhougo.chogumi.core.network.api

import io.github.touhougo.chogumi.core.foundation.FailureException
import io.github.touhougo.chogumi.core.network.createWebHttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class ReDollarsApiTest {
    @Test
    fun oauthExchangesOnlyWithComponentAndRejectsOtherAccounts() = runBlocking {
        val client = createWebHttpClient(MockEngine { req ->
            assertEquals("rd.ry.mk", req.url.host)
            assertNull(req.headers[HttpHeaders.Cookie])
            when (req.url.encodedPath) {
                "/api/v1/auth/token-login" -> {
                    assertNull(req.headers[HttpHeaders.Authorization])
                    assertEquals("""{"token":"popup"}""", req.body.toByteArray().decodeToString())
                    respond("""{"status":true,"user":{"id":42},"token":"fixture"}""")
                }
                "/api/v1/auth/me" -> {
                    assertEquals("Bearer fixture", req.headers[HttpHeaders.Authorization])
                    respond("""{"status":true,"user":{"id":"42","nickname":"昵称"}}""")
                }
                else -> error("unexpected route")
            }
        }, emptyList())
        client.use {
            val api = ReDollarsApi(it)
            assertFailsWith<FailureException> { api.exchange("popup", 7) }
            assertEquals("昵称", api.authorize(api.exchange("popup", 42), 42))
        }
    }

    @Test
    fun presenceIsAnonymousByDefaultAndSupportsSnapshotAndUpdates() {
        assertNull(presenceJoin(null))
        assertNull(presenceJoin(0))
        assertEquals("""{"type":"join","user":{"id":"42"}}""", presenceJoin(42))
        assertEquals(mapOf(7 to true, 8 to false), presenceChanges(
            """{"type":"presence_result","users":[{"id":"7","active":true},{"id":8,"active":false}]}""",
        ))
        assertEquals(mapOf(7 to false), presenceChanges("""{"type":"presence_update","user":{"id":"7","active":false}}"""))
        assertTrue(presenceChanges("not-json").isEmpty())
    }

    @Test
    fun editAndWithdrawUseComponentIdentityAndOnlyComponentAuthorization() = runBlocking {
        val methods = mutableListOf<String>()
        val client = createWebHttpClient(MockEngine { req ->
            assertEquals("rd.ry.mk", req.url.host)
            assertEquals("/api/v1/messages/31", req.url.encodedPath)
            assertNull(req.headers[HttpHeaders.Cookie])
            assertEquals("Bearer fixture", req.headers[HttpHeaders.Authorization])
            methods.add(req.method.value)
            if (req.method.value == "PUT") assertEquals("""{"content":"新正文"}""", req.body.toByteArray().decodeToString())
            respond("""{"status":true}""")
        }, emptyList())
        client.use {
            val api = ReDollarsApi(it)
            assertFailsWith<FailureException> { api.edit(31, " ", "fixture") }
            api.edit(31, " 新正文 ", "fixture")
            api.withdraw(31, "fixture")
            assertEquals(listOf("PUT", "DELETE"), methods)
        }
    }

    @Test
    fun componentUsesItsOwnIDsWithoutBangumiCredentials() = runBlocking {
        val client = createWebHttpClient(MockEngine { req ->
            assertEquals("rd.ry.mk", req.url.host)
            assertNull(req.headers[HttpHeaders.Cookie])
            when (req.url.encodedPath) {
                "/api/v1/messages" -> {
                    assertNull(req.headers[HttpHeaders.Authorization])
                    assertEquals("55", req.url.parameters["before_id"])
                    respond("""[{"id":33,"bangumi_id":"00123","uid":"0","timestamp":"22","message":"[quote=4][/quote]好","reply_to_id":4,"reactions":[{"emoji":"👀","user_id":42},{"emoji":"(bgm63)","user_id":"32","nickname":"青柠","avatar":"000/32.jpg"}]}]""")
                }
                "/api/v1/auth/me" -> {
                    assertEquals("Bearer fixture", req.headers[HttpHeaders.Authorization])
                    respond("""{"status":true,"user":{"id":"42","nickname":"昵称"}}""")
                }
                else -> error("unexpected path")
            }
        }, emptyList())
        client.use {
            val api = ReDollarsApi(it)
            val row = api.timeline(null, 55).single()
            assertEquals("00123", row.id)
            assertEquals(33L, row.roomId)
            assertEquals(0, row.uid)
            assertEquals(4L, row.replyTo)
            assertEquals("👀", row.reactions[42]?.code)
            assertEquals("(bgm63)", row.reactions[32]?.code)
            assertEquals("青柠", row.reactions[32]?.nickname)
            assertEquals("000/32.jpg", row.reactions[32]?.avatar)
            assertEquals("昵称", api.authorize("fixture", 42))
            assertFailsWith<FailureException> { api.authorize("fixture", 7) }
        }
        Unit
    }

    @Test
    fun mediaAndReactionsStayOnTheirOwnHosts() = runBlocking {
        val client = createWebHttpClient(MockEngine { req ->
            assertNull(req.headers[HttpHeaders.Cookie])
            when (req.url.encodedPath) {
                "/api/v1/messages/33/reactions" -> {
                    assertEquals("rd.ry.mk", req.url.host)
                    assertEquals("Bearer fixture", req.headers[HttpHeaders.Authorization])
                    val body = Json.parseToJsonElement(req.body.toByteArray().decodeToString()).jsonObject
                    assertEquals("(bgm67)", body["emoji"]?.jsonPrimitive?.content)
                    respond("""{"status":true,"action":"add"}""")
                }
                "/api/upload/file" -> {
                    assertEquals("up.ry.mk", req.url.host)
                    assertNull(req.headers[HttpHeaders.Authorization])
                    respond("""{"status":true,"data":{"url":"/clip.m4a"}}""")
                }
                "/clip.m4a" -> {
                    assertNull(req.headers[HttpHeaders.Authorization])
                    respond("sample")
                }
                else -> error("未预期的请求")
            }
        }, emptyList())
        client.use {
            val api = ReDollarsApi(it)
            api.react(33, 42, "用户", "(bgm67)", "fixture")
            assertEquals("[audio]https://up.ry.mk/clip.m4a[/audio]", api.upload(byteArrayOf(1), true, "fixture"))
            assertEquals("sample", api.voice("https://up.ry.mk/clip.m4a").decodeToString())
            assertFailsWith<FailureException> { api.voice("https://other.example/clip.m4a") }
        }
        Unit
    }

    @Test
    fun malformedBatchNeverLooksLikeNoUpdates() {
        assertTrue(dollarsRowsOf("null").isEmpty())
        for (value in listOf("null", "<html>", """{"status":false}""", """[{"id":12,"uid":42,"message":"ok"}]""")) {
            assertFailsWith<FailureException> { dollarsRowsOf(value, component = true) }
        }
    }
}
