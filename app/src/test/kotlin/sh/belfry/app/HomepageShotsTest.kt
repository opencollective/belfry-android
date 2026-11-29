package sh.belfry.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Test
import sh.belfry.app.preview.AndroidPictureEncoder
import sh.belfry.app.ui.cards.EventScreen
import sh.belfry.app.ui.chat.ChannelScreen
import sh.belfry.app.ui.chat.ThreadScreen
import sh.belfry.app.ui.info.ChannelPlaceScreen
import sh.belfry.app.ui.info.DropScreen
import sh.belfry.app.ui.info.InviteScreen
import sh.belfry.app.ui.kit.LocalNetworkImages
import sh.belfry.app.ui.nav.ChannelPlaceKey
import sh.belfry.app.ui.nav.SessionScope
import sh.belfry.app.ui.people.ConversationScreen
import sh.belfry.app.ui.people.ProfileScreen
import sh.belfry.app.ui.shell.HomeScreen
import sh.belfry.app.ui.shell.ShellState
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.dm.DirectMessages
import sh.belfry.core.dm.GiftWrap
import sh.belfry.core.engine.Demo
import sh.belfry.core.engine.DemoPreviews
import sh.belfry.core.engine.ReadSync
import sh.belfry.core.engine.Session
import sh.belfry.core.model.Actions
import sh.belfry.core.model.CalEvent
import sh.belfry.core.model.Draft
import sh.belfry.core.model.EventActions
import sh.belfry.core.model.EventForm
import sh.belfry.core.model.MeetingForm
import sh.belfry.core.model.PodAccess
import sh.belfry.core.model.Rsvp
import sh.belfry.core.model.Visibility
import sh.belfry.core.model.World
import sh.belfry.core.net.Community
import sh.belfry.core.net.GuestLink
import sh.belfry.core.net.JoinsAs
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.EventTemplate
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.nostr.Tag
import sh.belfry.core.nostr.withId
import sh.belfry.core.preview.PreviewMode
import sh.belfry.core.read.ReadState
import sh.belfry.core.store.MemoryStore
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Ten pictures for the belfry.sh homepage (light only, 780 px wide WebP under 80 kB, plus a PNG copy), in
 * `build/outputs/roborazzi/home/`. The same made-up community as the iPhone and web tabs: Riverside Commons, six people
 * (Sam Carter is me, Maya Okafor, Tomás Rivera, Kofi Mensah, Inès Dubois, Lena Fischer) and Kofi's agent Scout. Its own
 * seed ([HomeSeed]), not the demo's: the demo has more people than the homepage may show. Run by hand:
 * `gh workflow run ci.yml --ref <branch> -f shots='*HomepageShotsTest*'`.
 */
class HomepageShotsTest : DemoShots() {
    private var homeSession: Session? = null
    private val home: Session get() = homeSession ?: HomeSeed.session().also { homeSession = it }

    @After
    fun stopHome() {
        try { homeSession?.stop() } catch (e: Exception) { }
    }

    private fun count(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size
    private fun described(d: String) = compose.onAllNodes(hasContentDescription(d), useUnmergedTree = true).fetchSemanticsNodes().size

    private fun settleHome() = runBlocking { home.flush(); home.settle() }

    /** Renders CONTENT on the homepage's session, then writes `home/<name>.webp` and `home/<name>.png`. */
    private fun home(name: String, act: (() -> Unit)? = null, content: @Composable () -> Unit) {
        home // built here, never inside the first frame
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        compose.setContent {
            BelfryTheme(dark = false) {
                Box(Modifier.fillMaxSize().background(Belfry.colors.bg)) {
                    CompositionLocalProvider(LocalNetworkImages provides false) { SessionScope(home, nav, content) }
                }
            }
        }
        compose.waitForIdle()
        if (act != null) { act(); compose.waitForIdle() }
        val full = File("$DIR/home-full/$name.png")
        full.parentFile?.mkdirs()
        compose.onRoot().captureRoboImage(full.path)
        write(name, full)
    }

    private fun write(name: String, full: File) {
        val src = BitmapFactory.decodeFile(full.path) ?: error("no capture for $name")
        val h = Math.round(src.height * WIDTH.toDouble() / src.width).toInt()
        val scaled = Bitmap.createScaledBitmap(src, WIDTH, h, true)
        val dir = File("$DIR/home").apply { mkdirs() }
        var q = 90
        var bytes: ByteArray
        while (true) {
            val out = ByteArrayOutputStream()
            check(scaled.compress(Bitmap.CompressFormat.WEBP_LOSSY, q, out)) { "WebP encoding failed" }
            bytes = out.toByteArray()
            if (bytes.size < MAX_BYTES || q <= 10) break
            q -= 5
        }
        check(bytes.size < MAX_BYTES) { "$name is ${bytes.size} bytes at q=$q" }
        File(dir, "$name.webp").writeBytes(bytes)
        File(dir, "$name.png").outputStream().use { scaled.compress(Bitmap.CompressFormat.PNG, 100, it) }
        println("homepage $name: ${scaled.width}x${scaled.height}, ${bytes.size} bytes, q=$q")
    }

    private fun shell(place: ShellState.Place) = ShellState(Demo.GENERAL).apply { this.place = place }

    /** The Townsquare's link preview, built the composer's way (the demo's page, Android's encoder), sent by Kofi. */
    private fun kofiPreview() {
        val text = DemoPreviews.PICTURE
        val p = runBlocking { home.linkPreviews.build(DemoPreviews.PICTURE, PreviewMode.PLAIN, AndroidPictureEncoder) } ?: error("no preview")
        val d = Actions.postMessage(Demo.GENERAL, text)
        // the page's description shortened (as a page with a one-line og:description would give), so the whole feed fits
        val tags = p.tags().map { if (it.size >= 5 && it[0] == "preview") it.toMutableList().also { t -> t[3] = HomeSeed.PREVIEW_TEXT } else it }
        val msg = Demo.kofi.signNow(EventTemplate(d.kind, d.content, d.tags + tags, HomeSeed.at(8, 47)))
        home.demoAddEvents(listOf(msg))
        settleHome()
    }

    private fun townReady() {
        compose.waitUntil(15_000) { count("og-picture") >= 1 && described(HomeSeed.PHOTO_ALT) >= 2 }
        compose.waitForIdle()
    }

    /**
     * 1. The Townsquare, lively: a photo, a link preview, a thread, reactions. The channel screen alone (no places bar
     * under it), so the photo message, the preview, the thread and Maya's message all fit in one window.
     */
    @Test fun town() {
        kofiPreview()
        home("town", act = { townReady() }) { ChannelScreen(Demo.GENERAL, onMenu = {}) }
    }

    /** 2. A thread open: Tomás's question, four replies, a reaction. */
    @Test fun thread() = home("thread") { ThreadScreen(Demo.GENERAL, HomeSeed.ladderId) }

    /** 3. Groups: the four I'm in. */
    @Test fun groups() = home("groups") { HomeScreen(shell(ShellState.Place.GROUPS)) }

    /** 4. The garden's to-dos: assigned, nobody on it, done. */
    @Test fun todos() = home("todos") { ChannelPlaceScreen(Demo.GARDEN, ChannelPlaceKey.TODOS) }

    /** 5. A meeting I host in 20 minutes: who comes and the call link. */
    @Test fun meeting() {
        home.start()
        val start = DemoShots.NOW + 20 * 60
        val d = runBlocking {
            home.events.createMeeting(
                Demo.GARDEN,
                MeetingForm("Pantry shelves: plan the build", listOf(Demo.maya.pubkey, Demo.tomas.pubkey, Demo.kofi.pubkey), emptyList(), start, 45, "The workshop", "https://meet.jit.si/riverside-pantry-shelves", "UTC"),
            )
        }
        var e: CalEvent? = null
        for (i in 0 until 200) {
            settleHome()
            val w = home.world.value
            val found = w.calendar.firstOrNull { it.d == d }
            if (found != null && found.invited.size == 3 && !w.isPending(found.ev.id)) { e = found; break }
            Thread.sleep(25)
        }
        val m = e ?: error("the meeting never showed")
        runBlocking { home.events.rsvp(m, Rsvp.ACCEPTED) }
        val answers = listOf(Demo.maya to Rsvp.ACCEPTED, Demo.tomas to Rsvp.ACCEPTED, Demo.kofi to Rsvp.TENTATIVE).mapIndexed { i, (who, r) ->
            HomeSeed.sign(who, DemoShots.NOW - 600 + i * 60, EventActions.rsvp(m, r, who.pubkey))
        }
        home.demoAddEvents(answers)
        settleHome()
        home("meeting") { EventScreen(m.coord) }
    }

    /** 6. Maya's seed swap: cover, date, place, Going / Maybe / Can't go, its chat. */
    @Test fun event() {
        val swap = home.world.value.calendar.first { it.d == HomeSeed.SWAP_D }
        val answers = listOf(Demo.lena to Rsvp.ACCEPTED, Demo.tomas to Rsvp.ACCEPTED, Demo.ines to Rsvp.ACCEPTED, Demo.kofi to Rsvp.TENTATIVE).mapIndexed { i, (who, r) ->
            // answered before the chat's messages, so the chat under the half level ends with what people said
            HomeSeed.sign(who, DemoShots.NOW - 3 * 86400L + 3600 + i * 600, EventActions.rsvp(swap, r, who.pubkey))
        }
        home.demoAddEvents(answers)
        settleHome()
        home("event", act = { compose.waitUntil(30_000) { count("cover-loaded") >= 1 }; compose.waitForIdle() }) { EventScreen(swap.coord) }
    }

    /** 7. A drop box link for the Townsquare's photos, with its QR code. */
    @Test fun dropbox() {
        home.start()
        val url = runBlocking { home.createDropLink(Demo.GENERAL, 7, false) }
        settleHome()
        home("dropbox") { DropScreen(Demo.GENERAL, made = url) }
    }

    /** 8. Inviting to #garden: the link and its QR code. */
    @Test fun invite() = home("invite", act = {
        compose.waitUntil(5_000) { compose.onAllNodesWithText("https://", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
    }) {
        InviteScreen(Demo.GARDEN, startAsGuest = true, makeLink = { w, n, days ->
            GuestLink("https://chat.${Demo.DOMAIN}/join/Rv7kQ2mW", null, (w as? JoinsAs.Guest)?.days ?: 0, n, days, null, w is JoinsAs.Agent)
        })
    }

    /** 9. Scout's profile: an agent, Kofi's. */
    @Test fun agent() = home("agent") { ProfileScreen(Demo.scout.pubkey) }

    /** 10. My conversation with Maya, encrypted (format 3): the lock next to her name. */
    @Test fun privateDm() {
        val conv = "n:" + Demo.maya.pubkey
        Enc3Fixture.install(home, mapOf(conv to DemoShots.NOW - 40 * 86400L))
        home("private") { ConversationScreen(conv) }
    }

    companion object {
        const val WIDTH = 780
        const val MAX_BYTES = 80_000
    }
}

/**
 * The homepage's community, seeded on the device like the demo (same keys and helpers), with only the six people and
 * Scout. Me = Sam Carter. Times are relative to [DemoShots.NOW] (Tuesday 10 November 2026, 10:30 UTC).
 */
internal object HomeSeed {
    const val SWAP_D = "2026-sd7x2q" // a Belfry event: <year>-<6>, group ev-<d>, opens half
    const val PHOTO_ALT = "New beds"
    const val PREVIEW_TEXT = "A garage, a list, and half the town's drills."
    private val NOW = DemoShots.NOW
    private const val H = 3600L
    private const val DAY = 86400L
    private val today = (NOW / DAY) * DAY

    val me: LocalSigner = Demo.sam
    lateinit var ladderId: String
        private set

    fun at(hour: Int, minute: Int, daysAgo: Int = 0): Long = today - daysAgo * DAY + hour * H + minute * 60L
    fun sign(p: LocalSigner, at: Long, d: Draft): Event = p.signNow(EventTemplate(d.kind, d.content, d.tags, at))

    fun community(): Community = Community.defaults(Demo.DOMAIN).copy(
        name = Demo.NAME, admins = listOf(Demo.maya.pubkey, me.pubkey), agents = mapOf(Demo.scout.pubkey to Demo.kofi.pubkey),
    )

    fun session(): Session {
        val store = MemoryStore()
        runBlocking { seed(store) }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val s = Session(community(), store, me, OkHttpClient(), scope, localOnly = true, clock = { NOW }, zone = java.time.ZoneOffset.UTC, placeNames = true)
        s.accountId = "home"
        runBlocking { s.settle() }
        return s
    }

    private fun blob(store: MemoryStore, key: String, res: String): String {
        val bytes = Demo::class.java.getResourceAsStream("/demo/$res")?.use { it.readBytes() } ?: error("no $res")
        store.putBlob(key, bytes)
        return Session.LOCAL_BLOB + key
    }

    private suspend fun seed(store: MemoryStore) {
        val events = ArrayList<Event>()
        val gr = "wss://groups-relay.${Demo.DOMAIN}"
        val mr = "wss://relay.${Demo.DOMAIN}"
        val maya = Demo.maya; val tomas = Demo.tomas; val kofi = Demo.kofi; val ines = Demo.ines; val lena = Demo.lena
        val scout = Demo.scout
        val groups = Demo.groups

        fun post(p: LocalSigner, at: Long, d: Draft): Event = sign(p, at, d).also { events.add(it) }
        fun raw(p: LocalSigner, at: Long, kind: Int, tags: List<Tag>, content: String = ""): Event =
            p.signNow(EventTemplate(kind, content, tags, at)).also { events.add(it) }
        fun relay(kind: Int, at: Long, tags: List<Tag>): Event = Event("", Demo.relayKey, at, kind, tags, "").withId().also { events.add(it) }
        fun say(p: LocalSigner, g: String, at: Long, text: String): Event = post(p, at, Actions.postMessage(g, text))
        fun lists(id: String, at: Long, meta: List<Tag>, admins: List<LocalSigner>, members: List<LocalSigner>) {
            relay(39000, at, listOf(listOf("d", id)) + meta)
            relay(39001, at, listOf(listOf("d", id)) + admins.map { listOf("p", it.pubkey, "admin") })
            relay(39002, at, listOf(listOf("d", id)) + members.map { listOf("p", it.pubkey) })
        }
        fun channel(creator: LocalSigner, id: String, title: String, about: String, at: Long, admins: List<LocalSigner>, members: List<LocalSigner>) {
            Actions.createChannel(id, title, about).forEachIndexed { i, d -> post(creator, at + i, d) }
            lists(id, at + 1, listOf(listOf("name", title), listOf("about", about)), admins, members)
        }
        fun react(p: LocalSigner, at: Long, g: String, m: Event, emoji: String, kind: Int = 9) = post(p, at, Actions.react(g, m.id, m.pubkey, emoji, kind))

        // ---- people ----
        val t0 = NOW - 30 * DAY
        val people = listOf(
            Triple(me, "Sam Carter", "Bookkeeper by day, baker on Saturdays."),
            Triple(maya, "Maya Okafor", "Keeps the commons running. Ask me about the garden and the keys."),
            Triple(tomas, "Tomás Rivera", "Carpenter. I fix things on Saturdays."),
            Triple(kofi, "Kofi Mensah", "Web and wires."),
            Triple(ines, "Inès Dubois", "Runs the reading circle."),
            Triple(lena, "Lena Fischer", "Numbers person, slow reader, fast cyclist."),
        )
        people.forEachIndexed { i, (k, name, about) ->
            post(k, t0 + i, Actions.saveProfile(JsonObject(emptyMap()), name, about, name.lowercase().substringBefore(' ').replace("á", "a").replace("è", "e") + "@" + Demo.DOMAIN))
        }
        post(scout, t0 + 20, Actions.saveProfile(JsonObject(emptyMap()), "Scout", "Kofi's agent. I keep the pantry list and remind people of their to-dos.", null))
        val everyone = people.map { it.first }

        // ---- channels ----
        channel(maya, Demo.GENERAL, "general", "Everything about ${Demo.NAME}. Say hi 👋", t0 + 200, listOf(maya, me), everyone + scout)
        channel(maya, Demo.GARDEN, "garden", "Beds, compost, seeds and **who waters when**.", t0 + 300, listOf(maya), listOf(maya, tomas, me, ines, kofi))
        channel(lena, Demo.KITCHEN, "kitchen", "Community dinners and the shared pantry.", t0 + 400, listOf(lena), everyone + scout)
        // Scout, Kofi's own agent, joined the Townsquare (a member's agent: labelled member at once)
        raw(groups, NOW - 12 * DAY, 9000, listOf(listOf("h", Demo.GENERAL), listOf("p", scout.pubkey, "member"), listOf("name", "Scout"), listOf("guest", "2099-12-31"), listOf("invited-by", kofi.pubkey), listOf("agent", "1")))
        raw(groups, NOW - 12 * DAY, 1985, listOf(listOf("h", Demo.GENERAL), listOf("L", World.GUEST_NS), listOf("l", "member", World.GUEST_NS), listOf("p", scout.pubkey)))

        // ---- groups (ten days ago: their cards are far up the Townsquare) ----
        fun pod(creator: LocalSigner, id: String, name: String, about: String, at: Long, access: PodAccess, members: List<LocalSigner>) {
            Actions.createPod(id, name, about, Demo.GENERAL, access).forEachIndexed { i, d -> post(creator, at + i, d) }
            val meta = listOf(listOf("name", name), listOf("about", about)) + if (access.closed) listOf(listOf("closed"), listOf("prompt", access.prompt)) else listOf(listOf("open"))
            lists(id, at + 1, meta, listOf(creator), members)
        }
        val g0 = NOW - 10 * DAY
        pod(ines, Demo.POD_OPEN, "Reading circle", "One book a month, tea included.", g0, PodAccess(), listOf(ines, lena, maya, me))
        pod(me, "pod-sourdough-bakers-4b1e", "Sourdough bakers", "Swap starters, share flour, bake together on Saturday mornings.", g0 + 3600, PodAccess(), listOf(me, maya, kofi, ines, tomas))
        pod(tomas, "pod-repair-crew-8d2a", "Repair crew", "Saturday fixes: gates, bikes, shelves.", g0 + 7200, PodAccess(), listOf(tomas, kofi, me))
        pod(lena, Demo.POD_CLOSED, "Finance", "Budgets and the yearly accounts.", g0 + 10800, PodAccess(true, "Why do you want to join, and what would you bring?"), listOf(lena, me, maya))
        say(ines, Demo.POD_OPEN, NOW - 8 * H, "Chapters 1 to 4 for next time. Tea is on me.")
        say(me, "pod-sourdough-bakers-4b1e", NOW - 26 * H, "I have a rye starter from 2019 to share. Bring a jar on Saturday.")
        say(tomas, "pod-repair-crew-8d2a", NOW - 30 * H, "Gate hinge first, then the pantry shelves.")
        say(lena, Demo.POD_CLOSED, NOW - 2 * DAY, "Draft accounts for last year are in the shared folder.")

        // ---- the Townsquare: yesterday ----
        say(ines, Demo.GENERAL, at(17, 40, 1), "The reading circle picked its next book: *The Dispossessed*. Six copies are on the shelf by the door.")
        say(scout, Demo.GENERAL, at(19, 5, 1), "Pantry list is updated: rice and lentils are low.")
        // ---- today ----
        val photoUrl = blob(store, "photo:beds", "seedlings-1.jpg")
        val photo = raw(lena, at(8, 12), 9, listOf(listOf("h", Demo.GENERAL), listOf("t", "garden"), listOf("imeta", "url $photoUrl", "m image/jpeg", "dim 640x267", "alt $PHOTO_ALT")),
            "The new beds are in 🌱 #garden")
        react(maya, at(8, 15), Demo.GENERAL, photo, "❤️"); react(ines, at(8, 16), Demo.GENERAL, photo, "❤️"); react(me, at(8, 20), Demo.GENERAL, photo, "❤️")
        react(tomas, at(8, 22), Demo.GENERAL, photo, "🌱")
        // (Kofi's link preview, 8:47, is added by the test: it is built by the session's own preview builder)
        val ladder = say(tomas, Demo.GENERAL, at(9, 20), "Who can bring a ladder on Saturday? The tall one from the shed is broken.")
        ladderId = ladder.id
        val r1 = post(maya, at(9, 26), Actions.postThreadReply(Demo.GENERAL, ladder, "I have a 3 m one. Is that tall enough?"))
        post(kofi, at(9, 31), Actions.postThreadReply(Demo.GENERAL, ladder, "I can pick it up with the van on Friday evening."))
        post(me, at(9, 40), Actions.postThreadReply(Demo.GENERAL, ladder, "I'll be there from 10 to help carry."))
        post(tomas, at(9, 44), Actions.postThreadReply(Demo.GENERAL, ladder, "Perfect, thank you all!"))
        react(tomas, at(9, 45), Demo.GENERAL, r1, "🙏", kind = 1111)
        val dinner = say(maya, Demo.GENERAL, at(10, 5), "Dinner on Thursday, see #kitchen 🍲")
        react(ines, at(10, 7), Demo.GENERAL, dinner, "🎉"); react(lena, at(10, 8), Demo.GENERAL, dinner, "🎉"); react(kofi, at(10, 9), Demo.GENERAL, dinner, "🎉")
        react(me, at(10, 10), Demo.GENERAL, dinner, "😋")

        // ---- #garden's to-dos ----
        val door = post(tomas, NOW - 2 * DAY, Actions.addTask(Demo.GARDEN, "Mend the greenhouse door"))
        post(tomas, NOW - 2 * DAY + 60, Actions.taskAction(Demo.GARDEN, door.id, "claim"))
        val water = post(maya, NOW - 30 * H, Actions.addTask(Demo.GARDEN, "Water the seedlings").let { it.copy(tags = it.tags + listOf(listOf("due", "${NOW + 2 * DAY}"))) })
        post(maya, NOW - 30 * H + 60, Actions.assignTask(Demo.GARDEN, water.id, lena.pubkey, maya.pubkey))
        post(maya, NOW - 20 * H, Actions.addTask(Demo.GARDEN, "Empty the left compost bin"))
        val potatoes = post(kofi, NOW - 3 * DAY, Actions.addTask(Demo.GARDEN, "Order seed potatoes"))
        post(kofi, NOW - 5 * H, Actions.taskAction(Demo.GARDEN, potatoes.id, "done"))
        say(maya, Demo.GARDEN, NOW - 6 * H, "Seed swap this Sunday at 11, by the greenhouse.")

        // ---- an event with a cover: Maya's seed swap on Sunday ----
        val swapStart = ((NOW + 5 * DAY) / DAY) * DAY + 11 * H
        val swap = EventForm(
            title = "Seed swap", description = "Bring seeds in **paper envelopes**, labelled. Take what you will sow.",
            start = swapStart, end = swapStart + 2 * H, tz = "UTC", location = "By the greenhouse", visibility = Visibility.PUBLIC, slug = "seed-swap",
            cover = blob(store, "cover:swap", "seedlings-2.jpg"),
        )
        EventActions.create(swap, SWAP_D, maya.pubkey, gr, mr).forEachIndexed { i, d -> post(maya, NOW - 3 * DAY + i, d) }
        lists("ev-$SWAP_D", NOW - 3 * DAY + 5, listOf(listOf("name", "Seed swap"), listOf("about", "Bring seeds in paper envelopes, labelled.")), listOf(maya), listOf(maya, lena, tomas, ines, kofi))
        post(maya, NOW - 3 * DAY + 60, Actions.postMessage(Demo.GARDEN, "Seed swap on Sunday, all welcome: https://${Demo.DOMAIN}/events/seed-swap")
            .let { it.copy(tags = it.tags + listOf(listOf("a", "31923:${maya.pubkey}:$SWAP_D", mr))) })
        // all four this morning: no day line between them, so the half level's chat shows three or four
        say(ines, "ev-$SWAP_D", at(7, 55), "I'll bring a box of bean seeds.")
        say(kofi, "ev-$SWAP_D", at(8, 20), "Seedlings too, or only seeds?")
        say(maya, "ev-$SWAP_D", at(8, 35), "Seedlings are welcome! 🌱")
        say(lena, "ev-$SWAP_D", at(9, 10), "Tomato seeds from me 🍅")

        store.addEvents(events)
        store.set(Session.K_GROUPS_KEY, groups.pubkey)
        store.set(Session.K_BRIDGE, Demo.bridge.pubkey)

        // ---- my conversation with Maya (gift wraps to me) ----
        val wraps = ArrayList<Event>()
        suspend fun dm(from: LocalSigner, to: LocalSigner, at: Long, text: String, reaction: Pair<LocalSigner, String>? = null) {
            val rumor = GiftWrap.rumor(14, from.pubkey, listOf(listOf("p", to.pubkey)), text, at)
            wraps.add(GiftWrap.wrap(rumor, me.pubkey, from))
            if (reaction != null) {
                val (who, emoji) = reaction
                val r = GiftWrap.rumor(7, who.pubkey, listOf(listOf("e", rumor.id, "", from.pubkey), listOf("p", from.pubkey), listOf("k", "14")), emoji, at + 120)
                wraps.add(GiftWrap.wrap(r, me.pubkey, who))
            }
        }
        dm(maya, me, at(8, 2), "Can you open the workshop on Saturday? I'm away until noon.")
        dm(me, maya, at(8, 10), "Sure. Where is the key these days?")
        dm(maya, me, at(8, 14), "In the **blue box** behind the seed shelf.", me to "👍")
        dm(me, maya, at(8, 30), "Found it. I'll put it back after.")
        dm(maya, me, at(9, 5), "Thank you! Tomás comes at 10 with the bike stands.", me to "🙏")
        store.addEvents(wraps)

        // everything read (no unread counts on these pictures)
        val conv = "n:" + maya.pubkey
        store.set(DirectMessages.K_READ, JsonObject(mapOf(conv to kotlinx.serialization.json.JsonPrimitive(NOW))).toString())
        store.set(ReadSync.K_STATE, ReadState(s = NOW, d = mapOf(conv to NOW)).serialize())
    }
}
