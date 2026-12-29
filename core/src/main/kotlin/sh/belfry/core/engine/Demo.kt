package sh.belfry.core.engine

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import sh.belfry.core.crypto.Bech32
import sh.belfry.core.crypto.Nip19
import sh.belfry.core.crypto.sha256Hex
import sh.belfry.core.dm.DirectMessages
import sh.belfry.core.dm.GiftWrap
import sh.belfry.core.mail.MailThreads
import sh.belfry.core.mail.Mime
import sh.belfry.core.model.Actions
import sh.belfry.core.model.Charter
import sh.belfry.core.model.pinMessage
import sh.belfry.core.model.setTaskDue
import sh.belfry.core.model.Draft
import sh.belfry.core.model.EventActions
import sh.belfry.core.model.EventForm
import sh.belfry.core.model.EventLinks
import sh.belfry.core.model.Visibility
import sh.belfry.core.model.NewEvent
import sh.belfry.core.model.NewProposal
import sh.belfry.core.model.People
import sh.belfry.core.model.PodAccess
import sh.belfry.core.model.GroupJoin
import sh.belfry.core.model.ProposalStatus
import sh.belfry.core.model.Rsvp
import sh.belfry.core.model.Share
import sh.belfry.core.model.World
import sh.belfry.core.model.WorldContext
import sh.belfry.core.net.Community
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.EventTemplate
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.nostr.Tag
import sh.belfry.core.nostr.withId
import sh.belfry.core.outbox.OutboxItem
import sh.belfry.core.outbox.OutboxStatus
import sh.belfry.core.outbox.Target
import sh.belfry.core.store.Store
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The demo: a made-up community seeded on the device, so every screen has something real-looking
 * to show (and the screenshot tests something stable to render). Keys are sha256 of names and
 * every time is relative to `now`, so two seeds with the same `now` give the same feed.
 * Nothing here ever touches the network.
 */
object Demo {
    const val DOMAIN = "belfry.example"
    const val NAME = "Riverside Commons"
    const val DEFAULT_NAME = "Alex Morgan"

    // channel ids
    const val GENERAL = "general"
    const val GARDEN = "garden-3f9a"
    const val KITCHEN = "kitchen-71c2"
    const val HELLO = "hello-b04e"
    const val WEBSITE = "website-5d1c"
    const val RANDOM = "random-9e77"
    const val REQUESTS = "requests-4c2d"
    /** A closed channel I'm not in (round 6): Tomás its steward, Lena asking to join. */
    const val TOOLS = "tools-5d1e"
    const val POD_OPEN = "pod-reading-circle-a1b2"
    const val POD_CLOSED = "pod-finance-9f3c"
    /** SPEC 19.59: a Private group I'm in (no announcement), and one I'm not in (never shown). */
    const val POD_PRIVATE = "pod-surprise-party-7c3d"
    const val POD_SECRET = "pod-board-prep-2e8f"
    /**
     * Printed cards (SPEC 19.75 / 19.76; docs/cards.md §2.2): a group Sam started from a card (I'm in it)
     * and a topic Lena started from one, both written by the groups key exactly as the belfry does.
     */
    const val POD_CARD = "pod-sourdough-starters-k7q2"
    const val TOPIC_CARD = "bike-repair"
    const val CARD_GROUP = "K7Q2MX"
    const val CARD_TOPIC = "T9PC4H"
    const val EVENT_GROUP = "ws-e1a2b3c4"
    /** Belfry events (ev-<d>): an open one Maya hosts, and one by application that I host. */
    const val SWAP_D = "2026-swap01"
    const val SWAP_SLUG = "seed-swap"
    /** An event's address the demo answers "for members" to a guest (SPEC 19.71); it is in no channel. */
    const val MEMBERS_EVENT = "members-supper"
    const val REPAIR_D = "2026-repair"
    /** One shape (SPEC 19.54): an online event with a cover (Jitsi, next week) and one happening now (Google Meet, no cover). */
    const val PLAN_D = "2026-plan01"
    const val CALL_D = "2026-call01"

    private fun key(name: String): LocalSigner = LocalSigner(sha256Hex("belfry-demo:" + name.lowercase()))

    /** The person using the demo. */
    fun me(name: String = DEFAULT_NAME): LocalSigner = key("me:" + name.trim())

    val maya = key("Maya Okafor")
    val tomas = key("Tomás Rivera")
    val lena = key("Lena Fischer")
    val joris = key("Joris de Vries")
    val aroha = key("Aroha Ngata")
    val sam = key("Sam Carter")
    val ines = key("Inès Dubois")
    val kofi = key("Kofi Mensah")
    val priya = key("guest Priya")
    val marcel = key("guest Marcel")
    val scout = key("guest Scout")
    val nora = key("guest Nora")
    /** Asking to join the belfry (her request is a message in `joining`). */
    val lina = key("applicant Lina")
    /** Kofi's own agent (belfry.json `agents`): a member while he is one. */
    val wren = key("agent Wren")
    /** Joined the belfry today: a line in #general (SPEC 19.59), and Maya's agent. */
    val rosa = key("Rosa Lindgren")
    val pip = key("agent Pip")
    /** The demo's `_groups` key (posts e-mail cards and guest joins) and `_smtp` key (the mail bridge). */
    val groups = key("_groups")
    val bridge = key("_smtp")
    /** The demo groups relay's own key: it signs every 39000–39003, and the demo session gives it as the relay's NIP-11 `self` (SPEC 19.94). */
    val relay = key("relay")
    val relayKey: String = relay.pubkey

    /** The demo community: Maya and the person using the demo are its admins. */
    fun community(me: String): Community = Community.defaults(DOMAIN).copy(name = NAME, admins = listOf(maya.pubkey, me), agents = mapOf(wren.pubkey to kofi.pubkey, pip.pubkey to maya.pubkey),
        agentsRun = sh.belfry.core.model.AgentsRun(emptySet()), expenses = true)

    private class Person(val key: LocalSigner, val name: String, val about: String, val tags: List<String>, val place: Int)

    /**
     * Fills STORE with the demo community as seen by ME at NOW (Unix seconds): events, a queued
     * and a refused outbox item, direct messages and e-mail (as gift wraps to ME), delivery
     * reports and what was read. The store should be empty.
     */
    suspend fun seed(store: Store, now: Long, me: LocalSigner, name: String = DEFAULT_NAME) {
        val events = ArrayList<Event>()
        val gr = "wss://groups-relay.$DOMAIN"
        val mr = "wss://relay.$DOMAIN"
        val h = 3600L
        val day = 86400L
        val myName = name.trim().ifEmpty { DEFAULT_NAME }
        val myUser = myName.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), ".").trim('.').ifEmpty { "me" }

        fun post(p: LocalSigner, at: Long, d: Draft): Event = p.signNow(EventTemplate(d.kind, d.content, d.tags, at)).also { events.add(it) }
        fun raw(p: LocalSigner, at: Long, kind: Int, tags: List<Tag>, content: String = ""): Event = p.signNow(EventTemplate(kind, content, tags, at)).also { events.add(it) }
        fun relay(kind: Int, at: Long, tags: List<Tag>): Event = Event("", relayKey, at, kind, tags, "").withId().also { events.add(it) }
        fun say(p: LocalSigner, g: String, at: Long, text: String, topic: String? = null, announce: Boolean = false): Event =
            post(p, at, Actions.postMessage(g, text, topic, announce))
        fun lists(id: String, at: Long, meta: List<Tag>, admins: List<LocalSigner>, members: List<LocalSigner>) {
            relay(39000, at, listOf(listOf("d", id)) + meta)
            relay(39001, at, listOf(listOf("d", id)) + admins.map { listOf("p", it.pubkey, "admin") })
            relay(39002, at, listOf(listOf("d", id)) + members.map { listOf("p", it.pubkey) })
        }
        fun channel(creator: LocalSigner, id: String, title: String, about: String, at: Long, admins: List<LocalSigner>, members: List<LocalSigner>) {
            Actions.createChannel(id, title, about).forEachIndexed { i, d -> post(creator, at + i, d) }
            lists(id, at + 1, listOf(listOf("name", title), listOf("about", about)), admins, members)
        }

        // ---- people -------------------------------------------------------------------------------
        val people = listOf(
            Person(me, myName, "Trying out the demo. I like **bread**, bikes and long tables.", listOf("baking", "bikes"), 0),
            Person(maya, "Maya Okafor", "Keeps the commons running. Ask me about the *garden* and the keys.", listOf("garden", "facilitation", "keys"), 0),
            Person(tomas, "Tomás Rivera", "Carpenter. I fix things on Saturdays.", listOf("repairs", "woodwork"), 4),
            Person(lena, "Lena Fischer", "Numbers person, slow reader, fast cyclist.", listOf("finance", "bikes", "reading"), 5),
            Person(joris, "Joris de Vries", "Photos, mostly of vegetables.", listOf("photography", "garden"), 2),
            Person(aroha, "Aroha Ngata", "Kai, compost and community dinners.", listOf("cooking", "compost", "garden"), 3),
            Person(sam, "Sam Carter", "New here. Bookkeeper by day.", listOf("finance", "baking"), 1),
            Person(ines, "Inès Dubois", "Runs the reading circle.", listOf("reading", "facilitation"), 0),
            Person(kofi, "Kofi Mensah", "Web and wires.", listOf("website", "repairs"), 1),
        )
        val members = people.map { it.key }
        val t0 = now - 20 * day
        people.forEachIndexed { i, p ->
            val user = if (p.key === me) myUser else p.name.lowercase(Locale.ROOT).substringBefore(' ').replace("á", "a").replace("è", "e")
            post(p.key, t0 + i, Actions.saveProfile(JsonObject(emptyMap()), p.name, p.about, "$user@$DOMAIN"))
            post(p.key, t0 + 100 + i, Actions.saveExtras(p.tags, Share.CITY, People.DEMO_PLACES[p.place]))
        }

        // ---- channels -----------------------------------------------------------------------------
        channel(maya, GENERAL, "general", "Everything about $NAME. Say hi 👋", t0 + 200, listOf(maya, me), members)
        channel(joris, GARDEN, "garden", "Beds, compost, seeds and **who waters when**.", t0 + 300, listOf(joris, maya), listOf(joris, maya, aroha, tomas, me, ines))
        channel(aroha, KITCHEN, "kitchen", "Community dinners and the shared pantry.", t0 + 400, listOf(aroha), listOf(aroha, me, sam, lena, kofi))
        channel(maya, HELLO, "hello", "Our front desk: e-mails to hello@$DOMAIN land here.", t0 + 500, listOf(maya, me), listOf(maya, me, lena, kofi))
        channel(kofi, WEBSITE, "website", "What is on $DOMAIN, and what should be.", t0 + 600, listOf(kofi), listOf(kofi, maya, me))
        channel(sam, RANDOM, "random", "Anything else.", t0 + 700, listOf(sam), listOf(sam, tomas, me, joris, kofi))
        channel(maya, REQUESTS, "requests", "What people ask of $NAME through the website.", t0 + 750, listOf(maya, me), listOf(maya, me, kofi))
        run {
            val about = "Drills, ladders and the sander: who has what, and when it comes back."
            Actions.createChannel(TOOLS, "Tool library", about).forEachIndexed { i, d -> post(tomas, t0 + 800 + i, d) }
            lists(TOOLS, t0 + 801, listOf(listOf("name", "Tool library"), listOf("about", about), listOf("closed"), listOf("prompt", "What would you like to borrow, or lend?")),
                listOf(tomas), listOf(tomas, kofi, sam, joris))
        }

        // ---- #general: two days ago ------------------------------------------------------------
        val d2 = now - 2 * day - 3 * h
        val welcome = say(maya, GENERAL, d2, "Welcome to **$NAME**!\n\nA few things to know:\n- the workshop is open on Saturdays\n- dinners are on Thursdays, sign up in #kitchen\n- keys live with me, just ask", announce = true)
        val ladderOld = say(ines, GENERAL, d2 + 600, "The reading circle picked its next book: *The Dispossessed*. Six copies are on the shelf by the door.")
        say(tomas, GENERAL, d2 + 1500, "Workshop list for Saturday:\n1. fix the gate hinge\n2. sharpen the mower\n3. shelves for the pantry\n\nBring gloves. #repairs")
        say(tomas, GENERAL, d2 + 1560, "And if anyone has a `13 mm` spanner, I lost mine.")
        say(lena, GENERAL, d2 + 1700, "I have two. I'll bring both.")

        // ---- #general: yesterday -----------------------------------------------------------------
        val d1 = now - day - 5 * h
        val photoUrl = "https://picsum.photos/seed/belfry-garden/800/533.jpg"
        val photo = raw(joris, d1, 9, listOf(listOf("h", GENERAL), listOf("t", "garden"), listOf("imeta", "url $photoUrl", "m image/jpeg", "size 48211", "dim 800x533", "alt garden-beds.jpg")),
            "The new beds are in. Tomatoes go on the left 🌱 #garden\n$photoUrl")
        say(aroha, GENERAL, d1 + 400, "They look great. Compost delivery is on Friday, I need two people with wheelbarrows. #garden")
        val ladder = say(tomas, GENERAL, d1 + 2000, "Who can bring a ladder on Saturday? The tall one from the shed is broken.")
        val mayaLadder = post(maya, d1 + 2300, Actions.postThreadReply(GENERAL, ladder, "I have a 3 m one. Is that tall enough?"))
        // a reaction on a thread reply (k = 1111; readers key on e)
        post(tomas, d1 + 2350, Actions.react(GENERAL, mayaLadder.id, maya.pubkey, "🙏", kind = 1111))
        post(tomas, d1 + 2400, Actions.postThreadReply(GENERAL, ladder, "Perfect, thanks!"))
        post(kofi, d1 + 2600, Actions.postThreadReply(GENERAL, ladder, "I can pick it up with the van on Friday evening."))
        post(me, d1 + 2900, Actions.postThreadReply(GENERAL, ladder, "I'll be there from 10 to help carry."))
        val mailPost = raw(lena, d1 + 5000, 9, listOf(listOf("h", GENERAL), listOf("subject", "Budget notes for March"), listOf("client", "belfry-mail")),
            "**Budget notes for March**\n\nWe spent 212 EUR on seeds and soil, and 80 EUR on the gate. The pantry shelves are next: about 150 EUR in wood.")
        // an event, a pod and a proposal, each announced by a card in #general
        val start = ((now + 2 * day) / day) * day + 18 * h
        val whenLabel = DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", Locale.ENGLISH).withZone(ZoneOffset.UTC).format(Instant.ofEpochSecond(start))
        val (coord, eventDrafts) = Actions.createEvent(
            NewEvent(title = "Spring dinner", description = "Long table in the courtyard. Bring a dish to share and a chair if you can.", location = "The courtyard", start = start, end = start + 3 * h, online = "https://meet.jit.si/riverside-spring-dinner", tzid = "UTC", whenLabel = whenLabel),
            GENERAL, aroha.pubkey, gr, mr, "e1a2b3c4",
        )
        eventDrafts.forEachIndexed { i, d -> post(aroha, d1 + 6000 + i, d) }
        lists(EVENT_GROUP, d1 + 6001, listOf(listOf("name", "Spring dinner"), listOf("about", "Long table in the courtyard.")), listOf(aroha), listOf(aroha, maya, me, lena))
        Actions.createPod(POD_OPEN, "Reading circle", "One book a month, tea included.", GENERAL, PodAccess()).forEachIndexed { i, d -> post(ines, d1 + 7000 + i, d) }
        // CH-123: tags on the current metadata (the relay's 39000, after the creator's 9002), for the Groups chips
        lists(POD_OPEN, d1 + 7005, listOf(listOf("name", "Reading circle"), listOf("about", "One book a month, tea included."), listOf("open"), listOf("t", "books"), listOf("t", "culture")), listOf(ines), listOf(ines, lena, maya, me))
        val closed = PodAccess(true, "Why do you want to join, and what would you bring?")
        Actions.createPod(POD_CLOSED, "Finance", "Budgets and the yearly accounts. Members are admitted one by one.", GENERAL, closed).forEachIndexed { i, d -> post(me, d1 + 8000 + i, d) }
        lists(POD_CLOSED, d1 + 8005, listOf(listOf("name", "Finance"), listOf("about", "Budgets and the yearly accounts. Members are admitted one by one."), listOf("closed"), listOf("prompt", closed.prompt), listOf("t", "money")), listOf(me), listOf(me, lena))
        post(sam, d1 + 9000, Actions.join(POD_CLOSED, "I keep the books for two associations and would like to help with the yearly accounts."))
        // Private (SPEC 19.59): closed + private, made with its people, no announcement anywhere
        val surprise = "A party for Tomás's 70th. Not a word to him!"
        Actions.createPod(POD_PRIVATE, "Surprise party", surprise, GENERAL, GroupJoin.PRIVATE.access(), listOf(me.pubkey, lena.pubkey, kofi.pubkey))
            .forEachIndexed { i, d -> post(maya, d1 + 8500 + i, d) }
        lists(POD_PRIVATE, d1 + 8501, listOf(listOf("name", "Surprise party"), listOf("about", surprise), listOf("closed"), listOf("private")), listOf(maya), listOf(maya, me, lena, kofi))
        // a request to a Private group: never shown, never answered
        post(sam, d1 + 8600, Actions.join(POD_PRIVATE, "Can I help with the party?"))
        // one I'm not in: in no list, card, count or search
        Actions.createPod(POD_SECRET, "Board prep", "Agendas before the board meets.", GENERAL, GroupJoin.PRIVATE.access(), listOf(kofi.pubkey))
            .forEachIndexed { i, d -> post(aroha, d1 + 8700 + i, d) }
        lists(POD_SECRET, d1 + 8701, listOf(listOf("name", "Board prep"), listOf("about", "Agendas before the board meets."), listOf("closed"), listOf("private")), listOf(aroha), listOf(aroha, kofi))
        val (propGroup, propDrafts) = Actions.createProposal(
            NewProposal("Shared tool library", "Buy good tools once and lend them out from the shed",
                "## Why\nEveryone owns a drill that is used ten minutes a year.\n\n## What\n- a locked cabinet in the shed\n- a paper list and a channel to book tools\n- 400 EUR from the common budget\n\n## Who\nTomás and Kofi look after it.",
                ProposalStatus.VOTING),
            GENERAL, lena.pubkey, gr, mr, d1 + 10000, "a1b2c3",
        )
        val propEvents = propDrafts.mapIndexed { i, d -> post(lena, d1 + 10000 + i, d) }
        lists(propGroup, d1 + 10001, listOf(listOf("name", "Shared tool library"), listOf("about", "Buy good tools once and lend them out from the shed")), listOf(lena), listOf(lena, tomas, kofi, me, maya))
        val poll = propEvents.first { it.kind == 1068 }
        for ((voter, choice) in listOf(maya to "yes", tomas to "yes", kofi to "yes", aroha to "abstain", sam to "no"))
            raw(voter, d1 + 11000, 1018, listOf(listOf("h", propGroup), listOf("e", poll.id), listOf("response", choice)))
        say(tomas, propGroup, d1 + 11500, "Yes from me. I can build the cabinet from the old shelves.")
        say(sam, propGroup, d1 + 11800, "400 EUR feels like a lot before we know who will use it. Could we start with 200?")

        // ---- printed cards: what the belfry writes at a claim, as the groups key (docs/cards.md §2.2) ----
        run {
            fun claim(group: String, who: LocalSigner, whoName: String, at: Long, topic: Boolean, title: String, about: String, joined: List<LocalSigner>) {
                val by = listOf("by", who.pubkey)
                val access = if (topic) emptyList() else listOf(listOf("open"), listOf("public"))
                val name = if (topic) group else title
                val desc = if (!topic) about else if (about.isNotEmpty()) "$title · $about" else title
                raw(groups, at, 9007, listOf(listOf("h", group)) + access + listOf(by))
                raw(groups, at + 1, 9002, listOf(listOf("h", group), listOf("name", name), listOf("about", desc)) + access + listOf(by))
                raw(groups, at + 2, 9000, listOf(listOf("h", group), listOf("p", who.pubkey, "admin"), listOf("role", "admin"), by, listOf("name", whoName)))
                if (topic) raw(groups, at + 3, 9, listOf(listOf("h", GENERAL), listOf("t", "new-topic"), listOf("channel", group), by),
                    "# New topic: #$group · $title${if (about.isNotEmpty()) " · $about" else ""}\nhttps://chat.$DOMAIN/#/c/$group")
                else raw(groups, at + 3, 9, listOf(listOf("h", GENERAL), listOf("pod", group), by), "⬡ New group: $title${if (about.isNotEmpty()) " · $about" else ""}")
                // Belfry 9b4482b: "‹name› created the group/topic from card ‹ID›", ["card","1"] + ["card_id", ID]
                val cardId = if (topic) CARD_TOPIC else CARD_GROUP
                raw(groups, at + 4, 9, listOf(listOf("h", group), listOf("p", who.pubkey), listOf("card", "1"), listOf("card_id", cardId), by), "$whoName created the ${if (topic) "topic" else "group"} from card $cardId")
                // the relay's own lists: its 39001 names the key that made the group (the groups key), never the claimer
                lists(group, at + 5, listOf(listOf("name", name), listOf("about", desc)) + access, listOf(groups), listOf(who) + joined)
            }
            val cardDay = now - 4 * day
            claim(POD_CARD, sam, "Sam Carter", cardDay, false, "Sourdough starters", "Swap starters, share flour, bake together on Saturday mornings.", listOf(aroha, me, ines))
            say(sam, POD_CARD, cardDay + 600, "I have a rye starter from 2019 to share. Bring a jar on Saturday.")
            say(aroha, POD_CARD, cardDay + 2 * h, "Yes please! I can bring flour from the pantry.")
            claim(TOPIC_CARD, lena, "Lena Fischer", cardDay + 3 * h, true, "Bike repair", "Flat tyres, squeaky brakes: ask here, or say when you can help.", listOf(kofi, tomas))
            say(kofi, TOPIC_CARD, cardDay + 4 * h, "My gears skip under load. Is that the cable or the cassette?")
        }

        // ---- #general: today ---------------------------------------------------------------------
        val t = now - 6 * h
        // guests: one who saved their account, one who has not, an agent, and one who became a member
        fun join(guest: LocalSigner, guestName: String, by: LocalSigner, at: Long, extra: List<Tag> = emptyList()) =
            raw(groups, at, 9000, listOf(listOf("h", GENERAL), listOf("p", guest.pubkey, "member"), listOf("name", guestName), listOf("guest", "2099-12-31"), listOf("invited-by", by.pubkey)) + extra)
        fun label(guest: LocalSigner, value: String, at: Long) =
            raw(groups, at, 1985, listOf(listOf("h", GENERAL), listOf("L", World.GUEST_NS), listOf("l", value, World.GUEST_NS), listOf("p", guest.pubkey)))
        join(nora, "Nora Lindqvist", maya, now - 9 * day, listOf(listOf("unsaved", "1")))
        label(nora, "member", now - 4 * day)
        join(priya, "Priya Nair", lena, t, listOf(listOf("unsaved", "1")))
        label(priya, "saved", t + 200)
        say(priya, GENERAL, t + 300, "Hi all, Lena invited me. I'm here for the dinner on Thursday 👋")
        val review = say(sam, GENERAL, t + 900, "nostr:${Bech32.npub(me.pubkey)} could you look at the pantry budget before Friday? Lena's notes are above.")
        val mine = say(me, GENERAL, t + 1500, "Yes, tonight. Are the shelves in or out of the budget?")
        say(me, GENERAL, t + 1530, "I'll post my notes in the Finance pod.")
        join(scout, "Scout", kofi, t + 3000, listOf(listOf("unsaved", "1"), listOf("agent", "1")))
        // an older thread comes back up: a reply today to Inès's message of two days ago
        post(lena, t + 4000, Actions.postThreadReply(GENERAL, ladderOld, "I finished it last night. Can we move the circle to next week?"))
        post(ines, t + 4200, Actions.postThreadReply(GENERAL, ladderOld, "Next Wednesday then, same place."))
        join(marcel, "Marcel", me, t + 6000, listOf(listOf("unsaved", "1")))
        // Kofi's own agent joins (a member's agent: labelled member at once) and links a channel
        post(wren, t + 6100, Actions.saveProfile(JsonObject(emptyMap()), "Wren", "Kofi's agent. I keep the pantry list.", null))
        join(wren, "Wren", kofi, t + 6200, listOf(listOf("agent", "1")))
        label(wren, "member", t + 6200)
        val kitchenRef = "nostr:" + Nip19.naddr(Nip19.Addr(39000, relayKey, KITCHEN, listOf(gr)))
        say(wren, GENERAL, t + 6400, "Pantry list is updated: rice and lentils are low. Details in $kitchenRef")
        say(maya, GENERAL, now - 40 * 60, "Reminder: the gate code changes on Monday. I'll send it by direct message.")
        // joining the belfry (SPEC 19.59): a new member and Maya's agent, each a line in #general
        post(rosa, now - 2 * day, Actions.saveProfile(JsonObject(emptyMap()), "Rosa Lindgren", "Just moved in on the river side.", "rosa@$DOMAIN"))
        raw(groups, now - 30 * 60, 9000, listOf(listOf("h", GENERAL), listOf("p", rosa.pubkey, "member"), listOf("joined", "belfry"), listOf("name", "Rosa Lindgren")))
        post(pip, now - 2 * day, Actions.saveProfile(JsonObject(emptyMap()), "Pip", "Maya's agent. I answer the door bell.", null))
        raw(groups, now - 20 * 60, 9000, listOf(listOf("h", GENERAL), listOf("p", pip.pubkey, "member"), listOf("joined", "belfry"), listOf("name", "Pip"), listOf("agent", "1")))

        // reactions, an edit, pinned topics, seen
        for ((who, emoji) in listOf(tomas to "🎉", lena to "🎉", aroha to "❤️", me to "🎉", kofi to "👍")) post(who, d2 + 100, Actions.react(GENERAL, welcome.id, maya.pubkey, emoji))
        for ((who, emoji) in listOf(maya to "❤️", aroha to "❤️", ines to "😂")) post(who, d1 + 200, Actions.react(GENERAL, photo.id, joris.pubkey, emoji))
        post(sam, t + 1600, Actions.react(GENERAL, mine.id, me.pubkey, "🙏"))
        post(me, t + 950, Actions.react(GENERAL, review.id, sam.pubkey, "👀"))
        post(tomas, d1 + 5100, Actions.react(GENERAL, mailPost.id, lena.pubkey, "👍"))
        val soFar = World(events, emptyList(), WorldContext(me.pubkey, DOMAIN, NAME, setOf(maya.pubkey, me.pubkey), groups.pubkey, bridge.pubkey, ZoneOffset.UTC))
        soFar.message(GENERAL, mine.id)?.let { post(me, t + 1700, Actions.editMessage(GENERAL, it, "Yes, tonight. Are the pantry shelves in or out of the budget?")) }
        post(maya, d2 + 50, Actions.setTopics(GENERAL, listOf("garden", "repairs")))
        for ((i, p) in listOf(maya, tomas, lena, joris, aroha, sam, ines, kofi).withIndex()) post(p, now - (i + 1) * 2 * h, Actions.seen(GENERAL))
        post(me, now - 7 * h, Actions.seen(GENERAL))
        // the event's RSVPs
        soFar.calEvent(coord)?.let { cal ->
            post(maya, d1 + 6100, Actions.rsvp(cal, Rsvp.ACCEPTED, maya.pubkey))
            post(lena, d1 + 6200, Actions.rsvp(cal, Rsvp.ACCEPTED, lena.pubkey))
            post(tomas, d1 + 6300, Actions.rsvp(cal, Rsvp.ACCEPTED, tomas.pubkey))
            post(joris, d1 + 6400, Actions.rsvp(cal, Rsvp.TENTATIVE, joris.pubkey))
            post(kofi, d1 + 6500, Actions.rsvp(cal, Rsvp.DECLINED, kofi.pubkey))
        }
        // ---- Belfry events: ev-<d> groups, their URL sent in a channel ------------------------------
        val swapStart = ((now + 8 * day) / day) * day + 11 * h
        // covers kept on the device like a picture not uploaded yet (the demo has no file server)
        fun cover(name: String, res: String): String? {
            val bytes = Demo::class.java.getResourceAsStream("/demo/$res")?.use { it.readBytes() } ?: return null
            store.putBlob("cover:$name", bytes)
            return Session.LOCAL_BLOB + "cover:$name"
        }
        val swap = EventForm(
            title = "Seed swap", description = "Bring seeds in **paper envelopes**, labelled. Take what you will sow.",
            start = swapStart, end = swapStart + 2 * h, tz = "UTC", location = "By the greenhouse", visibility = Visibility.PUBLIC, slug = SWAP_SLUG,
            cover = cover("swap", "seedlings-2.jpg"), website = "https://seedlibrary.example.org/swap",
        )
        EventActions.create(swap, SWAP_D, maya.pubkey, gr, mr).forEachIndexed { i, d -> post(maya, now - 3 * day + i, d) }
        lists("ev-$SWAP_D", now - 3 * day + 5, listOf(listOf("name", "Seed swap"), listOf("about", "Bring seeds in **paper envelopes**, labelled.")), listOf(maya), listOf(maya))
        val swapCoord = "31923:${maya.pubkey}:$SWAP_D"
        post(maya, now - 3 * day + 60, Actions.postMessage(GARDEN, "Seed swap on Sunday, all welcome: ${EventLinks.url(DOMAIN, SWAP_SLUG)}").let { it.copy(tags = it.tags + listOf(listOf("a", swapCoord, mr))) })
        World(events.toList(), emptyList(), WorldContext(me.pubkey, DOMAIN, NAME, emptySet(), groups.pubkey, bridge.pubkey, ZoneOffset.UTC)).calEvent(swapCoord)?.let { cal ->
            post(joris, now - 2 * day, EventActions.rsvp(cal, Rsvp.ACCEPTED, joris.pubkey))
            post(aroha, now - 2 * day + 60, EventActions.rsvp(cal, Rsvp.ACCEPTED, aroha.pubkey))
            post(ines, now - 2 * day + 120, EventActions.rsvp(cal, Rsvp.TENTATIVE, ines.pubkey))
            post(lena, now - day + 300, EventActions.rsvp(cal, Rsvp.ACCEPTED, lena.pubkey))
            post(sam, now - 20 * h, EventActions.rsvp(cal, Rsvp.ACCEPTED, sam.pubkey))
        }
        say(joris, "ev-$SWAP_D", now - 2 * day + 30, "I have too many bean seeds from last year, I'll bring a box.")
        say(aroha, "ev-$SWAP_D", now - day, "Can I bring seedlings too, or only seeds?")
        say(maya, "ev-$SWAP_D", now - day + 600, "Seedlings are welcome! Put a label on the pot.")
        // an online event next week (Jitsi, with a cover) and a call happening now (Google Meet, no cover)
        val planStart = ((now + 6 * day) / day) * day + 19 * h
        val plan = EventForm(
            title = "Garden planning", description = "Bring your seed list, we'll plan the beds for spring.",
            start = planStart, end = planStart + h, tz = "UTC", online = "https://meet.jit.si/riverside-garden-planning", cover = cover("plan", "seedlings-3.jpg"),
        )
        EventActions.create(plan, PLAN_D, lena.pubkey, gr, mr).forEachIndexed { i, d -> post(lena, now - day + i, d) }
        lists("ev-$PLAN_D", now - day + 5, listOf(listOf("name", "Garden planning"), listOf("about", "Bring your seed list.")), listOf(lena), listOf(lena))
        val callStart = now - 5 * 60
        val call = EventForm(
            title = "Tool library call", description = "Fifteen minutes on who keeps which tools over the winter.",
            start = callStart, end = callStart + h, tz = "UTC", online = "https://meet.google.com/abc-defg-hij",
        )
        EventActions.create(call, CALL_D, tomas.pubkey, gr, mr).forEachIndexed { i, d -> post(tomas, now - 2 * day + 30 + i, d) }
        lists("ev-$CALL_D", now - 2 * day + 40, listOf(listOf("name", "Tool library call"), listOf("about", "Who keeps which tools.")), listOf(tomas), listOf(tomas))
        val early = World(events.toList(), emptyList(), WorldContext(me.pubkey, DOMAIN, NAME, emptySet(), groups.pubkey, bridge.pubkey, ZoneOffset.UTC))
        early.calEvent("31923:${lena.pubkey}:$PLAN_D")?.let { cal ->
            post(maya, now - 20 * h, EventActions.rsvp(cal, Rsvp.ACCEPTED, maya.pubkey))
            post(joris, now - 18 * h, EventActions.rsvp(cal, Rsvp.ACCEPTED, joris.pubkey))
            post(kofi, now - 10 * h, EventActions.rsvp(cal, Rsvp.TENTATIVE, kofi.pubkey))
        }
        say(lena, "ev-$PLAN_D", now - day + 60, "Bring your seed list, we'll plan the beds for spring.")
        early.calEvent("31923:${tomas.pubkey}:$CALL_D")?.let { cal ->
            post(sam, now - day, EventActions.rsvp(cal, Rsvp.ACCEPTED, sam.pubkey))
            post(lena, now - 3 * h, EventActions.rsvp(cal, Rsvp.ACCEPTED, lena.pubkey))
        }
        say(tomas, "ev-$CALL_D", now - 30 * 60, "The link is up, join when you can.")
        val repairStart = ((now + 9 * day) / day) * day + 14 * h
        val repair = EventForm(
            title = "Repair café", description = "Bring something broken. We have **six tables** and two soldering irons.",
            start = repairStart, end = repairStart + 3 * h, tz = "UTC", location = "The workshop", visibility = Visibility.LINK,
            applicationPrompt = "What would you like to repair, or help repair?",
        )
        EventActions.create(repair, REPAIR_D, me.pubkey, gr, mr, ticketId = "app").forEachIndexed { i, d -> post(me, now - 2 * day + i, d) }
        lists("ev-$REPAIR_D", now - 2 * day + 5, listOf(listOf("name", "Repair café"), listOf("about", "Bring something broken."), listOf("closed")), listOf(me), listOf(me))
        val repairCoord = "31923:${me.pubkey}:$REPAIR_D"
        val repairTicket = "$REPAIR_D:app"
        raw(groups, now - 2 * day + 600, 9000, listOf(listOf("h", "ev-$REPAIR_D"), listOf("p", lena.pubkey, "member"), listOf("ticket", repairTicket), listOf("paid", "free"), listOf("a", repairCoord)))
        raw(sam, now - day, 9021, listOf(listOf("h", "ev-$REPAIR_D"), listOf("ticket", repairTicket)), "A lamp that flickers, and I can help at the soldering table.")
        raw(kofi, now - 10 * h, 9021, listOf(listOf("h", "ev-$REPAIR_D"), listOf("ticket", repairTicket)), "My bike's gears. I can bring a stand.")
        post(me, now - 2 * day + 900, Actions.postMessage(GENERAL, "Repair café next week, by application: ${EventLinks.url(DOMAIN, REPAIR_D)}").let { it.copy(tags = it.tags + listOf(listOf("a", repairCoord, mr))) })
        say(aroha, EVENT_GROUP, d1 + 6600, "I'll make a big pot of dal. Who brings bread?")
        say(maya, EVENT_GROUP, d1 + 6700, "Bread and butter from me.")
        // a drop box link for photos
        post(me, now - 3 * h, Actions.createDropLink(GENERAL, 7.0, false, now - 3 * h, "demoDropLinkToken0123").second)

        // ---- the other channels ----------------------------------------------------------------
        say(joris, GARDEN, now - 3 * day, "Watering rota for this week:\n- Mon/Tue: Joris\n- Wed/Thu: Aroha\n- Fri to Sun: whoever is at the workshop")
        val compost = say(aroha, GARDEN, now - day - 2 * h, "The compost bin on the left is full. Use the right one until Friday.")
        // a pinned notice and a to-do made from a message (#garden)
        val rota = events.last { it.kind == 9 && it.pubkey == joris.pubkey && it.tag("h") == GARDEN }
        post(joris, now - 3 * day + 120, Actions.pinMessage(GARDEN, rota.id, true))
        post(maya, now - day, Actions.addTask(GARDEN, "Empty the left compost bin", compost.id))
        val door = post(tomas, now - 20 * h, Actions.addTask(GARDEN, "Mend the greenhouse door"))
        // Tomás took it and is on it right now: heartbeats every few minutes for the last quarter of an hour
        post(tomas, now - 19 * h, Actions.taskAction(GARDEN, door.id, "claim"))
        for (ago in listOf(14, 10, 6, 2)) post(tomas, now - ago * 60, Actions.taskAction(GARDEN, door.id, "working"))
        say(maya, GARDEN, now - 5 * h, "Seed swap this Sunday at 11, by the greenhouse. #seeds")
        // activity previews (one shape): a to-do Aroha gave me (it needs me: its line starts open), one Joris finished
        val water = post(aroha, now - 4 * h, Actions.addTask(GARDEN, "Water the seedlings").let { it.copy(tags = it.tags + listOf(listOf("due", "${now + 2 * day}"))) })
        post(aroha, now - 4 * h + 300, Actions.assignTask(GARDEN, water.id, me.pubkey, aroha.pubkey))
        val potatoes = post(joris, now - 2 * day, Actions.addTask(GARDEN, "Order seed potatoes"))
        post(joris, now - 3 * h, Actions.taskAction(GARDEN, potatoes.id, "done"))
        say(aroha, KITCHEN, now - 2 * day, "Thursday dinner: dal, rice, flatbread. **12 seats**, 7 taken.")
        say(sam, KITCHEN, now - day, "Count me in. I can do the dishes.")
        val seats = say(lena, KITCHEN, now - 90 * 60, "Put me down for two seats, please.")
        // Navigation v2: a reaction of mine brings #kitchen into my menu as a recent channel
        post(me, now - 80 * 60, Actions.react(KITCHEN, seats.id, lena.pubkey, "👍"))
        val rice = post(aroha, now - 2 * day + 60, Actions.addTask(KITCHEN, "Buy rice and lentils"))
        // one shape, the to-do: Sam bought them and marked it done, quietly; Aroha thanked him
        post(sam, now - day + 3 * h, Actions.taskAction(KITCHEN, rice.id, "claim"))
        post(sam, now - 20 * h, Actions.taskAction(KITCHEN, rice.id, "done"))
        post(aroha, now - 19 * h, Actions.commentTask(KITCHEN, rice.id, "Thanks Sam! 🙏"))
        // a to-do made from a message, given to me, with a due date (Sat, 9 AM) and a conversation
        val reel = say(lena, KITCHEN, now - 3 * h, "Can someone bring the extension reel from the store room to the hall? The bike stands need two plugs, so the reel, not the orange cable.")
        val cable = post(sam, now - 3 * h + 360, Actions.addTask(KITCHEN, "Bring the extension cable", reel.id))
        post(sam, now - 3 * h + 480, Actions.setTaskDue(cable, cable.content, (now / day + 4) * day + 9 * h))
        post(sam, now - 3 * h + 540, Actions.assignTask(KITCHEN, cable.id, me.pubkey, sam.pubkey))
        post(lena, now - 2 * h, Actions.commentTask(KITCHEN, cable.id, "The reel, the bike stands need two plugs."))
        post(sam, now - 100 * 60, Actions.commentTask(KITCHEN, cable.id, "It should be on the top shelf, by the door."))
        post(aroha, now - 2 * day + 61, Actions.addTask(KITCHEN, "Borrow the big pot from the school"))
        say(kofi, WEBSITE, now - 4 * day, "The new homepage is up as a preview. Opening hours are still wrong, I know.")
        say(maya, WEBSITE, now - 4 * day + 900, "Looks good. Can the dinner sign-up be on the first page?")
        // buttons on messages (SPEC 19.36): versions of the website to approve, one published (closed
        // for everyone), one whose publishing failed for me, one still open
        val kofiSite = "35128:${kofi.pubkey}:website"
        val preview = "https://preview.$DOMAIN/p/${Bech32.npub(kofi.pubkey)}@website"
        fun version(at: Long, text: String): Event = raw(kofi, at, 9, listOf(
            listOf("h", WEBSITE), listOf("a", kofiSite),
            listOf("button", "publish", "Approve and publish", "primary", "belfry:website-publish"),
        ), text)
        fun answer(at: Long, msg: Event, press: Event, ok: Boolean, text: String, code: String? = null) = raw(groups, at, 1985, listOfNotNull(
            listOf("L", "belfry/action-result"), listOf("l", if (ok) "ok" else "error", "belfry/action-result"), listOf("e", msg.id),
            listOf("press", press.id), listOf("p", press.pubkey), listOf("h", WEBSITE),
            code?.let { listOf("code", it) }, if (ok) listOf("closed", "1") else null,
        ), text)
        fun pressOf(p: LocalSigner, at: Long, msg: Event) = post(p, at, sh.belfry.core.model.Buttons.press(msg.id, msg.pubkey, WEBSITE, "publish"))
        val v2 = version(now - 3 * day, "**Website updated**: version 2, with the dinner sign-up on the first page. Preview: $preview\nAn admin can approve it here.")
        answer(now - 3 * day + 400, v2, pressOf(maya, now - 3 * day + 300, v2), true, "Published by Maya Okafor.")
        val v3 = version(now - day - 2 * h, "Version 3: the opening hours are fixed. Preview: $preview")
        answer(now - day - 2 * h + 70, v3, pressOf(me, now - day - 2 * h + 60, v3), false, "Couldn't publish: the site has no index.html.", "failed")
        raw(kofi, now - 2 * h, 9, listOf(
            listOf("h", WEBSITE), listOf("a", kofiSite),
            listOf("button", "publish", "Approve and publish", "primary", "belfry:website-publish"),
            listOf("button", "later", "Not now"),
        ), "Version 4 has the new photos of the garden (https://preview.$DOMAIN/p/${Bech32.npub(kofi.pubkey)}@website). Approve it below, or tell me what to change.")
        // plain requests from the website (collective-belfry requests.md §4b): each card is signed by the
        // asker's website account (not a member), with a Close button for the admins; one closed by Maya, one open
        val visitors = listOf(key("Hana Sato") to "Hana Sato", key("Ruth Adeyemi") to "Ruth Adeyemi")
        visitors.forEachIndexed { i, (k, n) -> post(k, now - 6 * day + i, Actions.saveProfile(JsonObject(emptyMap()), n, "")) }
        var nextVisitor = 0
        fun request(at: Long, type: String, typeName: String, title: String, text: String): Event = raw(visitors[nextVisitor++].first, at, 9, listOf(
            listOf("h", REQUESTS), listOf("subject", title), listOf("request-type", type),
            listOf("button", "close", "Close", "", "belfry:request-close"),
        ), "**$title**\n\n_${typeName}_\n\n$text")
        val r1 = request(now - 5 * day, "talk", "Talk or workshop", "A workshop on mending clothes", "I run a small repair café and could give a two-hour workshop on mending, any Saturday in January. I bring needles and thread.")
        fun requestAnswer(at: Long, msg: Event, press: Event, text: String) = raw(groups, at, 1985, listOf(
            listOf("L", "belfry/action-result"), listOf("l", "ok", "belfry/action-result"), listOf("e", msg.id),
            listOf("press", press.id), listOf("p", press.pubkey), listOf("h", REQUESTS), listOf("closed", "1"),
        ), text)
        val p1 = post(maya, now - 4 * day, sh.belfry.core.model.Buttons.press(r1.id, r1.pubkey, REQUESTS, "close"))
        requestAnswer(now - 4 * day + 2, r1, p1, "Closed by Maya Okafor.")
        raw(groups, now - 4 * day + 3, 1985, listOf(
            listOf("L", "belfry/inbox"), listOf("l", "closed", "belfry/inbox"), listOf("e", r1.id), listOf("h", REQUESTS), listOf("by", maya.pubkey),
        ), "")
        request(now - 3 * h, "enquiry", "General enquiry", "Room for a choir rehearsal?", "Our choir of 14 is looking for a room on Tuesday evenings from February. Is the hall free then, and what would it cost?")
        say(sam, RANDOM, now - 6 * day, "Found a blue bike helmet by the gate. It's on the shelf in the hall.")
        say(tomas, RANDOM, now - 26 * h, "Does anyone want a box of *very* ripe pears?")
        // references (SPEC 19.44): one inside the text (a name), one at the end (a preview box), one I can't open
        say(lena, RANDOM, now - 25 * h, "Pear jam ideas go to https://chat.$DOMAIN/#/c/$KITCHEN and recipes are kept by https://chat.$DOMAIN/#/c/$POD_OPEN for now.")
        say(joris, RANDOM, now - 24 * h, "Seed talk carries on here https://chat.$DOMAIN/#/c/$GARDEN")
        say(aroha, RANDOM, now - 23 * h, "Stewards, the numbers are in https://chat.$DOMAIN/#/c/$POD_CLOSED")
        say(tomas, TOOLS, now - 2 * day, "The long ladder is back on its hook.")
        say(kofi, TOOLS, now - 5 * h, "Borrowing the drill until Saturday, for the community shelves.")
        raw(lena, now - 3 * h, 9021, listOf(listOf("h", TOOLS)), "I'd like to borrow the sander, and I can lend my bike stand.")
        say(ines, POD_OPEN, now - 8 * h, "Chapter 1 to 4 for next time. Tea is on me.")
        say(lena, POD_CLOSED, now - 30 * h, "Draft accounts for last year are in the shared folder. Two receipts are missing.")

        // ---- #hello: a shared inbox -----------------------------------------------------------
        post(maya, t0 + 510, Actions.setInbox(HELLO, true))
        fun card(at: Long, from: String, fromName: String, subject: String, body: String, id: String, verified: Boolean): Event =
            raw(groups, at, 9, listOf(listOf("h", HELLO), listOf("subject", subject), listOf("mail-from", from), listOf("mail-name", fromName), listOf("message-id", id),
                listOf("belfry-auth", if (verified) "pass" else "none"), listOf("client", "belfry-mail")), "**$subject**\n\n$body")
        val c1 = card(now - 28 * h, "noor@school.example", "Noor El Amrani", "Visit with a school class", "Hello, I teach a class of 24 children (age 9). Could we visit the garden one morning in May? We would bring our own gloves.", "<visit-24@school.example>", true)
        raw(groups, now - 26 * h, 9, listOf(listOf("h", HELLO), listOf("subject", "Re: Visit with a school class"), listOf("mail-to", "noor@school.example"), listOf("sent-by", maya.pubkey), listOf("e", c1.id, "", "reply"), listOf("client", "belfry-mail-out")),
            "Dear Noor, with pleasure. Tuesday or Thursday mornings work best. How about 12 May at 9:30?")
        say(lena, HELLO, now - 25 * h, "I can show them the compost. Kids love the worms.")
        // answered: labelled after the reply was delivered (docs/one-shape.md 4)
        post(maya, now - 26 * h + 60, Actions.markAnswered(HELLO, c1.id))
        // reply all: who the mail was for (to / cc), who has it, the team's talk, an internal draft
        val lou = raw(groups, now - 3 * h, 9, listOf(listOf("h", HELLO), listOf("subject", "Park cleaning on Saturday"), listOf("mail-from", "lou@example.com"), listOf("mail-name", "Lou"),
            listOf("message-id", "<park-clean-1@example.com>"), listOf("belfry-auth", "pass"), listOf("to", "hello@$DOMAIN", "hello"), listOf("cc", "dev@example.com", "Dev Patel"),
            listOf("cc", "park@example.org", ""), listOf("client", "belfry-mail"),
            // the bridge's attachments (mail.py: drops.upload's tags), canvas v179 one-shape/email-pictures
            listOf("imeta", "url https://files.$DOMAIN/7d1c0e9a.jpg", "m image/jpeg", "dim 640x480", "alt park-north.jpg"),
            listOf("imeta", "url https://files.$DOMAIN/b42f6a11.jpg", "m image/jpeg", "dim 640x480", "alt park-south.jpg"),
            listOf("imeta", "url https://files.$DOMAIN/0c9e2d74.pdf", "m application/pdf", "alt Route.pdf")),
            "**Park cleaning on Saturday**\n\nHello! Could you lend us rakes and gloves for the park cleaning on Saturday? We'd be about 15.")
        post(maya, now - 3 * h + 360, Actions.assignCard(HELLO, lou.id, maya.pubkey))
        post(maya, now - 3 * h + 420, Actions.postThreadReply(HELLO, lou, "I know Lou, I'll answer. Lena, are the rakes in the shed?"))
        post(lena, now - 3 * h + 960, Actions.postThreadReply(HELLO, lou, "Yes, 12 rakes and a box of gloves."))
        post(me, now - 3 * h + 1500, Actions.mailDraft(HELLO, lou, "Hi Lou, yes! We can lend you 12 rakes and a box of gloves. Pick them up Friday after 6 PM at the hall."))
        // one on me and one on Maya (one shape: the header leads with ✉ N open · 👤 1 on you)
        val bikes = card(now - 20 * h, "sven@example.com", "Sven Berg", "Do you take old bikes?", "We are moving and have three children's bikes that still ride well. Would the workshop take them?", "<bikes-3@example.com>", true)
        post(me, now - 19 * h, Actions.assignCard(HELLO, bikes.id, me.pubkey))
        val party = card(now - 5 * h, "noor.p@example.org", "Noor Haddad", "Room for a birthday?", "Could we rent the hall on a Saturday afternoon in December for a child's birthday, about 15 people?", "<party-12@example.org>", true)
        post(maya, now - 4 * h, Actions.assignCard(HELLO, party.id, maya.pubkey))
        card(now - 2 * h, "delivery@gardenshop.example", "The Garden Shop", "Your order is on its way", "Your order of 6 bags of potting soil will be delivered on Friday between 8 and 12. Someone needs to be there to sign.", "<order-7781@gardenshop.example>", true)
        // CH-96: senders that couldn't be checked: only under "Unverified senders", never in the feed or the counts
        card(now - 30 * h, "win@prize-draw.example", "Prize Desk", "You have won a garden voucher", "Congratulations! Reply with your address and bank details to receive your 500 voucher.", "<win-90@prize-draw.example>", false)
        card(now - 7 * h, "billing@paypa1-secure.example", "Payments", "Action needed: confirm your account", "Your account will be closed in 24 hours. Confirm your details at the link below to keep it open.", "<acct-5521@paypa1-secure.example>", false)

        // the charter (SPEC 19.32): three agreements by me (a steward), two ticked by me, one changed since
        run {
            val t0 = now - 6 * day
            for (d in Charter.create()) post(me, t0, d)
            val a1 = post(me, t0 + 10, Charter.add("We look after each other", "Kind words, good faith.", 1))
            val a2 = post(me, t0 + 20, Charter.add("Shared things come back clean", "", 2))
            val a3 = post(me, t0 + 30, Charter.add("Quiet hours after 22:00", "In the hall and the garden.", 3))
            // my ticks are reactions (ONB-102); Maya's are from before, 2101 `done` (still read)
            post(me, t0 + 100, Charter.agreeTo(a1.id, a1.pubkey))
            post(me, t0 + 110, Charter.agreeTo(a3.id, a3.pubkey))
            post(maya, t0 + 120, Charter.legacyTick(a1.id, true))
            post(maya, t0 + 130, Charter.legacyTick(a2.id, true))
            // a steward reworded the third: my tick is stale, it asks me again
            post(me, now - 2 * day, Charter.edit(a3.id, "Quiet hours after 22:00, every day", "In the hall, the garden and the street.", 3))
        }
        // Requests to join as messages (docs/join-requests.md, ONB-85): the belfry's `joining`, Lina's request signed as her,
        // Maya's 👍 and ☕, a reply from Tomás (never listed as a channel: Members shows it)
        run {
            val j = sh.belfry.core.model.Joining.ID
            lists(j, t0 + 50, listOf(listOf("name", "Requests to join"), listOf("about", "Requests to join the belfry."), listOf("open")), listOf(maya), members)
            val asked = now - 5 * h
            val msg = raw(lina, asked, 9, listOf(listOf("h", j), listOf("request", "join"), listOf("application", "13"), listOf("name", "Lina Moreau"), listOf("username", "lina"), listOf("client", "belfry-join")),
                "I teach pottery and would like to run a Saturday class in the hall.")
            raw(lina, asked - 1, 0, emptyList(), "{\"name\":\"Lina Moreau\"}")
            for ((emoji, at) in listOf("👍" to asked + h, "☕" to asked + h + 5))
                raw(maya, at, 7, listOf(listOf("h", j), listOf("e", msg.id), listOf("p", msg.pubkey), listOf("k", "9")), emoji)
            raw(tomas, asked + 2 * h, 1111, listOf(listOf("h", j), listOf("E", msg.id, "", msg.pubkey), listOf("K", "9"), listOf("P", msg.pubkey),
                listOf("e", msg.id, "", msg.pubkey), listOf("k", "9"), listOf("p", msg.pubkey)), "Could you fix the café's kiln too?")
        }
        // Navigation v2 (docs/one-shape.md §1): the stewards pin the Townsquare and the front desk for everyone
        raw(maya, t0 + 900, 30078, listOf(listOf("d", World.ORDER_D)), sh.belfry.core.model.OneShape.withEveryonePins(null, listOf(GENERAL, HELLO)))
        store.addEvents(events)
        // and I pinned #garden for myself (kept on the device in the demo)
        store.set(PinSync.K_STATE, PinSync.localContent(listOf(GARDEN), now - 3 * day))
        store.set(Session.K_GROUPS_KEY, groups.pubkey)
        store.set(Session.K_BRIDGE, bridge.pubkey)

        // ---- the outbox: one waiting, one refused ------------------------------------------------
        store.putOutbox(OutboxItem("local-demo-refused", Target.GROUPS, 9, "Sent from the train, twice by accident.", listOf(listOf("h", GENERAL), Actions.CLIENT_TAG), now - 20 * 60,
            status = OutboxStatus.FAILED, error = "blocked: you are posting too fast", tries = 1))
        store.putOutbox(OutboxItem("local-demo-waiting", Target.GROUPS, 9, "On my way, see you at the gate.", listOf(listOf("h", GENERAL), listOf("demo", "hold"), Actions.CLIENT_TAG), now - 5 * 60, tries = 1))

        // a change to #random's settings the belfry refused (SPEC 19.37): the header shows the mark
        store.putOutbox(OutboxItem("local-demo-settings", Target.API, 9002, "",
            listOf(listOf("h", RANDOM), listOf("name", "random"), listOf("about", "Anything else: lost and found, spare pears."), listOf("open")), now - 30 * 60,
            status = OutboxStatus.FAILED, error = "invalid: http 403 not_allowed", tries = 1,
            path = "/group-meta", body = "{\"channel\":\"$RANDOM\",\"about\":\"Anything else: lost and found, spare pears.\"}"))

        // ---- direct messages and e-mail (gift wraps to me) ---------------------------------------
        val wraps = ArrayList<Event>()
        suspend fun dm(from: LocalSigner, to: List<LocalSigner>, at: Long, text: String, reactions: List<Pair<LocalSigner, String>> = emptyList(), root: String? = null): String {
            // root: a reply in that message's thread (docs/one-shape.md 3)
            // a note to myself (SPEC 19.66): exactly one p tag, my own account
            val rumor = GiftWrap.rumor(14, from.pubkey, (if (to.all { it === from }) listOf(listOf("p", from.pubkey)) else to.filter { it !== from }.map { listOf("p", it.pubkey) }) + listOfNotNull(root?.let { sh.belfry.core.model.OneShape.dmReplyTag(it) }), text, at)
            wraps.add(GiftWrap.wrap(rumor, me.pubkey, from))
            // reactions to it (canvas home/conversation): a kind 7 rumor, e = the message's rumor id, k = 14
            for ((who, emoji) in reactions) {
                val r = GiftWrap.rumor(7, who.pubkey, listOf(listOf("e", rumor.id, "", from.pubkey), listOf("p", from.pubkey), listOf("k", "14")), emoji, at + 120)
                wraps.add(GiftWrap.wrap(r, me.pubkey, who))
            }
            return rumor.id
        }
        val saturday = dm(maya, listOf(me), now - 26 * h, "Can you open the workshop on Saturday? I'm away until noon.")
        // two replies in its thread (canvas one-shape/dm-thread): "2 replies" under it, not in line
        dm(me, listOf(maya), now - 26 * h + 600, "Does the bike repair group come at 10 again?", root = saturday)
        dm(maya, listOf(me), now - 26 * h + 1200, "Yes, from 10. They bring their own stands.", root = saturday)
        dm(me, listOf(maya), now - 25 * h, "Sure. Where is the key these days?", listOf(maya to "🙏"))
        dm(maya, listOf(me), now - 25 * h + 300, "In the **blue box** behind the seed shelf.", listOf(me to "👍"))
        dm(maya, listOf(me), now - 35 * 60, "The new gate code is 4417. Please don't post it in a channel 🙏")
        // files in a direct message (canvas v109): encrypted like real ones, the ciphertext kept on the device
        suspend fun dmFile(from: LocalSigner, to: List<LocalSigner>, at: Long, res: String, mime: String, name: String? = null, dim: String? = null, duration: Int? = null, group: String? = null) {
            val plain = Demo::class.java.getResourceAsStream("/demo/$res")?.use { it.readBytes() } ?: return
            val sealed = sh.belfry.core.dm.DmFiles.seal(plain)
            store.putBlob("dmc:" + sealed.x, sealed.ciphertext)
            val tags = sh.belfry.core.dm.DmFiles.tags(to.filter { it !== from }.map { it.pubkey }.ifEmpty { listOf(me.pubkey) }, mime, sealed, name = name, dim = dim, duration = duration, group = group)
            val rumor = GiftWrap.rumor(sh.belfry.core.dm.DmFiles.KIND, from.pubkey, tags, Session.LOCAL_BLOB + "dmc:" + sealed.x, at)
            wraps.add(GiftWrap.wrap(rumor, me.pubkey, from))
        }
        val seedlings = "5eed1e95a1b2c3d4"
        dmFile(me, listOf(lena), now - 30 * 60, "seedlings-1.jpg", "image/jpeg", dim = "640x480", group = seedlings)
        dmFile(me, listOf(lena), now - 30 * 60 + 1, "seedlings-2.jpg", "image/jpeg", dim = "640x480", group = seedlings)
        dmFile(me, listOf(lena), now - 30 * 60 + 2, "seedlings-3.jpg", "image/jpeg", dim = "640x480", group = seedlings)
        run {
            val caption = GiftWrap.rumor(14, me.pubkey, listOf(listOf("p", lena.pubkey), listOf("group", seedlings)), "The seedlings came up!", now - 30 * 60 + 3)
            wraps.add(GiftWrap.wrap(caption, me.pubkey, me))
        }
        dmFile(lena, listOf(me), now - 25 * 60, "garden-plan.pdf", "application/pdf", name = "Garden plan 2027.pdf")
        dmFile(lena, listOf(me), now - 20 * 60, "recording.m4a", "audio/mp4", duration = 7)
        val trio = listOf(tomas, lena, me)
        dm(tomas, trio, now - 3 * day, "Shall we buy the wood for the pantry shelves together?")
        dm(lena, trio, now - 3 * day + 600, "Yes. The budget allows 150 EUR.")
        dm(me, trio, now - 3 * day + 900, "I can drive on Friday afternoon.")
        // Notes to myself (docs/one-shape.md, canvas one-shape/notes-thread): a few notes and a picture
        dm(me, listOf(me), now - 4 * day, "Bring the 13 mm spanner back to Tomás.")
        dm(me, listOf(me), now - 27 * h, "Ask Lena about the big soup pots for Sunday")
        dm(me, listOf(me), now - 27 * h + 720, "The seedlings, day 9:")
        dmFile(me, listOf(me), now - 27 * h + 721, "seedlings-1.jpg", "image/jpeg", dim = "640x480")
        dm(me, listOf(me), now - 75 * 60, "Bring the extension reel, 2 plugs")

        val myAddress = "$myUser@$DOMAIN"
        // FILES: (name, type, demo resource) attached after the text (inline pictures, 2026-11-22)
        suspend fun mailIn(at: Long, sender: String, address: String, subject: String, text: String, id: String, verified: Boolean, files: List<Triple<String, String, String>> = emptyList()) {
            val head = "From: \"$sender\" <$address>\r\nTo: <$myAddress>\r\nSubject: $subject\r\nMessage-ID: $id\r\n"
            val body = if (files.isEmpty()) "${head}Content-Type: text/plain; charset=utf-8\r\n\r\n$text\r\n" else {
                val b = "demo-boundary-" + sha256Hex(id).take(8)
                val parts = StringBuilder("--$b\r\nContent-Type: text/plain; charset=utf-8\r\n\r\n$text\r\n")
                for ((name, type, res) in files) {
                    val bytes = Demo::class.java.getResourceAsStream("/demo/$res")?.use { it.readBytes() } ?: continue
                    val b64 = java.util.Base64.getMimeEncoder(76, "\r\n".toByteArray()).encodeToString(bytes)
                    parts.append("--$b\r\nContent-Type: $type; name=\"$name\"\r\nContent-Disposition: attachment; filename=\"$name\"\r\nContent-Transfer-Encoding: base64\r\n\r\n$b64\r\n")
                }
                parts.append("--$b--\r\n")
                "${head}MIME-Version: 1.0\r\nContent-Type: multipart/mixed; boundary=\"$b\"\r\n\r\n$parts"
            }
            val rumor = GiftWrap.rumor(1301, bridge.pubkey, listOf(listOf("email-id", "demo-in-" + sha256Hex(id).take(12)), listOf("mail-from", address), listOf("p", me.pubkey),
                listOf("subject", subject), listOf("belfry-auth", if (verified) "pass" else "none")), body, at)
            wraps.add(GiftWrap.wrap(rumor, me.pubkey, bridge))
        }
        mailIn(now - 5 * h, "Ana Pereira", "ana@example.org", "Visiting next week", "Hi! I'm in town next week and would love to see the commons. Is Wednesday afternoon a good time? Here is our garden last spring, and the map.\n\nAna", "<visit-1@example.org>", true,
            listOf(Triple("garden.jpg", "image/jpeg", "seedlings-2.jpg"), Triple("How to find us.pdf", "application/pdf", "garden-plan.pdf")))
        val answer = Mime.buildMail(myName, myAddress, "ana@example.org", "Re: Visiting next week", "Hi Ana, Wednesday works. Come by at 3, I'll show you around.", DOMAIN, "<visit-1@example.org>", null, now - 4 * h)
        val sentId = "demo-email-1"
        val sent = GiftWrap.rumor(1301, me.pubkey, listOf(listOf("email-id", sentId), listOf("mail-from", myAddress), listOf("rcpt-to", "ana@example.org"), listOf("subject", "Re: Visiting next week")), answer.raw, now - 4 * h)
        wraps.add(GiftWrap.wrap(sent, me.pubkey, me))
        mailIn(now - 50 * 60, "City Office", "permits@cityhall.example", "Street party permit", "Your request for a street party on 14 June was received. Please send the list of neighbours who agreed before 1 May.", "<permit-88@cityhall.example>", false)
        store.addEvents(wraps)

        store.set(DirectMessages.K_REPORTS, buildJsonObject {
            put(sentId, buildJsonObject { put("status", JsonPrimitive("delivered")); put("details", JsonPrimitive("")) })
        }.toString())
        store.set(DirectMessages.K_READ, buildJsonObject {
            put(MailThreads.nostrConv(tomas.pubkey, listOf(lena.pubkey, me.pubkey), me.pubkey), JsonPrimitive(now))
            put("n:" + me.pubkey, JsonPrimitive(now))
            put(MailThreads.mailThreadOf("ana@example.org", "Visiting next week"), JsonPrimitive(now))
        }.toString())
        // the read state (SPEC 19.27): what came in the last two hours is unread, so the drawer shows it
        store.set(ReadSync.K_STATE, sh.belfry.core.read.ReadState(
            s = now - 2 * h,
            d = mapOf(
                MailThreads.nostrConv(tomas.pubkey, listOf(lena.pubkey, me.pubkey), me.pubkey) to now,
                "n:" + me.pubkey to now,
                MailThreads.mailThreadOf("ana@example.org", "Visiting next week") to now,
            ),
        ).serialize())
    }
}
