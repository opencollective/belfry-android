package sh.belfry.core.model

import sh.belfry.core.nostr.Event
import sh.belfry.core.outbox.OutboxItem
import sh.belfry.core.outbox.OutboxStatus
import sh.belfry.core.outbox.Target
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals

/** Whether a group is private, from everything that is said of it. */
class GroupPrivacyTest {
    private val relay = "d".repeat(64)
    private val me = "a".repeat(64)
    private val other = "e".repeat(64)
    private val gid = "pod-garden-00"

    private fun ev(id: String, kind: Int, at: Long, vararg says: String, by: String = if (kind == 39000) relay else me, name: String = "Garden") =
        Event(id.repeat(64), by, at, kind, listOf(listOf(if (kind == 39000) "d" else "h", gid), listOf("name", name)) + says.map { listOf(it) }, "")

    /** I'm in it (a private group I'm not in isn't shown at all). */
    private val members = Event("9".repeat(64), relay, 1, 39002, listOf(listOf("d", gid), listOf("p", me)), "")
    private fun group(events: List<Event>, queued: List<OutboxItem> = emptyList()): Group =
        World(events + members, queued, WorldContext(me = me, domain = "belfry.example", communityName = "Belfry", zone = ZoneId.of("UTC"), groupsRelayKey = relay), null).group(gid)!!

    private fun both(private: Boolean, vararg e: Event) {
        assertEquals(private, group(e.toList()).isPrivate)
        assertEquals(private, group(e.reversed()).isPrivate, "in the other order")
    }

    @Test fun twoOfTheRelaysInOneSecond() {
        for ((a, b) in listOf("1" to "2", "2" to "1")) both(true, ev(a, 39000, 100, "private", "closed"), ev(b, 39000, 100, "public", "open"))
    }

    @Test fun aLaterOneOfTheRelays() {
        both(false, ev("1", 39000, 100, "private"), ev("2", 39000, 101, "public"))
        both(true, ev("1", 39000, 101, "private"), ev("2", 39000, 100, "public"))
    }

    @Test fun anotherKeysCountsForNothing() {
        for (at in listOf(100L, 200L)) {
            both(true, ev("1", 39000, 100, "private"), ev("2", 39000, at, "public", by = other))
            both(false, ev("1", 39000, 100, "public"), ev("2", 39000, at, "private", by = other))
        }
    }

    @Test fun aChangeInTheSameSecond() {
        for (kind in listOf(9007, 9002)) for ((a, b) in listOf("1" to "2", "2" to "1")) {
            both(true, ev(a, 39000, 100, "private"), ev(b, kind, 100, "public"))
            both(true, ev(a, 39000, 100, "public"), ev(b, kind, 100, "private"))
            assertEquals("Garden", group(listOf(ev(a, 39000, 100, "public"), ev(b, kind, 100, "public", name = "Orchard"))).name, "the relay's name")
        }
    }

    @Test fun aLaterChange() {
        both(true, ev("1", 39000, 100, "private"), ev("2", 9002, 200, "public"))
        both(true, ev("1", 39000, 100, "public"), ev("2", 9002, 200, "private"))
        both(false, ev("1", 39000, 100, "private"), ev("2", 9002, 200, "public"), ev("3", 39000, 200, "public"))
        both(true, ev("1", 39000, 100, "private"), ev("2", 39000, 90, "public"), ev("3", 9002, 95, "public"))
    }

    /** Mine that waits or was refused: its name shows, but it doesn't say who can read the group. */
    @Test fun oneOfMineThatDidNotArrive() {
        for (status in listOf(OutboxStatus.QUEUED, OutboxStatus.FAILED)) {
            val mine = OutboxItem("local-1", Target.GROUPS, 9002, "", listOf(listOf("h", gid), listOf("name", "Orchard"), listOf("open"), listOf("public")), 200, status = status)
            val g = group(listOf(ev("1", 39000, 100, "private", "closed")), listOf(mine))
            assertEquals(true, g.isPrivate)
            assertEquals("Orchard", g.name)
        }
    }

    /** Before the relay's copy is here, what people asked for counts. */
    @Test fun onlyChanges() {
        both(true, ev("1", 9007, 100, "private"))
        both(false, ev("1", 9007, 100, "private"), ev("2", 9002, 101, "public"))
        both(true, ev("1", 9007, 100, "public"), ev("2", 9002, 100, "private"))
    }
}
