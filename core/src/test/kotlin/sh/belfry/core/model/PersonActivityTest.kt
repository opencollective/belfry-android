package sh.belfry.core.model

import sh.belfry.core.nostr.Event
import sh.belfry.core.outbox.Target
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A profile's to-dos, activity and channels (UI-62 / UI-64 / UI-68), its link, and an agent's given name (UI-65). */
class PersonActivityTest {
    private val ana = "a".repeat(64)
    private val bob = "b".repeat(64)
    private val garden = "garden"
    private val secret = "secret"
    private var n = 0
    private val now = 1_793_000_000L

    private fun world(events: List<Event>, me: String = ana, ctx: WorldContext = WorldContext(me = me, domain = "belfry.example", communityName = "Belfry", zone = ZoneId.of("UTC"))) =
        World(events, emptyList(), ctx, null)

    private fun signed(d: Draft, who: String, at: Long): Event {
        n++
        return Event(n.toString(16).padStart(64, '0'), who, at, d.kind, d.tags, d.content)
    }

    private val base: List<Event> = run {
        val out = ArrayList<Event>()
        Actions.createChannel(garden, "garden", "Beds").forEachIndexed { i, d -> out.add(signed(d, ana, now - 30 * 86400 + i)) }
        // a closed channel Ana is not in
        out.add(signed(Draft(Target.GROUPS, 9007, tags = listOf(listOf("h", secret))), bob, now - 20 * 86400))
        out.add(signed(Draft(Target.GROUPS, 9002, tags = listOf(listOf("h", secret), listOf("name", "secret"), listOf("closed"))), bob, now - 20 * 86400 + 1))
        out
    }

    @Test fun activityNeverFromAGroupTheViewerCantRead() {
        val hello = signed(Actions.postMessage(garden, "The seedlings are on the shelf.\nSecond line"), bob, now - 2 * 3600)
        val hidden = signed(Actions.postMessage(secret, "Board prep notes"), bob, now - 3600)
        val w = world(base + hello + hidden)
        val acts = w.personActivity(bob)
        assertEquals(listOf(hello.id), acts.filter { it.what is PersonActivity.What.Wrote }.map { it.id })
        assertEquals("The seedlings are on the shelf.", Profiles.line(w, acts.first { it.id == hello.id }, false))
        assertEquals("#garden · 2 h ago", Profiles.sub(w, acts.first { it.id == hello.id }, now))
        assertTrue(w.activeIn(bob).none { it.group == secret })
        assertEquals(garden, w.activeIn(bob).first().group)
    }

    @Test fun todosFirstAndLeftOutOfRecentActivity() {
        val made = signed(Actions.addTask(garden, "Water the seedlings"), ana, now - 86400)
        val claim = signed(Actions.taskAction(garden, made.id, "claim"), bob, now - 3 * 3600)
        val work = signed(Actions.taskAction(garden, made.id, "working"), bob, now - 60)
        val other = signed(Actions.addTask(garden, "Fix the gate latch"), bob, now - 3 * 86400)
        val done = signed(Actions.taskAction(garden, other.id, "done"), bob, now - 86400)
        val w = world(base + listOf(made, claim, work, other, done))
        val t = w.personTodos(bob, now)
        assertEquals(listOf(made.id), t.working.map { it.task.id })
        assertTrue(t.onIt.isEmpty())
        assertEquals(listOf(other.id), t.done.map { it.task.id })
        assertTrue(Profiles.todoSub(w, t.working.single(), now).startsWith("#garden · working on it"))
        assertEquals("#garden · Yesterday", Profiles.todoSub(w, t.done.single(), now))
        // the to-dos shown above are not lines of Recent activity
        val recent = w.personActivity(bob, skip = t.ids)
        assertTrue(recent.none { it.what is PersonActivity.What.CompletedTodo || it.what is PersonActivity.What.CreatedTodo })
        // without the skip: "Marked done: …"
        val line = w.personActivity(bob).first { it.what is PersonActivity.What.CompletedTodo }
        assertEquals("Marked done: Fix the gate latch", Profiles.line(w, line, false))
        // nothing claimed or done lately: the section is empty
        assertTrue(w.personTodos(ana, now).isEmpty)
    }

    /** CH-118: everybody's stays on each person's profile until they did it themselves. */
    @Test fun everybodysIsOnEachProfile() {
        val made = signed(Actions.addTask(garden, "Read the charter"), ana, now - 86400)
        val gave = signed(Actions.assignEverybody(garden, made.id), ana, now - 3600)
        val w = world(base + listOf(made, gave))
        assertEquals(listOf(made.id), w.personTodos(bob, now).onIt.map { it.task.id })
        val did = world(base + listOf(made, gave, signed(Actions.taskAction(garden, made.id, "done"), bob, now - 60)))
        assertEquals(listOf(made.id), did.personTodos(bob, now).done.map { it.task.id })
        assertEquals(listOf(made.id), did.personTodos(ana, now).onIt.map { it.task.id }, "Ana hasn't")
    }

    @Test fun aClaimedTodoSaysSinceWhen() {
        val made = signed(Actions.addTask(garden, "Label the seed boxes"), ana, now - 5 * 86400)
        val claim = signed(Actions.taskAction(garden, made.id, "claim"), bob, now - 47 * 60)
        val w = world(base + listOf(made, claim))
        assertEquals("#garden · since 47 min", Profiles.todoSub(w, w.personTodos(bob, now).onIt.single(), now))
    }

    @Test fun aLineWithoutMarkdownMarks() {
        val w = world(base)
        assertEquals("Does anyone want a box of very ripe pears?", Profiles.oneLine(w, "Does anyone want a box of *very* ripe pears?"))
        assertEquals("a bold and italic word", Profiles.oneLine(w, "a **bold** and _italic_ word"))
        assertEquals("see example.org for 2*3*4", Profiles.oneLine(w, "see https://example.org/a?key=x for 2*3*4"))
    }

    @Test fun times() {
        val z = ZoneId.of("UTC")
        assertEquals("Just now", Profiles.whenText(now - 10, now, z))
        assertEquals("12 min ago", Profiles.whenText(now - 12 * 60, now, z))
        assertEquals("Yesterday", Profiles.whenText(now - 86400, now, z))
        assertEquals("Today", Profiles.dayGroup(now, now, z))
        assertEquals("Earlier", Profiles.dayGroup(now - 5 * 86400, now, z))
    }

    @Test fun profileLinks() {
        assertEquals("https://chat.belfry.sh/u/lou", ProfileLink.url("belfry.sh", "Lou"))
        assertEquals("lou", ProfileLink.username("lou@belfry.sh", "belfry.sh"))
        assertEquals("https://chat.belfry.sh/u/lou", ProfileLink.of("Lou@Belfry.sh", "belfry.sh"))
        assertNull(ProfileLink.username("lou@other.org", "belfry.sh"))
        assertNull(ProfileLink.username(null, "belfry.sh"))
        assertEquals(ProfileLink("belfry.sh", "lou"), ProfileLink.parse("https://chat.belfry.sh/u/lou"))
        assertEquals(ProfileLink("belfry.sh", "ana.s"), ProfileLink.parse("https://chat.belfry.sh/#/u/Ana.S"))
        assertEquals(ProfileLink("belfry.sh", "lou"), ProfileLink.parse("https://chat.belfry.sh/u/lou/"))
        assertNull(ProfileLink.parse("https://chat.belfry.sh/u/lou/extra"))
        assertNull(ProfileLink.parse("https://chat.belfry.sh/u/lou?x=1"))
        assertNull(ProfileLink.parse("https://chat.belfry.sh/u/npub1x%20y"))
        assertNull(ProfileLink.parse("https://evil.example/u/lou"))
        assertNull(ProfileLink.parse("http://chat.belfry.sh/u/lou"))
    }

    @Test fun inAppPersonLinks() {
        assertEquals(Links.InApp.Profile("lou"), Links.inApp("https://chat.belfry.sh/u/lou", "belfry.sh"))
        assertEquals(Links.InApp.Profile("lou"), Links.inApp("https://chat.belfry.sh/#/u/lou", "belfry.sh"))
        assertEquals(Links.InApp.Person(ana), Links.inApp("https://chat.belfry.sh/#/u/$ana", "belfry.sh"))
        val npub = sh.belfry.core.crypto.Bech32.npub(ana)
        assertEquals(Links.InApp.Person(ana), Links.inApp("https://chat.belfry.sh/#/u/$npub", "belfry.sh"))
        assertNull(Links.inApp("https://chat.other.org/u/lou", "belfry.sh"))
    }

    @Test fun anAgentsGivenNameComesFirst() {
        val agent = "d".repeat(64)
        val ctx = WorldContext(me = ana, domain = "belfry.example", agents = mapOf(agent to ana), agentNames = mapOf(agent to "Lou"))
        assertEquals("Lou", world(base, ctx = ctx).realName(agent))
        // a name for a key that is not a member's agent is not used
        assertEquals("", world(base, ctx = ctx.copy(agents = emptyMap())).realName(agent))
        assertTrue(Profiles.nameOk(" Lou "))
        assertFalse(Profiles.nameOk("   "))
        assertFalse(Profiles.nameOk("x".repeat(61)))
        assertFalse(Profiles.nameOk("Lou‮"))
        val c = sh.belfry.core.net.Community.parse("belfry.example", """{"agents":{"$agent":"$ana"},"agent_names":{"$agent":"Lou","nope":"X"}}""")
        assertEquals(mapOf(agent to "Lou"), c.agentNames)
        assertEquals(c.agentNames, sh.belfry.core.net.Community.fromJsonString(c.toJsonString())?.agentNames)
    }
}
