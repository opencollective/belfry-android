package sh.belfry.core.dm

import kotlinx.coroutines.runBlocking
import sh.belfry.core.enc.Enc
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.sealed.Sealing
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** receipts.md §3: every outer event carrying a receipt is ["silent","1"] and ["receipt","1"]; my own message copy only silent. */
class ReceiptCopyTest {
    private val me = LocalSigner.random()
    private val bob = LocalSigner.random()

    @Test fun nip17WrapsOfAReceiptAreMarkedForEveryone() = runBlocking<Unit> {
        val r = GiftWrap.rumor(8576, me.pubkey, listOf(listOf("p", bob.pubkey), listOf("read", "1800000000")), "")
        val toBob = GiftWrap.wrap(r, bob.pubkey, me)
        val toMe = GiftWrap.wrap(r, me.pubkey, me)
        assertTrue(Enc.isReceiptCopy(toBob)); assertTrue(Enc.isReceiptCopy(toMe))
        val msg = GiftWrap.rumor(14, me.pubkey, listOf(listOf("p", bob.pubkey)), "hello")
        val mine = GiftWrap.wrap(msg, me.pubkey, me)
        assertTrue(GiftWrap.isSilent(mine), "my own copy of a message is silent")
        assertFalse(Enc.isReceiptCopy(mine), "and keeps being counted while it waits (Xavier, 2026-11-22)")
        assertFalse(Enc.isReceiptCopy(GiftWrap.wrap(msg, bob.pubkey, me)))
    }

    @Test fun sealedWrapsOfAReceiptAreMarked() {
        val device = LocalSigner.random()
        val lb = LocalSigner.random().pubkey
        val r = GiftWrap.rumor(8576, me.pubkey, listOf(listOf("p", bob.pubkey), listOf("delivered", "1800000000")), "")
        assertTrue(Enc.isReceiptCopy(Sealing.seal(r, device, bob.pubkey, lb)))
        val msg = GiftWrap.rumor(14, me.pubkey, listOf(listOf("p", bob.pubkey)), "hello")
        assertFalse(Enc.isReceiptCopy(Sealing.seal(msg, device, me.pubkey, lb, silent = true)))
    }
}
