package sh.belfry.app.data

import android.content.Context
import sh.belfry.core.crypto.Random
import sh.belfry.core.crypto.sha256Hex
import java.io.File

/**
 * Private files as plain files: Android's viewers and players can only be given a file, so one somebody opens or plays is written,
 * decrypted, to this app's own cache. Each belongs to an account and goes with it; an opened one also after an hour (looked at when
 * the app starts and when another is opened).
 */
object PrivateFiles {
    private const val HOUR_MS = 3_600_000L
    private fun open(c: Context) = File(c.cacheDir, "open")
    private fun play(c: Context) = File(c.cacheDir, "play")
    private fun folder(account: String) = sha256Hex(account).take(16)

    /** A new place for a file called NAME that ACCOUNT opens: a folder of its own, so two with one name never meet. */
    fun toOpen(c: Context, account: String, name: String, now: Long = System.currentTimeMillis()): File {
        old(c, now)
        val safe = name.replace(Regex("[^A-Za-z0-9._ -]"), "_").trim('.', ' ').take(120).ifBlank { "file" }
        return File(File(File(open(c), folder(account)), Random.hex(8)).apply { mkdirs() }, safe)
    }

    /** Where ACCOUNT's voice message KEY is played from. */
    fun toPlay(c: Context, account: String, key: String): File = File(File(play(c), folder(account)).apply { mkdirs() }, key.filter { it.isLetterOrDigit() }.take(32) + ".m4a")

    /** ACCOUNT leaves this phone. */
    fun forget(c: Context, account: String) { for (d in listOf(open(c), play(c))) File(d, folder(account)).deleteRecursively() }

    /**
     * The app starts, with these ACCOUNTS on the phone: what belongs to none of them goes (also everything earlier versions left:
     * their files say no account, and are made again when asked for), and what was opened over an hour ago.
     */
    fun sweep(c: Context, accounts: Collection<String>, now: Long = System.currentTimeMillis()) {
        val here = accounts.mapTo(HashSet()) { folder(it) }
        for (d in listOf(open(c), play(c))) d.listFiles()?.forEach { if (it.name !in here) it.deleteRecursively() }
        old(c, now)
    }

    private fun old(c: Context, now: Long) {
        for (a in open(c).listFiles().orEmpty()) for (one in a.listFiles().orEmpty()) if (now - one.lastModified() > HOUR_MS) one.deleteRecursively()
    }
}
