package sh.belfry.app

import android.content.Context
import android.security.keystore.KeyPermanentlyInvalidatedException
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import sh.belfry.app.data.KeyBox
import sh.belfry.app.data.KeyGuard
import sh.belfry.app.data.Secrets
import sh.belfry.core.engine.VaultTrouble
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/**
 * The key of the phone's secure storage is replaced only when it is really gone: replacing it signs the person out. The Keystore is a
 * fake here (Robolectric has none); the encryption is real.
 */
@RunWith(RobolectricTestRunner::class)
class KeyGuardTest {
    private class Box : KeyBox {
        var key: SecretKey? = null
        var given = true
        var breaks: Exception? = null
        var deleted = 0
        private var n = 0
        override fun has(): Boolean = key != null
        override fun get(): SecretKey? { breaks?.let { throw it }; return key.takeIf { given } }
        override fun make(): SecretKey = SecretKeySpec(ByteArray(32) { (++n).toByte() }, "AES").also { key = it; given = true; breaks = null }
        override fun delete() { deleted++; key = null }
    }

    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val plain = app.getSharedPreferences("belfry.keystore", Context.MODE_PRIVATE)
    private val kept = app.getSharedPreferences("belfry.secrets", Context.MODE_PRIVATE)
    private val box = Box()
    private var now = 1_000L
    private val hours = 3600_000L
    private var unlocked = true

    /** The app started anew: what was counted in memory is gone. */
    private fun start() = Secrets(app, KeyGuard(box, plain, { kept.all.isEmpty() }, { unlocked }, { now }))
    private fun tries(s: Secrets, n: Int) = repeat(n) { s.tryAgain(); now += 5_000 }
    private fun refuses(s: Secrets) = try { s.set("b", "2"); false } catch (e: Exception) { true }

    @Test fun nullOnceThenFine() {
        val s = start()
        s.set("a", "1")
        box.given = false
        assertNull(s.get("a"))
        assertTrue("nothing is written meanwhile", refuses(s))
        assertFalse("and nothing counts as lost", s.lost("a"))
        assertEquals(VaultTrouble.WAITING, s.trouble())
        box.given = true
        assertEquals("1", s.get("a"))
        assertEquals(VaultTrouble.NONE, s.trouble())
        assertEquals(0, box.deleted)
    }

    @Test fun nullInTwoStarts() {
        start().set("a", "1")
        box.given = false
        val first = start()
        tries(first, 50)
        now += 25 * hours
        assertEquals("one start is not enough", 0, box.deleted)
        val second = start()
        tries(second, 2)
        assertEquals("nor two tries", 0, box.deleted)
        tries(second, 1)
        assertEquals(1, box.deleted)
        assertEquals(VaultTrouble.REPLACED, second.trouble())
        assertTrue(second.lost("a"))
        second.set("a", "new")
        assertEquals("new", second.get("a"))
        // still said at the next start, until they signed in
        val third = start()
        assertEquals("new", third.get("a"))
        assertEquals(VaultTrouble.REPLACED, third.trouble())
        third.told()
        assertEquals(VaultTrouble.NONE, third.trouble())
    }

    /** Two starts minutes apart (a push starts the app too) are one hiccup: hours must have passed. */
    @Test fun manyStartsInAFewMinutes() {
        start().set("a", "1")
        box.given = false
        repeat(20) { tries(start(), 10) }
        assertEquals(0, box.deleted)
        now += 23 * hours
        tries(start(), 10)
        assertEquals(0, box.deleted)
        now += 24 * hours
        tries(start(), 3)
        assertEquals(1, box.deleted)
    }

    /** The phone restarted: its time starts again at zero; only what it ran counts. */
    @Test fun overRestartsOfThePhone() {
        start().set("a", "1")
        box.given = false
        repeat(4) {
            now = 60_000
            tries(start(), 5)
            now = 5 * hours
            tries(start(), 5)
        }
        assertEquals("4 times 5 hours", 0, box.deleted)
        now = 6 * hours
        tries(start(), 5)
        now = 9 * hours + 60_000
        tries(start(), 5)
        assertEquals(1, box.deleted)
    }

    @Test fun triesInOneMomentAreOne() {
        start().set("a", "1")
        box.given = false
        tries(start(), 5)
        now += 25 * hours
        val second = start()
        repeat(20) { second.tryAgain() }
        assertEquals(0, box.deleted)
    }

    @Test fun itWorkedInBetween() {
        start().set("a", "1")
        box.given = false
        tries(start(), 5)
        box.given = true
        assertEquals("1", start().get("a"))
        box.given = false
        now += 25 * hours
        tries(start(), 5)
        assertEquals("counted anew", 0, box.deleted)
    }

    @Test fun aLockedPhone() {
        start().set("a", "1")
        box.given = false
        unlocked = false
        repeat(4) { tries(start(), 10); now += 25 * hours }
        assertEquals(0, box.deleted)
        unlocked = true
        box.given = true
        assertEquals("1", start().get("a"))
    }

    /** An app kept alive for days has no second start: a day later counts as one. */
    @Test fun aDayLaterInTheSameStart() {
        start().set("a", "1")
        box.breaks = java.security.UnrecoverableKeyException("no")
        val s = start()
        tries(s, 5)
        assertEquals(0, box.deleted)
        now += KeyGuard.LATER_MS
        s.tryAgain()
        assertEquals(1, box.deleted)
        s.set("a", "new")
        assertEquals("new", s.get("a"))
    }

    @Test fun oneLastRead() {
        start().set("a", "1")
        box.given = false
        tries(start(), 3)
        now += 25 * hours
        // the third try of the second start fails, the last read right after it doesn't
        var calls = 0
        val late = KeyGuard(object : KeyBox by box { override fun get(): SecretKey? = box.key.takeIf { ++calls > 3 } }, plain, { false }, { true }, { now })
        repeat(2) { assertTrue(runCatching { late.key() }.isFailure); now += 5_000 }
        assertEquals(box.key, late.key())
        assertEquals(4, calls)
        assertEquals(0, box.deleted)
    }

    @Test fun invalidatedIsReplacedAtOnce() {
        val s = start()
        s.set("a", "1")
        box.breaks = java.security.UnrecoverableKeyException("x").apply { initCause(KeyPermanentlyInvalidatedException()) }
        assertNull(s.get("a"))
        assertEquals(1, box.deleted)
        assertEquals(VaultTrouble.REPLACED, s.trouble())
        s.set("a", "new")
        assertEquals("new", s.get("a"))
    }
}
