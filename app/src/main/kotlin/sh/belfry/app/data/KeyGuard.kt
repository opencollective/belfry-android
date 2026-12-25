package sh.belfry.app.data

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.os.UserManager
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import sh.belfry.core.engine.VaultTrouble
import java.security.KeyStore
import java.security.KeyStoreException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** The one key [Secrets] encrypts with, in the Android Keystore (tests: a fake). Any of these may throw. */
interface KeyBox {
    fun has(): Boolean
    /** Null: it is there and isn't given. */
    fun get(): SecretKey?
    fun make(): SecretKey
    fun delete()
}

class AndroidKeyBox : KeyBox {
    private fun store() = KeyStore.getInstance(PROVIDER).apply { load(null) }
    override fun has(): Boolean = store().containsAlias(Secrets.ALIAS)
    override fun get(): SecretKey? = store().getKey(Secrets.ALIAS, null) as? SecretKey
    override fun delete() = store().deleteEntry(Secrets.ALIAS)
    override fun make(): SecretKey {
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        gen.init(
            KeyGenParameterSpec.Builder(Secrets.ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private companion object { const val PROVIDER = "AndroidKeyStore" }
}

/**
 * When a new key may take the old one's place (the lead and belfry-encryption, 2026-12-25). Replacing it makes everything [Secrets]
 * keeps unreadable for good and signs the person out, so never for a hiccup:
 *  - nothing is kept, or there is no key: a new one;
 *  - Android says the key is invalidated for good: at once;
 *  - it is there and isn't given: only with the phone unlocked since it started, after [TRIES] tries in each of two starts of the app
 *    (or, an app kept alive for long, again [LATER_MS] after the first), [FLOOR_MS] after the first of them at least (two starts can
 *    be minutes apart, and a Keystore is slow after a system update; measured without the phone's clock: [waited]), and after one last read.
 * Until then [key] throws: nothing is written and nothing is lost. What is counted is kept in plain preferences, no secret in it.
 * One per process ([Secrets] is made in several places).
 */
class KeyGuard(
    private val box: KeyBox,
    private val plain: SharedPreferences,
    private val nothingKept: () -> Boolean,
    private val unlocked: () -> Boolean,
    private val nowMs: () -> Long = SystemClock::elapsedRealtime,
) {
    private var tries = 0
    private var lastTryAt = 0L
    /** When this start was last counted as one that failed (0: not yet). */
    private var countedAt = 0L

    @Synchronized
    fun key(): SecretKey {
        val there = try { box.has() } catch (e: Exception) { return failed(e) }
        if (!there) return make(signedOut = !nothingKept())
        val k = try { box.get() } catch (e: Exception) { return if (invalidated(e)) replace() else failed(e) }
        return if (k != null) well(k) else failed(null)
    }

    /** The key was given and Android refused to use it for good ([invalidated]); WORKS says so of one: another thread may have replaced it already. */
    @Synchronized
    fun refused(works: (SecretKey) -> Boolean): SecretKey {
        val now = try { box.get() } catch (e: Exception) { null }
        return if (now != null && works(now)) now else replace()
    }

    private fun replace(): SecretKey {
        box.delete()
        return make(signedOut = !nothingKept())
    }

    private fun make(signedOut: Boolean): SecretKey {
        val k = box.make()
        tries = 0; countedAt = 0
        plain.edit().remove(STARTS).remove(WAITED).remove(SEEN_AT).apply { if (signedOut) putBoolean(REPLACED, true) }.commit()
        return k
    }

    private fun well(k: SecretKey): SecretKey {
        tries = 0; countedAt = 0
        if (plain.contains(STARTS)) plain.edit().remove(STARTS).remove(WAITED).remove(SEEN_AT).commit()
        return k
    }

    private fun failed(why: Exception?): SecretKey {
        // nothing kept: nothing to lose, and a phone without a working Keystore says so to its caller
        if (nothingKept()) return if (why != null) throw why else replace()
        val now = nowMs()
        if (tries == 0 || now - lastTryAt >= SPACE_MS) { tries++; lastTryAt = now }
        if (tries >= TRIES && isUnlocked()) {
            if (countedAt == 0L || now - countedAt >= LATER_MS) {
                countedAt = maxOf(now, 1)
                plain.edit().putInt(STARTS, plain.getInt(STARTS, 0) + 1).commit()
            }
            if (waited(now) >= FLOOR_MS && plain.getInt(STARTS, 0) >= 2) {
                (try { if (box.has()) box.get() else null } catch (e: Exception) { null })?.let { return well(it) } // one last read
                return replace()
            }
        }
        throw KeyStoreException("the key is there but can't be read now", why)
    }

    /**
     * How long it has failed, only as far as the phone can prove: the time since it was last seen failing in the same run of the
     * phone, or since the phone started. The date plays no part, so setting it can't shorten the wait; time switched off isn't counted.
     */
    private fun waited(now: Long): Long {
        val last = plain.getLong(SEEN_AT, -1)
        val w = plain.getLong(WAITED, 0) + if (last < 0) 0 else if (now >= last) now - last else now
        plain.edit().putLong(WAITED, w).putLong(SEEN_AT, now).commit()
        return w
    }

    private fun isUnlocked() = try { unlocked() } catch (e: Exception) { false }

    /** What the person should be told. */
    @Synchronized
    fun trouble(): VaultTrouble = when {
        plain.getBoolean(REPLACED, false) -> VaultTrouble.REPLACED
        tries > 0 -> VaultTrouble.WAITING
        else -> VaultTrouble.NONE
    }

    /** They signed in again: said enough. */
    fun told() { if (plain.contains(REPLACED)) plain.edit().remove(REPLACED).apply() }

    companion object {
        const val TRIES = 3
        const val SPACE_MS = 2_000L
        const val LATER_MS = 24 * 3600_000L
        const val FLOOR_MS = 24 * 3600_000L
        private const val WAITED = "failed-for"
        private const val SEEN_AT = "failed-seen-at"
        private const val STARTS = "failed-starts"
        private const val REPLACED = "key-replaced"

        fun invalidated(e: Throwable?): Boolean = generateSequence(e) { it.cause }.take(8).any { it is KeyPermanentlyInvalidatedException }

        private var shared: Pair<Context, KeyGuard>? = null

        @Synchronized
        fun of(app: Context, nothingKept: () -> Boolean): KeyGuard = shared?.takeIf { it.first === app }?.second ?: KeyGuard(
            AndroidKeyBox(), app.getSharedPreferences("belfry.keystore", Context.MODE_PRIVATE), nothingKept,
            unlocked = { app.getSystemService(UserManager::class.java).isUserUnlocked },
        ).also { shared = app to it }
    }
}
