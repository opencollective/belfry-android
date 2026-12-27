package sh.belfry.core.engine

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import sh.belfry.core.dm.GiftWrap
import sh.belfry.core.enc.Enc
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.EventTemplate
import sh.belfry.core.outbox.OutboxItem
import sh.belfry.core.outbox.Target
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** docs/encrypted.md §25 "A guest's word must be fresh": nothing private goes unencrypted on an old word that somebody is a guest. Bob came by a guest link. */
class GuestFreshTest : PrivateGroupSessions() {
    private val conv get() = "n:" + bob.pubkey
    private fun clear() = m.published.filter { it.kind == 1059 }
    private fun encrypted() = m.published.filter { it.kind == Enc.MSG }
    private fun byLink(): Event = relayKey.signNow(EventTemplate(9000, "", listOf(listOf("h", gid), listOf("p", bob.pubkey), listOf("invited-by", carol.pubkey)), t0 + 5))

    private suspend fun open(said: Map<String, String>?): Session {
        roles = said
        store.addEvents(listOf(byLink())); g.stored.add(byLink())
        return started(private = false).also { it.roleFreshMs = 0 } // every send is a minute later
    }

    private suspend fun Session.row(text: String) = dm().items.firstOrNull { it.text == text }
    private fun Session.dm() = dms.value

    @Test fun aGuestWhoBecameAMemberIsWrittenToEncrypted() = runBlocking<Unit> {
        val s = open(mapOf(bob.pubkey to "guest"))
        s.sendDm(conv, "still a guest")
        until("two unencrypted copies") { clear().size == 2 }
        assertTrue(encrypted().isEmpty())
        // the app stays open; the belfry makes Bob a member
        roles = mapOf(bob.pubkey to "member")
        s.sendDm(conv, "a member now")
        until("encrypted") { encrypted().size == 2 }
        assertEquals(2, clear().size, "nothing more went unencrypted")
    }

    @Test fun noAnswerWaitsWhateverTheJoinEventsSay() = runBlocking<Unit> {
        val s = open(null)
        s.sendDm(conv, "who are you?")
        until("held") { s.row("who are you?")?.heldSince != null }
        assertTrue(clear().isEmpty() && encrypted().isEmpty())
        roles = emptyMap() // it answers, and leaves him out: no guest
        s.settle(); s.retryHeldDms()
        until("encrypted") { encrypted().size == 2 }
        assertTrue(clear().isEmpty())
    }

    @Test fun aGuestStaysUnencryptedAndIsAskedAboutOnceAMinute() = runBlocking<Unit> {
        val s = open(mapOf(bob.pubkey to "guest")).also { it.roleFreshMs = 60_000 }
        s.sendDm(conv, "one"); until("one") { clear().size == 2 }
        val n = whoisAsked.get()
        s.sendDm(conv, "two"); until("two") { clear().size == 4 }
        assertEquals(n, whoisAsked.get())
        assertTrue(s.dm().items.none { it.clear })
    }

    private suspend fun queued(text: String, vararg to: String): Pair<String, List<OutboxItem>> {
        val r = GiftWrap.rumor(14, account.pubkey, listOf(listOf("p", bob.pubkey)), text, now())
        return r.id to to.map { p -> GiftWrap.wrap(r, p, account).let { w -> OutboxItem("local-$text-${p.take(4)}", Target.MAIN, w.kind, w.content, w.tags, w.createdAt, signed = w, dm = r.id) } }
    }

    /** Queued unencrypted a while ago, or by an earlier version: decided again where it leaves. */
    @Test fun whatWasQueuedUnencryptedIsEncryptedInstead() = runBlocking<Unit> {
        val (rid, items) = queued("from before", bob.pubkey, account.pubkey)
        items.forEach { store.putOutbox(it) }
        val s = open(mapOf(bob.pubkey to "member"))
        until("encrypted instead") { encrypted().size == 2 }
        assertTrue(clear().isEmpty(), "nothing of it went unencrypted")
        until("one message, under its id") { s.dm().items.filter { it.text == "from before" }.let { l -> l.isEmpty() || l.map { it.rid } == listOf(rid) } }
    }

    @Test fun aMessageThatPartlyLeftFinishesTheOldWay() = runBlocking<Unit> {
        val (_, items) = queued("half gone", bob.pubkey)
        items.forEach { store.putOutbox(it) } // my own copy has left
        open(mapOf(bob.pubkey to "member"))
        until("its last copy") { clear().size == 1 }
        assertTrue(encrypted().isEmpty(), "never made a second time")
    }

    /** My own session is a guest's: its word is asked for too. */
    @Test fun aGuestsOwnSessionWaitsWithoutAnAnswer() = runBlocking<Unit> {
        g.stored.add(meta(false, t0))
        val s = phoneStarts(guest = GuestInfo("general", saved = true)).also { it.start(); it.roleFreshMs = 0 }
        until("connected") { m.authedAs != null }
        s.sendDm(conv, "hello")
        until("held") { s.row("hello")?.heldSince != null }
        assertTrue(clear().isEmpty())
        roles = mapOf(account.pubkey to "guest")
        until("goes once the belfry says guest", 40_000) { clear().size == 2 }
        assertNotNull(s.row("hello"))
    }

    /** The upload takes longer than the belfry's word counts, and Bob becomes a member meanwhile: nothing leaves unencrypted. */
    @Test fun aSlowUploadDuringWhichTheGuestBecomesAMember() = runBlocking<Unit> {
        val s = open(mapOf(bob.pubkey to "guest")).also { it.roleFreshMs = 1_000 }
        onUpload = { Thread.sleep(2_000); roles = mapOf(bob.pubkey to "member") }
        val plan = "The garden plan, for you only. ".repeat(40).toByteArray()
        s.sendDmFiles(conv, listOf(sh.belfry.core.dm.DmNewFile("plan.txt", "text/plain", plan)))
        until("encrypted") { encrypted().size == 2 }
        assertTrue(clear().isEmpty(), "no copy went unencrypted")
        until("one row, out") { s.dm().items.filter { it.isFile }.let { l -> l.size == 1 && !l[0].pending } }
        assertTrue(s.dm().items.single { it.isFile }.enc)
        // what went up can't be read by whoever has its address, for the old copy either: the one upload serves the new message
        assertEquals(1, uploads.size)
        assertTrue(!String(uploads[0], Charsets.ISO_8859_1).contains("garden plan"))
    }

    /** An unencrypted copy of a KIND for Bob and one for me, as a send leaves them; the conversation was never encrypted, and that is known. */
    private suspend fun copies(s: Session, kind: Int): List<OutboxItem> {
        s.sendDm(conv, "still a guest")
        until("the first message, unencrypted") { clear().size == 2 && store.outbox().isEmpty() }
        val r = GiftWrap.rumor(kind, account.pubkey, listOf(listOf("p", bob.pubkey), listOf("e", "ab".repeat(32))), if (kind == 7) "👍" else if (kind == 14) "on my way" else "", now())
        return listOf(bob.pubkey, account.pubkey).map { p -> GiftWrap.wrap(r, p, account).let { w -> OutboxItem("local-${p.take(4)}", Target.MAIN, w.kind, w.content, w.tags, w.createdAt, signed = w, dm = r.id) } }
    }

    private suspend fun endsWith(encryptedInstead: Int) {
        until("nothing left to send", 60_000) { store.outbox().isEmpty() && encrypted().size == encryptedInstead }
        delay(300)
        assertEquals(2, clear().size, "nothing went on the old answer")
        assertEquals(encryptedInstead, encrypted().size, "once")
    }

    /**
     * Judged, then the connection has to come back first: judged again right before it goes, for a message, a reaction and a receipt.
     * (To-dos never go the old way: `DirectMessages.sendConvTodo`.)
     */
    private fun waitsForTheConnection(kind: Int, encryptedInstead: Int) = runBlocking<Unit> {
        val s = open(mapOf(bob.pubkey to "guest"))
        val items = copies(s, kind)
        s.askSocketFirstForTests(1_500)
        // the moment the first copy was judged (the belfry said guest, the relay said never encrypted): the line goes dead, Bob becomes a member
        val seen = java.util.Collections.synchronizedSet(HashSet<String>())
        val gone = java.util.concurrent.atomic.AtomicInteger()
        fun judged(part: String) { seen.add(part); if (seen.size == 2 && gone.getAndIncrement() == 0) { m.deafen(); roles = mapOf(bob.pubkey to "member") } }
        onWhois = { judged("belfry") }
        m.onAnswered = { fs -> if (fs.any { it["kinds"].toString() == "[${Enc.KEY},${Enc.MSG}]" }) judged("relay") }
        items.forEach { store.putOutbox(it) }
        s.flush()
        assertTrue(gone.get() > 0, "judged as a guest first")
        endsWith(encryptedInstead)
    }

    @Test fun aMessageThatWaitsForTheConnectionIsJudgedAgain() = waitsForTheConnection(14, 2)
    @Test fun aReactionThatWaitsForTheConnectionIsJudgedAgain() = waitsForTheConnection(7, 2)
    @Test fun aReceiptThatWaitsForTheConnectionIsNotSent() = waitsForTheConnection(Enc.RECEIPT_KIND, 0)

    /** Sent, and the relay asks for a sign-in first: before it is sent a second time it is judged again. */
    private fun sentAgainAfterASignIn(kind: Int, encryptedInstead: Int) = runBlocking<Unit> {
        val s = open(mapOf(bob.pubkey to "guest"))
        val items = copies(s, kind)
        val refused = java.util.concurrent.atomic.AtomicInteger()
        m.refuseEvent = { e -> if (e.kind == 1059 && refused.getAndIncrement() == 0) { roles = mapOf(bob.pubkey to "member"); "auth-required: sign in first" } else null }
        items.forEach { store.putOutbox(it) }
        s.flush()
        endsWith(encryptedInstead)
        assertEquals(1, refused.get(), "no unencrypted copy was offered again")
    }

    @Test fun aMessageSentAgainAfterASignInIsJudgedAgain() = sentAgainAfterASignIn(14, 2)
    @Test fun aReactionSentAgainAfterASignInIsJudgedAgain() = sentAgainAfterASignIn(7, 2)
    @Test fun aReceiptIsNotSentAgainAfterASignIn() = sentAgainAfterASignIn(Enc.RECEIPT_KIND, 0)

    // ---- the app starts again with unencrypted copies still waiting (the lead, 2026-12-27) ----

    /** Written and judged for a guest, not taken by the relay; then the app is closed. */
    private suspend fun waitingWhenClosed() {
        val s = open(mapOf(bob.pubkey to "guest")).also { it.roleFreshMs = 60_000 }
        s.sendDm(conv, "still a guest")
        until("the first message, unencrypted") { clear().size == 2 && store.outbox().isEmpty() }
        m.refuseEvent = { e -> if (e.kind == 1059) "rate-limited: later" else null }
        s.sendDm(conv, "written before")
        until("both copies wait") { store.outbox().count { it.signed?.kind == 1059 && it.tries > 0 } >= 1 && store.outbox().size == 2 }
        s.stop()
        m.refuseEvent = null
        // closed in the middle of a try: they still wait, in the one list or the other, for the next start
        assertEquals(2, store.outbox().size)
    }

    private suspend fun startsAgain(formatKnown: Boolean = true): Session {
        m.authedAs = null
        return phoneStarts(formatKnown = formatKnown).also { it.start(); until("connected") { m.authedAs != null } }
    }

    /** What the belfry said before the app was closed counts for nothing, however short ago: no answer now, nothing leaves. */
    @Test fun aColdStartAsksAfreshAndWaitsWithoutAnAnswer() = runBlocking<Unit> {
        waitingWhenClosed()
        roles = null // it doesn't answer
        val s = startsAgain()
        s.flush(); s.settle()
        delay(3_000)
        s.flush()
        assertEquals(2, clear().size, "nothing left on the answer from before")
        roles = mapOf(bob.pubkey to "member")
        s.retryHeldDms()
        until("encrypted, once") { encrypted().size == 2 }
        delay(300)
        assertEquals(2, clear().size)
        assertEquals(1, s.dm().items.count { it.text == "written before" })
    }

    @Test fun aColdStartStillAGuestGoesAsBefore() = runBlocking<Unit> {
        waitingWhenClosed()
        val n = whoisAsked.get()
        startsAgain()
        until("out") { clear().size == 4 }
        assertTrue(whoisAsked.get() > n, "asked again first")
        assertTrue(encrypted().isEmpty())
    }

    /** What the phone kept about the belfry can't be read at the start: that is no leave to send unencrypted. */
    @Test fun aColdStartThatDoesNotKnowTheFormatWaits() = runBlocking<Unit> {
        waitingWhenClosed()
        roles = mapOf(bob.pubkey to "member")
        vault.refusesReads = true
        val s = startsAgain(formatKnown = false)
        s.encWriteFormat() // read now, while nothing can be read
        vault.refusesReads = false
        s.flush()
        delay(2_000)
        assertEquals(2, clear().size, "waits until the belfry's settings are read")
        assertEquals(2, store.outbox().size)
        s.formatKnownForTests(sh.belfry.core.enc.EncFormatState.DOC_3)
        s.flush(); s.retryHeldDms()
        until("encrypted", 60_000) { encrypted().size == 2 }
        assertEquals(2, clear().size)
    }

    /** A reaction has no row: who it is for is in my own copy, which only the signer opens. No signer yet: it waits, and holds up nothing else. */
    @Test fun aReactionWaitsForTheSignerAtAColdStart() = runBlocking<Unit> {
        val s0 = open(mapOf(bob.pubkey to "guest"))
        val items = copies(s0, 7)
        s0.stop()
        items.forEach { store.putOutbox(it) }
        signerSilent = true
        val s = startsAgain().also { it.roleFreshMs = 0 }
        s.flush()
        delay(1_500)
        assertEquals(2, clear().size)
        assertEquals(2, store.outbox().size)
        roles = mapOf(bob.pubkey to "member")
        signerSilent = false
        s.flush()
        endsWith(2)
    }
}
