package sh.belfry.core.engine

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import sh.belfry.core.model.GiftLink
import sh.belfry.core.model.GiftText
import sh.belfry.core.net.EventsApi
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** EV-120: the links of tickets bought for others are read, and never kept or told. */
class GiftLinksTest : PrivateGroupSessions() {
    private val code = "ABCDEFGHJKLM"
    private fun event(used: Boolean, url: String = "https://example.org/tickets?event=village&invite=$code") = """{"d":"k3x9qa","link":"village","coord":"31923:${"a".repeat(64)}:k3x9qa","group":"ev-k3x9qa","title":"The village",
        "me":{"host":false,"member":true,"gifts":[{"order":"o_secretorder","invites":[
          {"code":"$code","ticket":"day","ticket_title":"Day pass","url":"$url","used":$used,"used_at":${if (used) "\"2026-12-31T10:00:00Z\"" else "null"}},
          {"ticket":"day"}, "x"]}]}}"""
    private fun read(json: String) = EventsApi.parse(Json.parseToJsonElement(json).jsonObject)!!

    @Test fun theyAreReadFromMe() {
        val g = read(event(false)).me!!.gifts.single()
        assertEquals("Day pass", g.title)
        assertTrue(g.secret.startsWith("https://") && !g.used)
        assertEquals("Used on 31 December", GiftText.used(read(event(true)).me!!.gifts.single(), ZoneOffset.UTC))
        // an address that isn't https is no address: its code is what can be handed on
        assertNull(read(event(false, "http://example.org/$code")).me!!.gifts.single().url)
        assertTrue(read(event(false).replace("\"gifts\"", "\"other\"")).me!!.gifts.isEmpty())
    }

    @Test fun theirNumberInWords() {
        fun l(used: Boolean) = GiftLink("c", "Day pass", null, used, null)
        assertEquals("1 link to give away", GiftText.left(listOf(l(false))))
        assertEquals("2 links to give away", GiftText.left(listOf(l(false), l(false))))
        assertEquals("1 of 2 links left to give away", GiftText.left(listOf(l(true), l(false))))
        assertEquals(GiftText.ALL_USED, GiftText.left(listOf(l(true))))
        assertNull(GiftText.order(1, false))
        assertEquals("1 for you, 1 link to give away.", GiftText.order(2, false))
        assertEquals("1 for you, 2 links to give away.", GiftText.order(3, false))
        assertEquals("You have a ticket. These 3 are links to give away.", GiftText.order(3, true))
    }

    /** From the belfry's answer on: the screens have them, the phone's storage and Diagnostics never. */
    @Test fun nothingOfThemIsKeptOrTold() = runBlocking<Unit> {
        val s = started(private = false)
        var used = false
        answers = { p -> if (p.contains("/events/village")) event(used) else null }
        assertEquals(code, s.events.fetch("village").api!!.me!!.gifts.single().code)
        assertEquals(1, s.events.giftLinks("village")!!.count { !it.used })
        used = true // meanwhile: the next look says it, whatever was read a moment ago
        assertTrue(s.events.giftLinks("village")!!.single().used)
        assertTrue(s.events.remote.value["village"]!!.api!!.me!!.gifts.single().used)
        assertTrue(store.written.any { it.contains("The village") }, "the event itself is kept")
        for (secret in listOf(code, "o_secretorder")) {
            assertTrue(store.written.none { it.contains(secret) }, "kept")
            assertFalse(s.diagnostics().contains(secret), "in Diagnostics")
            assertFalse(s.events.remote.value.toString().contains(secret), "in a text of the event")
        }
        answers = null // no answer is no answer, not "no links"
        assertNull(s.events.giftLinks("village"))
    }
}
