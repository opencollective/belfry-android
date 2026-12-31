package sh.belfry.core.engine

import sh.belfry.core.FakeRelay
import sh.belfry.core.enc.Enc
import sh.belfry.core.enc.EncKeys
import sh.belfry.core.enc.EncMessages
import sh.belfry.core.net.Community
import sh.belfry.core.nostr.Event
import sh.belfry.core.crypto.Keys
import sh.belfry.core.nostr.LocalSigner

/** A belfry on format 3 for tests that send e-mail: its key, ME's device on the list it signed, and what it reads of what came in. */
internal class MailBelfry(private val me: LocalSigner) {
    private val secret = Keys.generateSecret()
    val key: String = Enc.pub(secret)
    val device = LocalSigner.random()

    fun at(c: Community, relay: FakeRelay): Community {
        relay.stored.add(Enc.signWith(secret, Enc.LIST, System.currentTimeMillis() / 1000 - 600, listOf(listOf("p", me.pubkey), listOf("n", "1"), listOf("device", device.pubkey)), ""))
        return c.copy(belfryPubkey = key)
    }

    /** The first e-mail (kind 1301) that reached the belfry; null: none yet. */
    fun mail(relay: FakeRelay): Event? {
        val msg = relay.published.firstOrNull { it.kind == Enc.MSG && it.tag("p") == key } ?: return null
        return relay.published.filter { it.kind == Enc.KEY && it.tag("p") == key }.firstNotNullOfOrNull { env ->
            try { EncMessages.openPeopleMessage(EncKeys.openPeopleEnvelope(secret, env)!!.rumor.content, msg).rumor } catch (e: Exception) { null }
        }
    }
}
