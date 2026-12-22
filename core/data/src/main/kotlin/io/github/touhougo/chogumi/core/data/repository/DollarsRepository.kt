package io.github.touhougo.chogumi.core.data.repository

import io.github.touhougo.chogumi.core.common.bbcode.bbcodeOfHtml
import io.github.touhougo.chogumi.core.data.token.TokenStore
import io.github.touhougo.chogumi.core.data.token.authenticatedOutcomeIn
import io.github.touhougo.chogumi.core.data.util.outcomeOf
import io.github.touhougo.chogumi.core.data.web.WebSessionRepository
import io.github.touhougo.chogumi.core.foundation.Outcome
import io.github.touhougo.chogumi.core.model.BgmWeb
import io.github.touhougo.chogumi.core.model.DollarsHistory
import io.github.touhougo.chogumi.core.model.DollarsMessage
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** 一个页面实例绑定一个账号世代。没有短信收件人、草稿、未读计数或磁盘缓存。 */
interface DollarsRoom {
    suspend fun read(previous: DollarsHistory): Outcome<DollarsHistory>
    suspend fun post(message: String): Outcome<Unit>
}

class DollarsRepository(
    private val tokens: TokenStore,
    private val web: WebSessionRepository,
    private val computation: CoroutineDispatcher,
) : DollarsRoom {
    private val owner = tokens.captureSession()

    override suspend fun read(previous: DollarsHistory): Outcome<DollarsHistory> =
        tokens.authenticatedOutcomeIn(owner) { session, _ ->
            outcomeOf {
                val rows = web.dollars(session, previous.since)
                withContext(computation) {
                    previous.merge(rows.map { row ->
                        DollarsMessage(
                            id = row.id,
                            uid = row.uid,
                            nickname = row.nickname,
                            avatar = BgmWeb.dollarsAvatar(row.avatar),
                            timestamp = row.timestamp,
                            body = if (row.isHtml) bbcodeOfHtml(row.message) else row.message,
                            mine = row.uid == session.userId,
                        )
                    })
                }
            }
        }

    override suspend fun post(message: String): Outcome<Unit> = tokens.authenticatedOutcomeIn(owner) { session, _ ->
        outcomeOf { web.postDollars(session, message) }
    }
}
