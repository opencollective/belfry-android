package sh.belfry.core.outbox

import sh.belfry.core.nostr.EventTemplate
import sh.belfry.core.nostr.LocalSigner
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** UI-66 / UI-69: when a send says "Not sent", what "Why" tells, and that its details never carry content or keys. */
class SendWhyTest {
    private val utc = ZoneOffset.UTC
    // 2026-11-30 10:42:00 UTC
    private val wall0 = 1_796_035_320_000L

    @Test
    fun twoTriesThatDidNotGoSayNotSentUntilTryAgain() {
        var now = 0L
        var wall = wall0
        val t = SendTrace({ now }, { wall }, utc)
        t.step("m", "message", "waiting for the relay")
        assertEquals("Sending…", SendState.line(false, 0, t.progress.value["m"], now, true).text)
        now = 2_000; wall += 2_000
        t.end("m", "retry (rate-limited)", left = true, said = "rate-limited: slow down")
        var p = t.progress.value["m"]!!
        assertEquals(1, p.tries)
        assertFalse(p.gaveUp)
        assertEquals("Sending… · try 2", SendState.line(false, 1, p, now, true).text)
        // the second try
        now = 63_000; wall = wall0 + 63_000
        t.step("m", "message", "waiting for the relay")
        p = t.progress.value["m"]!!
        assertTrue(p.trying)
        assertEquals(63_000L, p.tryAt)
        now = 64_000; wall += 1_000
        t.end("m", "retry (rate-limited)", left = true, said = "rate-limited: slow down")
        p = t.progress.value["m"]!!
        assertEquals(2, p.tries)
        assertTrue(p.gaveUp)
        assertEquals(SendLine("Not sent", retry = true), SendState.line(false, 2, p, now, true))
        // the outbox goes on in the background: a third try still says "Not sent"
        now = 94_000
        t.step("m", "message", "waiting for the relay")
        assertEquals("Not sent", SendState.line(false, 2, t.progress.value["m"], now, true).text)
        // Try again: a fresh limit, no longer "Not sent", the tries kept
        t.restart()
        p = t.progress.value["m"]!!
        assertFalse(p.gaveUp)
        assertEquals(0, p.round)
        assertEquals(2, p.tries)
        assertEquals("Sending… · try 3", SendState.line(false, 2, p, now, true).text)
    }

    @Test
    fun aTryPastItsLimitGivesUpAndTwoWrapsInOnePassAreOneTry() {
        var now = 0L
        val t = SendTrace({ now }, { wall0 + now }, utc)
        t.step("d", "DM", "waiting for the relay")
        now = 500
        t.end("d", "OK", left = true)
        now = 600
        t.step("d", "DM", "waiting for the relay")
        now = 700
        t.end("d", "retry (rate-limited)", left = true, said = "rate-limited")
        now = 800
        t.step("d", "DM", "waiting for the relay")
        now = 900
        t.end("d", "retry (rate-limited)", left = true, said = "rate-limited")
        assertEquals(1, t.progress.value["d"]!!.tries, "two wraps of one message in the same pass: one try")
        assertFalse(t.progress.value["d"]!!.gaveUp)
        // a try that runs past 30 s
        now = 5_000
        t.step("d", "DM", "waiting for the relay")
        assertEquals("Sending… · try 2", SendState.line(false, 0, t.progress.value["d"], 34_999, true).text)
        assertEquals("Not sent", SendState.line(false, 0, t.progress.value["d"], 35_000, true).text)
        now = 36_000
        t.end("d", "retry (timeout)", left = true, said = "timeout: the relay did not answer")
        assertTrue(t.progress.value["d"]!!.gaveUp)
    }

    @Test
    fun whyForARefusedMessageAsDrawn() {
        val p = SendProgress(0, SendState.STEP_AGAIN, trying = false, tries = 2, round = 2, gaveUp = true,
            firstWall = wall0, tryWall = wall0 + 60_000, firstSaid = "rate-limited: slow down", lastSaid = "rate-limited: slow down", endedAt = 61_000)
        val f = SendFacts(SendWhat.DM, failed = true, error = null, progress = p, online = true, text = "And I'll bring the extension cord too.")
        val why = SendWhy.of(f, 62_000, wall0 + 62_000, utc, "belfry-android test")
        assertEquals("Not sent", why.title)
        assertEquals("The relay refused your message, twice. Nothing went out.", why.summary)
        assertEquals(listOf(
            "What failed" to "The relay refused it",
            "Its words" to "rate-limited: slow down",
            "When" to "Today 10:42 and 10:43",
            "Attempts" to "2, each given 30 seconds",
        ), why.rows)
        assertTrue(why.canRetry)
        assertNull(why.warning)
    }

    @Test
    fun whyWhileStillSending() {
        val p = SendProgress(0, "waiting for the relay", tryAt = 52_000, trying = true, tries = 1, round = 1,
            firstWall = wall0, tryWall = wall0 + 112_000, firstSaid = "connection closed")
        val f = SendFacts(SendWhat.DM, failed = false, progress = p, online = true)
        val why = SendWhy.of(f, 58_000, wall0 + 118_000, utc, "x")
        assertEquals("Still sending", why.title)
        assertEquals("The relay hasn't answered yet. If it doesn't by 10:44, this reads “Not sent”.", why.summary)
        assertEquals(listOf(
            "Waiting for" to "The relay to answer",
            "First try" to "Today 10:42 · no connection",
            "This try" to "Started 10:43:52 · 6 of 30 seconds",
        ), why.rows)
        assertFalse(why.canRetry)
    }

    /** The details are for a bug report: never the message, a key, an id, a signature, an address or a link. */
    @Test
    fun detailsNeverCarryTheMessageOrAnyKey() {
        val me = LocalSigner.random()
        val text = "My secret plan for Saturday is here"
        val ev = me.signNow(EventTemplate(9, text, emptyList(), 1_796_000_000))
        val nsec = "nsec1" + "q".repeat(58)
        val bunker = "bunker://" + me.pubkey + "?relay=wss://x.example&secret=abc"
        // a relay that repeats everything back
        val said = "invalid: event ${ev.id} sig ${ev.sig} by ${me.pubkey} said \"$text\" $nsec $bunker from ana@example.org see https://x.example/a"
        val p = SendProgress(0, "waiting for the relay", trying = false, tries = 1, round = 1, firstWall = wall0, tryWall = wall0, firstSaid = said, lastSaid = said)
        for (failed in listOf(true, false)) {
            val f = SendFacts(SendWhat.MESSAGE, failed = failed, error = said, progress = p.copy(trying = !failed, gaveUp = failed), text = text)
            val why = SendWhy.of(f, 1_000, wall0 + 1_000, utc, "belfry-android test")
            val all = why.details + "\n" + why.rows.joinToString("\n") { it.first + it.second } + why.summary
            for (secret in listOf(text, "secret plan", ev.id, ev.sig, me.pubkey, me.pubkey.take(32), nsec, "bunker://", "secret=abc", "ana@example.org", "https://")) {
                assertFalse(all.contains(secret), "\"$secret\" must not be in:\n$all")
            }
            assertTrue(why.details.contains("Belfry: a send that did not go"))
            assertTrue(why.details.contains("App: belfry-android test"))
        }
        // the e-mail's Why: the recipient only in the warning, never in the details
        val m = SendWhy.email(1_796_035_860, 1, "lou@example.org", confirmed = false, deliveryFailed = null, nowS = 1_796_035_900, zone = utc, app = "x")
        assertFalse(m.details.contains("lou@example.org"))
        assertEquals("It may already have gone out to lou@example.org. Discard only removes it here.", m.warning)
    }

    @Test
    fun anEmailWaitsForTheBelfryThenSaysItDidNotConfirm() {
        val sent = 1_796_035_860L // 9:31 UTC... any second
        assertNull(MailConfirm.state(null, false, sent))
        assertEquals(MailConfirm.State.WAITING, MailConfirm.state(sent, false, sent + 119))
        assertEquals(MailConfirm.State.UNCONFIRMED, MailConfirm.state(sent, false, sent + 120))
        assertNull(MailConfirm.state(sent, true, sent + 300))
        assertEquals("Sent to the belfry, waiting for its answer", MailConfirm.words(MailConfirm.State.WAITING))
        assertEquals("The belfry did not confirm", MailConfirm.words(MailConfirm.State.UNCONFIRMED))
        val why = SendWhy.email(sent, 1, "Lou", confirmed = false, deliveryFailed = null, nowS = sent + 180, zone = utc, app = "x")
        assertEquals("The belfry did not confirm", why.title)
        assertEquals("Your reply reached the belfry, but it didn't say that it sent the e-mail.", why.summary)
        assertEquals("What failed" to "The belfry did not answer in time", why.rows[0])
        assertEquals("Its words" to "no answer within 2 minutes", why.rows[1])
        assertEquals("Attempts" to "1", why.rows.last())
        assertTrue(why.canRetry)
        assertEquals("It may already have gone out to Lou. Discard only removes it here.", why.warning)
        val waiting = SendWhy.email(sent, 1, "Lou", confirmed = false, deliveryFailed = null, nowS = sent + 5, zone = utc, app = "x")
        assertEquals("Waiting for the belfry", waiting.title)
        assertFalse(waiting.canRetry)
        val failed = SendWhy.email(sent, 1, "Lou", confirmed = true, deliveryFailed = "550 no such user", nowS = sent + 60, zone = utc, app = "x")
        assertEquals("Not delivered", failed.title)
        assertEquals("Its words" to "550 no such user", failed.rows[1])
    }

    @Test
    fun anItemKeepsTheEventItWasSignedAs() {
        val me = LocalSigner.random()
        val ev = me.signNow(EventTemplate(9, "Hi", listOf(listOf("h", "general")), 10))
        val item = OutboxItem("l1", Target.GROUPS, 9, "Hi", listOf(listOf("h", "general")), 10, signedOnce = ev)
        val back = OutboxItem.fromJson(item.toJson())
        assertEquals(item, back)
        assertNotNull(back.signedOnce)
        assertEquals(ev.sig, back.signedOnce!!.sig)
    }
}
