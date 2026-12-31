package sh.belfry.core.engine

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import sh.belfry.core.dm.GiftWrap
import kotlin.test.Test
import kotlin.test.assertTrue

/** A refused private message, kept for Try again: the account opens with it at the next start (it did not, up to v0.30.0). */
class RefusedKeptTest : PrivateGroupSessions() {
    @Test fun theAccountOpensAndItCanBeTriedAgain() = runBlocking<Unit> {
        val r = GiftWrap.rumor(14, account.pubkey, listOf(listOf("p", bob.pubkey)), "refused", now())
        store.set("dm-refused", buildJsonObject {
            put(r.id, buildJsonObject { put("rumor", r.toJson()); put("to", JsonArray(listOf(JsonPrimitive(bob.pubkey)))); put("self", JsonPrimitive(true)); put("conv", JsonPrimitive("n:" + bob.pubkey)) })
        }.toString())
        assertTrue(phoneStarts(dead = true).dmCanRetry(r.id))
    }
}
