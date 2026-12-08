package sh.belfry.core.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import sh.belfry.core.model.World
import sh.belfry.core.model.WorldContext
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.typing.Typing
import sh.belfry.core.typing.TypingPlace
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * MSG-43: everything in a private group is encrypted, so no typing event (kind 20100, `h` in the clear) is sent or
 * shown there, whatever the group's write format (the lead, 2026-12-07, after iOS found one).
 */
class PrivateTypingTest {
    private val me = LocalSigner.random()
    private val ben = LocalSigner.random().pubkey
    private val relayKey = "d".repeat(64)
    private val now = 1_795_000_000L
    private var n = 0

    private fun ev(pk: String, kind: Int, tags: List<List<String>>): Event {
        n++
        return Event(n.toString(16).padStart(64, '0'), pk, now - 100, kind, tags, "")
    }

    private val world = World(
        listOf(
            ev(relayKey, 39000, listOf(listOf("d", "pod-garden-00"), listOf("name", "Garden"), listOf("closed"), listOf("private"))),
            ev(relayKey, 39002, listOf(listOf("d", "pod-garden-00"), listOf("p", me.pubkey), listOf("p", ben))),
            ev(relayKey, 39000, listOf(listOf("d", "general"), listOf("name", "General"), listOf("open"), listOf("public"))),
        ),
        emptyList(), WorldContext(me = me.pubkey, domain = "belfry.example", zone = ZoneId.of("UTC")), null,
    )

    /** Not in format 3: only the group's Private mark says so. */
    private val typing = SessionTyping(
        CoroutineScope(Dispatchers.Unconfined), me.pubkey, me, { now }, { now.toDouble() },
        { null }, { world }, { true }, { false },
    )

    private fun typingEvent(group: String) = Event("f".repeat(64), ben, now, Typing.KIND, listOf(listOf("h", group)), "")

    @Test fun theWorldKnowsWhichGroupIsPrivate() {
        assertTrue(world.group("pod-garden-00")!!.isPrivate)
        assertFalse(world.group("general")!!.isPrivate)
    }

    @Test fun aPrivateGroupSendsNone() {
        assertFalse(typing.allowed(TypingPlace.channel("pod-garden-00")))
        assertFalse(typing.allowed(TypingPlace.thread("pod-garden-00", "a".repeat(64))))
        assertTrue(typing.allowed(TypingPlace.channel("general")))
    }

    /** typing.md §7: a 28572 is a typing event (handled here, never stored); without format 3 on this device none opens. */
    @Test fun anEncryptedTypingEventIsHandledNeverStored() {
        val e = Event("e".repeat(64), ben, now, sh.belfry.core.enc.EncTyping.KIND, listOf(listOf("h", "pod-garden-00"), listOf("d", "c".repeat(64))), "{}")
        assertTrue(typing.offer(e))
        assertEquals(emptyList(), typing.state.value.who(TypingPlace.channel("pod-garden-00")))
    }

    @Test fun aPrivateGroupShowsNone() {
        assertTrue(typing.offer(typingEvent("pod-garden-00")), "still handled here (never stored)")
        assertEquals(emptyList(), typing.state.value.who(TypingPlace.channel("pod-garden-00")))
        typing.offer(typingEvent("general"))
        assertEquals(listOf(ben), typing.state.value.who(TypingPlace.channel("general")))
    }
}
