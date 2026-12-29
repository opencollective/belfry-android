package sh.belfry.core.engine

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import sh.belfry.core.model.OneShape
import sh.belfry.core.model.PostKind
import sh.belfry.core.model.Actions
import sh.belfry.core.model.World
import sh.belfry.core.model.webSettings
import sh.belfry.core.nostr.EventTemplate
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.nostr.s
import sh.belfry.core.outbox.OutboxItem
import sh.belfry.core.outbox.OutboxStatus
import sh.belfry.core.outbox.Rebase
import sh.belfry.core.outbox.Target
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What is replaced whole is never written on a copy this phone doesn't hold: the newest is read first, only what was changed is put on it ([Rebase]). */
class NewestFirstTest : PrivateGroupSessions() {
    private val full = """{"name":"Sam","display_name":"Sam","about":"I keep the bees","picture":"https://files.example.org/sam.jpg","nip05":"sam@example.org","lud16":"sam@pay.example.org","later":{"x":[1]}}"""
    private fun theirs(kind: Int, content: String, d: String? = null, at: Long = t0, by: LocalSigner = account) =
        by.signNow(EventTemplate(kind, content, if (d == null) emptyList() else listOf(listOf("d", d)), at))
    private fun out(kind: Int, d: String? = null) = m.published.filter { it.kind == kind && (d == null || it.tag("d") == d) }
    private fun with(o: String, vararg more: Pair<String, String>) = JsonObject(Rebase.fields(o) + more.associate { (k, v) -> k to kotlinx.serialization.json.JsonPrimitive(v) })
    private suspend fun tried(n: Int = 2) = until("tried") { store.outbox().any { it.tries >= n } }

    /** A new phone that holds nothing of mine: the community relay takes writes and answers no question. */
    private suspend fun fresh(): Session {
        m.closeReqs = true
        return session(private = false).also { s -> s.start(); until("signed in") { s.status.value.online && m.authedAs != null } }
    }

    /** A member with a full profile, a fresh phone, the answer held back. */
    @Test fun aNewPhoneNeverEmptiesMyProfile() = runBlocking<Unit> {
        m.stored.add(theirs(0, full))
        m.stored.add(theirs(30078, """{"tags":["bees"],"share":"country","place":{"country":"BE"},"later":1}""", World.PROFILE_D))
        val s = fresh()
        s.saveProfile("Samira", "")
        s.saveExtras(listOf("honey"), sh.belfry.core.model.Share.CITY, null)
        tried()
        assertTrue(m.published.none { it.kind == 0 || it.kind == 30078 }, "nothing is written while nobody said what is there")
        assertEquals(Session.MINE_NOT_READ, store.outbox().first { it.kind == 0 }.error)
        assertTrue(store.outbox().all { it.status == OutboxStatus.QUEUED }, "it waits, it isn't refused")
        assertEquals("Samira", s.world.value.profiles[account.pubkey]?.name)
        m.closeReqs = false
        until("both out", 60_000) { out(0).size == 1 && out(30078, World.PROFILE_D).size == 1 && store.outbox().isEmpty() }
        assertEquals(with(full, "name" to "Samira", "display_name" to "Samira"), Rebase.fields(out(0).single().content))
        assertEquals(Rebase.fields("""{"tags":["bees","honey"],"share":"country","place":{"country":"BE"},"later":1}"""), Rebase.fields(out(30078, World.PROFILE_D).single().content))
        assertTrue(out(0).single().createdAt > t0)
    }

    @Test fun aPictureAndAUsernameLeaveTheRest() = runBlocking<Unit> {
        m.stored.add(theirs(0, full))
        val s = fresh()
        s.send(Actions.setAvatar(s.world.value.myProfileJson, "https://files.example.org/new.jpg"))
        s.send(Actions.setNip05(s.world.value.myProfileJson, "samira@example.org"))
        tried(1)
        m.closeReqs = false
        until("both out", 60_000) { out(0).size == 2 && store.outbox().isEmpty() }
        assertEquals(with(full, "picture" to "https://files.example.org/new.jpg", "nip05" to "samira@example.org"), Rebase.fields(out(0).last().content))
        assertTrue(out(0)[1].createdAt > out(0)[0].createdAt)
    }

    /** "None" is an answer. */
    @Test fun aFirstProfileGoesAsItIs() = runBlocking<Unit> {
        val s = session(private = false).also { it.start() }
        s.saveProfile("Sam", "")
        until("out") { out(0).size == 1 && store.outbox().isEmpty() }
        assertEquals("Sam", Rebase.fields(out(0).single().content).s("name"))
    }

    /** Pins and settings: encrypted when they go, on what is there; decisions about people are kept. */
    @Test fun pinsAndSettings() = runBlocking<Unit> {
        suspend fun mine(d: String, content: String) = m.stored.add(theirs(30078, account.nip44Encrypt(account.pubkey, content), d))
        mine(OneShape.PINS_D, """{"v":1,"c":["garden"],"later":1}""")
        val people = """{"${"1".repeat(64)}":{"s":"accepted","at":5}}"""
        mine(ReceiptSettings.D, """{"v":1,"read_receipts":true,"outside_people":$people,"later":1}""")
        val s = fresh()
        s.setReadReceipts(false)
        // (a pin is queued once the relay has answered: as an earlier build left it, encrypted, without what it was changed from)
        store.putOutbox(OutboxItem("local-pins", Target.MAIN, 30078, account.nip44Encrypt(account.pubkey, """{"v":1,"c":["hello"]}"""), listOf(listOf("d", OneShape.PINS_D)), now()))
        tried()
        assertTrue(m.published.none { it.kind == 30078 })
        m.closeReqs = false
        until("both out", 60_000) { out(30078, OneShape.PINS_D).isNotEmpty() && out(30078, ReceiptSettings.D).isNotEmpty() && store.outbox().isEmpty() }
        suspend fun said(d: String) = Rebase.fields(account.nip44Decrypt(account.pubkey, out(30078, d).last().content))
        assertEquals(Rebase.fields("""{"v":1,"c":["garden","hello"],"later":1}"""), said(OneShape.PINS_D))
        assertEquals(Rebase.fields("""{"v":1,"read_receipts":false,"outside_people":$people,"later":1}"""), said(ReceiptSettings.D))
        until("here too") { s.pins.value.c == listOf("garden", "hello") && !s.readReceipts.value && s.outsidePeople.value.size == 1 }
    }

    /** What may be posted, chosen on a phone that never saw that the channel is public: it stays public. */
    @Test fun aPublicChannelStaysPublic() = runBlocking<Unit> {
        val admins = relayKey.signNow(EventTemplate(39001, "", listOf(listOf("d", gid), listOf("p", account.pubkey, "admin"), listOf("p", bob.pubkey, "admin")), t0))
        store.addEvents(listOf(admins)); g.stored.add(admins)
        val s = started(private = false)
        until("I run it") { account.pubkey in s.world.value.group(gid)!!.admins }
        val w = s.world.value
        // (it reached the relay, not yet this phone)
        g.stored.add(bob.signNow(EventTemplate(30078, """{"on":true,"visibility":"public","slug":"our-garden","periods":[{"from":1}],"later":1}""",
            listOf(listOf("d", World.WEB_D + gid), listOf("h", gid)), t0 + 5)))
        s.send(Actions.webSettings(w.group(gid)!!, w, now(), public = false, posts = null, accepts = setOf(PostKind.EVENT))!!)
        until("out") { g.published.any { it.kind == 30078 && it.tag("d") == World.WEB_D + gid } && store.outbox().isEmpty() }
        val said = Rebase.fields(g.published.last { it.tag("d") == World.WEB_D + gid }.content)
        assertEquals(Rebase.fields("""{"on":true,"visibility":"public","slug":"our-garden","periods":[{"from":1}],"later":1,"accepts":["event"],"posts":"event"}"""), said)
    }

    /** Refused, then changed again: Try again brings back only what nothing newer replaced. */
    @Test fun tryAgainUndoesNothingNewer() = runBlocking<Unit> {
        m.stored.add(theirs(0, full))
        val s = started(private = false)
        until("my profile is here") { s.world.value.profiles[account.pubkey]?.name == "Sam" }
        m.refuseEvent = { if (it.kind == 0 && "Refused" in it.content) "blocked: not this" else null }
        s.saveProfile("Refused", "Honey")
        until("refused") { store.outbox().singleOrNull()?.status == OutboxStatus.FAILED }
        s.saveProfile("Samira", "Honey")
        until("the second is out") { out(0).size == 1 }
        until("the name is out of the first") { store.outbox().singleOrNull()?.let { "Refused" !in it.content } == true }
        m.refuseEvent = null
        s.tryAgain(store.outbox().single().localId)
        until("the rest too") { out(0).size == 2 && store.outbox().isEmpty() }
        assertEquals(with(full, "name" to "Samira", "display_name" to "Samira", "about" to "Honey"), Rebase.fields(out(0).last().content))
    }

    /** A relay put back from a backup gives an older copy than the one held here: mine goes on what it gives, dated after both. */
    @Test fun anOlderCopyThanTheOneHere() = runBlocking<Unit> {
        m.stored.add(theirs(0, full, at = t0 + 100))
        val s = started(private = false)
        until("my profile is here") { s.world.value.profiles[account.pubkey]?.name == "Sam" }
        val ahead = now() + 60
        store.addEvents(listOf(theirs(0, with(full, "about" to "Lost").toString(), at = ahead)).also { s.arrivedForTests(it) })
        s.saveProfile("Samira", "Lost")
        until("out") { out(0).size == 1 && store.outbox().none { it.kind == 0 } }
        assertTrue(out(0).single().createdAt > ahead)
        assertEquals(with(full, "name" to "Samira", "display_name" to "Samira"), Rebase.fields(out(0).single().content))
        until("it shows") { s.world.value.profiles[account.pubkey]?.name == "Samira" }
    }

    /** A channel's settings, each host with their own event: the relay has mine, and a later one of Bob's that didn't know it. */
    @Test fun mineIsThereAndSomebodysLaterOne() = runBlocking<Unit> {
        val admins = relayKey.signNow(EventTemplate(39001, "", listOf(listOf("d", gid), listOf("p", account.pubkey, "admin"), listOf("p", bob.pubkey, "admin")), t0))
        store.addEvents(listOf(admins)); g.stored.add(admins)
        val s = started(private = false)
        until("I run it") { account.pubkey in s.world.value.group(gid)!!.admins }
        val w = s.world.value; val d = World.WEB_D + gid
        val once = java.util.concurrent.atomic.AtomicBoolean()
        g.onPublished = { _, e -> if (e.tag("d") == d && once.compareAndSet(false, true)) g.stored.add(bob.signNow(EventTemplate(30078, """{"on":true,"visibility":"public","slug":"our-garden"}""",
            listOf(listOf("d", d), listOf("h", gid), listOf("alt", "a page")), e.createdAt + 5))) }
        s.send(Actions.webSettings(w.group(gid)!!, w, now(), public = false, posts = null, accepts = setOf(PostKind.EVENT))!!)
        until("out") { g.published.count { it.tag("d") == d } == 2 && store.outbox().isEmpty() }
        val e = g.published.last { it.tag("d") == d }
        val said = Rebase.fields(e.content)
        assertEquals(listOf("our-garden", "event"), listOf(said.s("slug"), said.s("posts")))
        assertTrue(listOf("alt", "a page") in e.tags, "a tag this write doesn't set stays")
    }

    /** What isn't merged, a read state here: a newer one is there, so it is out, and never tried again. */
    @Test fun aReadStateBehindANewerOne() = runBlocking<Unit> {
        val s = started(private = false)
        val tries = java.util.concurrent.atomic.AtomicInteger()
        m.refuseEvent = { e -> if (e.content == "mine") { tries.incrementAndGet(); "replaced: have newer event" } else null }
        store.putOutbox(OutboxItem("local-read", Target.MAIN, 30078, "mine", listOf(listOf("d", "belfry:read")), now()))
        s.sendNow()
        until("out") { store.outbox().none { it.localId == "local-read" } }
        kotlinx.coroutines.delay(2_500)
        assertEquals(1, tries.get())
    }

    /** Another phone writes between the read and the write: the relay has a newer one and says so. */
    @Test fun aNewerOneBetweenTheReadAndTheWrite() = betweenTheReadAndTheWrite("duplicate: a newer one is here")
    @Test fun aNewerOneBetweenThemInItsOwnWords() = betweenTheReadAndTheWrite("replaced: have newer event")
    private fun betweenTheReadAndTheWrite(says: String) = runBlocking<Unit> {
        m.stored.add(theirs(0, full))
        val s = started(private = false)
        until("my profile is here") { s.world.value.profiles[account.pubkey]?.name == "Sam" }
        val once = java.util.concurrent.atomic.AtomicBoolean()
        m.refuseEvent = { e -> if (e.kind == 0 && once.compareAndSet(false, true)) { m.stored.add(theirs(0, with(full, "about" to "Honey").toString(), at = e.createdAt + 5)); says } else null }
        s.saveProfile("Samira", "I keep the bees")
        until("out") { out(0).size == 1 && store.outbox().isEmpty() }
        assertEquals(with(full, "name" to "Samira", "display_name" to "Samira", "about" to "Honey"), Rebase.fields(out(0).single().content))
    }

    /** A profile that is here, and what happens at the relay as soon as my first write is stored there. */
    private suspend fun afterMyWrite(then: (sh.belfry.core.nostr.Event) -> sh.belfry.core.nostr.Event): Session {
        m.stored.add(theirs(0, full))
        val s = started(private = false)
        until("my profile is here") { s.world.value.profiles[account.pubkey]?.name == "Sam" }
        val once = java.util.concurrent.atomic.AtomicBoolean()
        // (a relay holds one of them)
        m.onPublished = { _, e -> if (e.kind == 0 && once.compareAndSet(false, true)) { val n = then(e); m.stored.removeAll { it.kind == 0 }; m.stored.add(n) } }
        return s
    }

    /** Another device changes the same field a moment after mine was stored: the later one stands. */
    @Test fun theSameFieldChangedAfterMine() = runBlocking<Unit> {
        val s = afterMyWrite { mine -> theirs(0, with(mine.content, "name" to "Samuel", "display_name" to "Samuel").toString(), at = mine.createdAt + 1) }
        s.saveProfile("Samira", "I keep the bees")
        until("done") { out(0).size == 1 && store.outbox().none { it.kind == 0 } }
        kotlinx.coroutines.delay(1_500)
        assertEquals(1, out(0).size, "nothing more is sent")
        until("theirs is here") { s.world.value.profiles[account.pubkey]?.name == "Samuel" }
    }

    /** Another device changes another field, on the copy from before mine: mine comes back, theirs stays. */
    @Test fun anotherFieldFromAnOldCopy() = runBlocking<Unit> {
        val s = afterMyWrite { mine -> theirs(0, with(full, "about" to "Honey").toString(), at = mine.createdAt + 1) }
        s.saveProfile("Samira", "I keep the bees")
        until("out") { out(0).size == 2 && store.outbox().none { it.kind == 0 } }
        assertEquals(with(full, "name" to "Samira", "display_name" to "Samira", "about" to "Honey"), Rebase.fields(out(0).last().content))
    }

    /** (In the same second: what the relay gives counts, not the id.) Both at once, each in its own way: of the field both changed the later stands, what only I changed comes back. */
    @Test fun oneFieldOfTwo() = runBlocking<Unit> {
        val s = afterMyWrite { mine -> theirs(0, with(full, "name" to "Samuel", "display_name" to "Samuel").toString(), at = mine.createdAt) }
        s.saveProfile("Samira", "Honey")
        until("out") { out(0).size == 2 && store.outbox().none { it.kind == 0 } }
        assertEquals(with(full, "name" to "Samuel", "display_name" to "Samuel", "about" to "Honey"), Rebase.fields(out(0).last().content))
    }

    /** The same when the answer to the second read comes only later: what was there when it was written is kept with it. */
    @Test fun theLaterOneStandsAfterAWait() = runBlocking<Unit> {
        val s = afterMyWrite { mine -> m.closeReqs = true; theirs(0, with(mine.content, "name" to "Samuel", "display_name" to "Samuel").toString(), at = mine.createdAt + 1) }
        s.saveProfile("Samira", "I keep the bees")
        until("it waits") { store.outbox().singleOrNull { it.kind == 0 }?.let { it.tries > 0 && it.onto != null } == true }
        assertEquals(full.let { Rebase.fields(it) }, Rebase.fields(sh.belfry.core.outbox.OutboxItem.fromJson(store.outbox().single { it.kind == 0 }.toJson()).onto))
        m.closeReqs = false
        until("done", 60_000) { store.outbox().none { it.kind == 0 } }
        assertEquals(1, out(0).size)
    }

    /** An OK, no answer to the second read, and later somebody's copy without mine: did it arrive? Nothing goes by itself. */
    @Test fun notKnownWhetherItArrived() = runBlocking<Unit> {
        val s = afterMyWrite { mine -> m.closeReqs = true; theirs(0, with(full, "about" to "Honey").toString(), at = mine.createdAt + 1) }
        s.saveProfile("Samira", "I keep the bees")
        until("it waits") { store.outbox().singleOrNull { it.kind == 0 }?.let { it.written != null && it.tries > 0 } == true }
        m.closeReqs = false
        until("Not sent", 60_000) { store.outbox().singleOrNull { it.kind == 0 }?.status == OutboxStatus.FAILED }
        assertEquals(Session.CHANGED_MEANWHILE, store.outbox().single { it.kind == 0 }.error)
        assertEquals(1, out(0).size)
        s.tryAgain(store.outbox().single { it.kind == 0 }.localId)
        until("out") { out(0).size == 2 && store.outbox().none { it.kind == 0 } }
        assertEquals(with(full, "name" to "Samira", "display_name" to "Samira", "about" to "Honey"), Rebase.fields(out(0).last().content))
    }

    /** The same with my own settings: what is left of mine goes on what is there, nobody is asked. */
    @Test fun mySettingsGoByThemselves() = runBlocking<Unit> {
        val d = ReceiptSettings.D
        suspend fun said(e: sh.belfry.core.nostr.Event) = Rebase.fields(account.nip44Decrypt(account.pubkey, e.content))
        m.stored.add(theirs(30078, account.nip44Encrypt(account.pubkey, """{"v":1,"read_receipts":true,"later":1}"""), d))
        val s = started(private = false)
        kotlinx.coroutines.delay(1_000)
        val once = java.util.concurrent.atomic.AtomicBoolean()
        m.onPublished = { _, e -> if (e.kind == 30078 && e.tag("d") == d && once.compareAndSet(false, true)) {
            m.closeReqs = true
            val other = runBlocking { account.nip44Encrypt(account.pubkey, """{"v":1,"read_receipts":true,"later":2}""") }
            m.stored.removeAll { it.kind == 30078 && it.tag("d") == d }
            m.stored.add(theirs(30078, other, d, at = e.createdAt + 1))
        } }
        s.setReadReceipts(false)
        fun waiting() = store.outbox().filter { it.tags.any { t -> t == listOf("d", d) } }
        until("it waits") { waiting().singleOrNull()?.let { it.written != null && it.tries > 0 } == true }
        m.closeReqs = false
        until("out") { out(30078, d).size == 2 && waiting().isEmpty() }
        assertEquals(Rebase.fields("""{"v":1,"read_receipts":false,"later":2}"""), said(out(30078, d).last()))
        assertEquals(false, s.readReceipts.value)
    }

    /** The same, and the relay has it: it is out, and isn't sent again. */
    @Test fun itHadArrived() = runBlocking<Unit> {
        val s = afterMyWrite { mine -> m.closeReqs = true; mine }
        s.saveProfile("Samira", "I keep the bees")
        until("it waits") { store.outbox().singleOrNull { it.kind == 0 }?.let { it.written != null && it.tries > 0 } == true }
        m.closeReqs = false
        until("done", 60_000) { store.outbox().none { it.kind == 0 } }
        assertEquals(1, out(0).size)
    }

    /** Two devices change one field at the same time: one value in the end, the later one's, and both are done. */
    @Test fun twoDevicesAtOnce() = runBlocking<Unit> {
        m.stored.add(theirs(0, full))
        val s = started(private = false)
        val otherStore = sh.belfry.core.store.MemoryStore()
        val other = otherDevice(otherStore).also { it.start() }
        for (x in listOf(s, other)) until("my profile is here") { x.world.value.profiles[account.pubkey]?.name == "Sam" }
        fun newest() = m.stored.filter { it.kind == 0 }.maxWithOrNull(compareBy<sh.belfry.core.nostr.Event> { it.createdAt }.thenByDescending { it.id })!!
        s.saveProfile("Samira", "I keep the bees")
        other.saveProfile("Samuel", "I keep the bees")
        until("both done") { store.outbox().none { it.kind == 0 } && otherStore.outbox().none { it.kind == 0 } }
        val n = out(0).size
        kotlinx.coroutines.delay(1_500)
        assertEquals(n, out(0).size, "nothing goes on")
        assertTrue(n <= 3, "$n writes")
        val name = Rebase.fields(newest().content).s("name")
        for (x in listOf(s, other)) until("the same here") { x.world.value.profiles[account.pubkey]?.name == name }
    }

    /** The groups relay says OK and keeps the newer one, another host's here. */
    @Test fun acceptedButNotKept() = runBlocking<Unit> {
        val admins = relayKey.signNow(EventTemplate(39001, "", listOf(listOf("d", gid), listOf("p", account.pubkey, "admin"), listOf("p", bob.pubkey, "admin")), t0))
        store.addEvents(listOf(admins)); g.stored.add(admins)
        val s = started(private = false)
        until("I run it") { account.pubkey in s.world.value.group(gid)!!.admins }
        val w = s.world.value
        val once = java.util.concurrent.atomic.AtomicBoolean()
        val d = World.WEB_D + gid
        g.refuseEvent = { e -> if (e.kind == 30078 && e.tag("d") == d && once.compareAndSet(false, true)) g.stored.add(bob.signNow(EventTemplate(30078, """{"on":true,"visibility":"public","slug":"our-garden"}""",
            listOf(listOf("d", d), listOf("h", gid)), e.createdAt + 5))); null }
        s.send(Actions.webSettings(w.group(gid)!!, w, now(), public = false, posts = null, accepts = setOf(PostKind.EVENT))!!)
        until("out") { g.published.count { it.tag("d") == d } == 2 && store.outbox().isEmpty() }
        val said = Rebase.fields(g.published.last { it.tag("d") == d }.content)
        assertEquals("our-garden", said.s("slug"))
        assertEquals("public", said.s("visibility"))
        assertEquals("event", said.s("posts"))
    }

    /** Each time again: it waits and isn't lost. The newer one says the same: nothing more to write. */
    @Test fun newerEachTime() = runBlocking<Unit> {
        m.stored.add(theirs(0, full))
        val s = started(private = false)
        until("my profile is here") { s.world.value.profiles[account.pubkey]?.name == "Sam" }
        val n = java.util.concurrent.atomic.AtomicInteger()
        m.refuseEvent = { e -> if (e.kind == 0) { m.stored.add(theirs(0, with(full, "about" to "Honey ${n.incrementAndGet()}").toString(), at = e.createdAt)); "duplicate: a newer one is here" } else null }
        s.saveProfile("Samira", "I keep the bees")
        until("it waits") { store.outbox().singleOrNull { it.kind == 0 }?.error == Session.NEWER_THERE }
        assertEquals(OutboxStatus.QUEUED, store.outbox().single { it.kind == 0 }.status)
        assertEquals("Samira", s.world.value.profiles[account.pubkey]?.name)
        m.refuseEvent = { e -> if (e.kind == 0) { m.stored.add(theirs(0, e.content, at = e.createdAt + 1)); "duplicate: a newer one is here" } else null }
        until("nothing left to write", 60_000) { store.outbox().none { it.kind == 0 } }
        assertEquals(0, out(0).size)
        until("as it is there") { s.world.value.profiles[account.pubkey]?.name == "Samira" }
    }

    /** A pin and a setting wait in the outbox as they were written: they go with the account. */
    @Test fun signingOutTakesWhatWaits() = runBlocking<Unit> {
        val s = started(private = false)
        until("the relay answered") { m.reqs.isNotEmpty() }
        kotlinx.coroutines.delay(500)
        m.closeReqs = true // from now on nobody says what is there
        s.togglePin("garden")
        s.setReadReceipts(false)
        fun waiting(d: String) = store.outbox().any { it.tags.any { t -> t == listOf("d", d) } && it.tries > 0 }
        until("both wait") { waiting(OneShape.PINS_D) && waiting(ReceiptSettings.D) }
        s.signOut(revoke = false)
        kotlinx.coroutines.delay(PinSync.DEBOUNCE_MS + 1_000) // (nothing is put back later)
        assertEquals(emptyList(), store.outbox())
        assertEquals(null, store.get(PinSync.K_STATE))
        assertEquals(null, store.get(ReceiptSettings.K_DOC))
        val out = m.published.filter { it.kind == 30078 }.map { it.tag("d") }
        assertTrue(OneShape.PINS_D !in out && ReceiptSettings.D !in out, "$out")
    }
}
