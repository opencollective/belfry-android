package sh.belfry.core.engine

import sh.belfry.core.enc.Devices
import sh.belfry.core.net.SessionInfo

/**
 * What the screens of encrypted people conversations read (SPEC 19.84; Encrypted canvas encrypted/conversation,
 * who-can-read, who-agent, email-who, not-before, not-large): the lock next to the name, Who can read this, the
 * not-before line. [Session.enc3View] gives the real one (over [Enc3]); the demo has none, a test installs
 * [DemoEnc3View] to draw the format-3 screens.
 */
interface Enc3View {
    /** This device knows its belfry as format 3. */
    val format3: Boolean

    /** The people conversation CONV (`n:`) is encrypted here: a key of it is held, or a message was opened under one. */
    fun encrypted(conv: String): Boolean

    /** The date of CONV's first key known here (the not-before line), or null. */
    fun firstKeyAt(conv: String): Long?

    /** ACCOUNT's devices and readers on its current list, or null while its list isn't known (never which ones). */
    fun count(account: String): Int?

    /** My own current list, or null when this device has none yet ("isn't set up"). */
    fun mine(): MyDevices?

    /** My own sessions (`/me/sessions`): their names and last activity. Null when the belfry can't say (not "none"). */
    suspend fun sessions(): List<SessionInfo>?

    /** UI-72: my sessions as last read on this device, to draw at once while [sessions] asks; null when never read. */
    fun keptSessions(): List<SessionInfo>? = null

    // ---- private groups (SPEC 19.88) ----

    /** H is a private group in format 3 here (the lock in its header, its lines, its rules). */
    fun groupPrivate(h: String): Boolean = false

    /** "Can't check who can read this": H's newest key's entries don't add up to its set. */
    fun groupCantCheck(h: String): Boolean = false

    /** H's key changes (who can read from a key on, who no longer can), among CANDIDATES. */
    fun groupChanges(h: String, candidates: Collection<String>): List<KeyChange> = emptyList()

    /** H's messages waiting here: opening, and with no entry for this device. */
    fun groupWaiting(h: String): Pair<Int, Int> = 0 to 0
}

/** My current list: DEVICES (this one is HERE), READERS (my agent), ADDED = when each first appeared on my lists. */
data class MyDevices(val devices: List<String>, val readers: List<String>, val added: Map<String, Long>, val here: String)

/** One row of "Who can read this" for another person: a count only, never which devices (Xavier, 23 Nov). */
data class OtherReader(val account: String, val count: Int?)

/**
 * One row of mine: a device with its SESSION from /me/sessions (null: none behind it, or KNOWN false: the belfry hasn't
 * answered yet), or my agent (KEY = the agent's key, named by the screen).
 */
data class MyReader(val key: String, val session: SessionInfo?, val known: Boolean, val here: Boolean, val agent: Boolean, val addedAt: Long?) {
    /** The row's name (UI-67); null while /me/sessions hasn't answered (the row shows a placeholder bar). */
    val name: String? get() = if (agent) null else MyDeviceText.name(session, known)
}

/** Everything "Who can read this" shows for one conversation (the web's `WhoCanRead`, enc-v3). */
data class WhoCanRead(
    val mail: Boolean,
    val others: List<OtherReader>,
    val myCount: Int?,
    val mine: List<MyReader>,
    /** this device has no list yet */
    val notSetUp: Boolean,
) {
    companion object {
        /**
         * Who can read CONV: OTHERS (the conversation's other people, sorted by NAME), each with a count; my devices
         * with their sessions from SESSIONS (matched by their client key; null = not answered yet), this device first,
         * then by the date each was added; my agents (readers) after them.
         */
        fun of(view: Enc3View, mail: Boolean, others: List<String>, sessions: List<SessionInfo>?, name: (String) -> String): WhoCanRead {
            val mine = view.mine()
            val byKey = MyDeviceText.byClientKey(sessions.orEmpty())
            val known = sessions != null
            val devs = mine?.devices.orEmpty().sortedWith(compareBy<String> { if (it == mine?.here) 0 else 1 }.thenBy { mine?.added?.get(it) ?: 0L })
            val rows = devs.map { k -> MyReader(k, byKey[k], known, k == mine?.here, false, mine?.added?.get(k)) } +
                mine?.readers.orEmpty().map { k -> MyReader(k, null, known, false, true, mine?.added?.get(k)) }
            return WhoCanRead(
                mail = mail,
                others = if (mail) emptyList() else others.sortedBy { name(it).lowercase() }.map { OtherReader(it, view.count(it)) },
                myCount = mine?.let { it.devices.size + it.readers.size },
                mine = rows,
                notSetUp = mine == null,
            )
        }
    }
}

/** Every word of the format-3 conversation screens (the web's `WhoCanRead.tsx` / `Messages.tsx`, enc-v3). */
object WhoText {
    const val TITLE = "Who can read this"
    const val LOCK = "Encrypted: see who can read this"
    const val OTHERS = "Others"
    const val THIS_DEVICE = "This device"
    const val YOUR_AGENT = "Your agent"
    const val NOT_SET_UP = "This device isn’t set up for encrypted messages yet."
    const val HOW = "How it works"
    const val HOW_1 = "Each message is encrypted on the device that sends it. Only the devices above can read this conversation. The belfry stores and delivers your messages but can’t read them, and neither can its admins. It does see who writes to whom, and when."
    const val HOW_2 = "Each device has its own key, made when it signs in, that never leaves it. When a device is added or removed, the next message uses a new lock, so a removed device can’t read anything new."
    const val MAIL = "E-mail"
    const val MAIL_LEAD = "On the belfry, only your devices can read this conversation."
    const val MAIL_WHO = "By e-mail · not on this belfry"
    const val NOT_BEFORE = "Messages after this are encrypted. Earlier ones are not."
    const val OPENS_ONLINE = "Opens when you’re back online"
    const val YOUR_DEVICES = "Your devices"

    fun mailText(who: String): String =
        "E-mails travel the usual way: they reach the belfry’s mail server unencrypted and are encrypted as soon as they arrive. Your replies leave the same way. Once here, the belfry can’t read them. $who’s mail provider keeps its own copy."

    /** The first line: whose devices can read it (FIRST = each other person's first name). */
    fun lead(mail: Boolean, first: List<String>): String = when {
        mail -> MAIL_LEAD
        first.isEmpty() -> "Only your devices can read your notes." // Notes to myself (encrypted/notes-self-who)
        first.size == 1 -> "Only ${first[0]}’s devices and yours can read this conversation."
        else -> "Only the devices of the people here can read this conversation."
    }

    /** MSG-110, in place of [HOW_1] where the belfry runs an agent among the people. */
    fun howAgents(names: List<String>): String = "Each message is encrypted on the device that sends it, for the devices above. Your belfry holds the key of ${sh.belfry.core.model.Reads.names(names)}, so it can read what is written here and passes it to the model that answers. No other member can read it."

    fun devices(n: Int): String = if (n == 1) "1 device" else "$n devices"

    /** "Sam Rivera (you)": my name in the section's head. */
    fun you(name: String): String = "${name.ifEmpty { "You" }} (you)"

    /** A session's name as the belfry gives it (the web's `nameOf`). */
    fun deviceName(s: SessionInfo?): String = (s?.device?.trim().orEmpty().ifEmpty { s?.applicationName?.trim().orEmpty() }).ifEmpty { "A device" }

    /** The 21st device line (encrypted/edge-21st), its two lines. */
    const val FULL_TITLE = "You have 20 devices signed in"
    const val FULL_TEXT = "Remove one to read encrypted messages here."
}

/**
 * UI-67 (Xavier, open-belfry/server docs/requirements/ui-rules.md; the lead's rulings 2026-11-30, the same on iOS and
 * the web): every list of my devices (Me › Devices, Who can read this) names a device and says one thing under it,
 * from here only. The name: the device the belfry has for the session, else the app's name ("Chat" is the belfry's
 * chat in a browser); never "A device". The line: last seen / active only, never "Added".
 */
object MyDeviceText {
    /** ENC-112: on my list, but in none of the belfry's answers about my sessions and website sign-ins. */
    const val CANT_NAME = "A device this app can’t name"
    const val ACTIVE_NOW = "Active now"
    const val NEVER_USED = "Never used"
    const val CHAT = "Chat in a browser"
    /** A session that names neither its device nor its app (rare): still never "A device". */
    const val UNNAMED = "An unnamed app"
    /** "Active now" while the last activity is at most this old (seconds). */
    const val ACTIVE_FOR = 5 * 60L

    fun byClientKey(rows: List<SessionInfo>): Map<String, SessionInfo> =
        rows.filter { !it.clientPubkey.isNullOrEmpty() }.sortedBy { it.website != null }.associateBy { it.clientPubkey!! }

    /** KNOWN false: /me/sessions hasn't answered (null: the row shows a placeholder bar). S null once known: neither a session nor a website sign-in of mine (ENC-112). */
    fun name(s: SessionInfo?, known: Boolean): String? {
        if (!known) return null
        if (s == null) return CANT_NAME
        s.website?.let { site -> return s.device?.trim()?.takeIf { it.isNotEmpty() }?.let { "$it, on $site" } ?: "A browser, on $site" }
        s.device?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val app = s.applicationName.trim()
        return when {
            app.equals("Chat", ignoreCase = true) -> CHAT
            app.isNotEmpty() -> app
            s.chat -> CHAT
            else -> UNNAMED
        }
    }

    /**
     * The lead's wording, the same on all three (2026-11-30): "Active now" (at most 5 minutes) · "Active 12 minutes ago" /
     * "Active 2 hours ago" (today) · "Active yesterday at 9:05" · "Active 26 Nov at 23:35" · "Never used"; with no
     * session, or while not known: null.
     */
    fun line(s: SessionInfo?, known: Boolean, now: Long, zone: java.time.ZoneId, h24: Boolean = true): String? {
        if (!known || s == null) return null
        val at = sh.belfry.core.enc.EncDeviceText.isoSeconds(s.lastActivity) ?: return NEVER_USED
        val ago = now - at
        if (ago <= ACTIVE_FOR) return ACTIVE_NOW
        val d = java.time.Instant.ofEpochSecond(at).atZone(zone).toLocalDate()
        val today = java.time.Instant.ofEpochSecond(now).atZone(zone).toLocalDate()
        val clock = sh.belfry.core.enc.EncDeviceText.clock(at, zone, h24)
        return when (d) {
            today -> if (ago < 3600) (ago / 60).let { "Active $it minute${if (it == 1L) "" else "s"} ago" }
                else (ago / 3600).let { "Active $it hour${if (it == 1L) "" else "s"} ago" }
            today.minusDays(1) -> "Active yesterday at $clock"
            else -> "Active ${sh.belfry.core.enc.EncDeviceText.day(at, zone)} at $clock"
        }
    }
}

/** The real view over this session's [Enc3] (null in the demo and for a guest's session). */
internal class RealEnc3View(
    private val e: Enc3,
    private val format: () -> Boolean,
    private val mySessions: suspend () -> List<SessionInfo>,
    private val groups: () -> Enc3Groups? = { null },
    private val privateNow: (String) -> Boolean = { false },
    private val kept: () -> List<SessionInfo>? = { null },
) : Enc3View {
    override fun keptSessions(): List<SessionInfo>? = kept()
    override fun groupPrivate(h: String): Boolean = groups() != null && privateNow(h)
    override fun groupCantCheck(h: String): Boolean = groups()?.cantCheck(h) == true
    override fun groupChanges(h: String, candidates: Collection<String>): List<KeyChange> = groups()?.keyChanges(h, candidates) ?: emptyList()
    override fun groupWaiting(h: String): Pair<Int, Int> = groups()?.waiting(h) ?: (0 to 0)
    override val format3: Boolean get() = format()
    override fun encrypted(conv: String): Boolean = e.everEncrypted(conv)
    override fun firstKeyAt(conv: String): Long? = e.firstKeyAt(conv)
    override fun count(account: String): Int? = when (val d = e.devices(account)) {
        is Devices.Listed -> d.chain.current.receivers.size
        else -> null
    }
    override fun mine(): MyDevices? {
        val c = (e.devices(e.me) as? Devices.Listed)?.chain ?: return null
        val cur = c.current
        val added = HashMap<String, Long>()
        for (l in c.lists) for (k in l.receivers) if (k !in added) added[k] = l.createdAt
        return MyDevices(cur.devices, cur.readers, added, e.device.pubkey)
    }
    override suspend fun sessions(): List<SessionInfo>? = try { mySessions() } catch (x: kotlinx.coroutines.CancellationException) { throw x } catch (x: Exception) { null }
}

/**
 * A made-up format-3 view for screenshots and tests (the demo itself stays format 1, SPEC 19.83): ENCRYPTED
 * conversations with their first key's date, COUNTS per account, MINE (null = not set up) and the SESSIONS that name
 * my devices.
 */
class DemoEnc3View(
    val encryptedConvs: Map<String, Long> = emptyMap(),
    val counts: Map<String, Int> = emptyMap(),
    val myDevices: MyDevices? = null,
    /** Null: the belfry hasn't answered (UI-67's placeholder rows). */
    val mySessions: List<SessionInfo>? = emptyList(),
    override val format3: Boolean = true,
    /** SPEC 19.88: private groups drawn as format 3, the ones that can't be checked, their key changes and waits. */
    val privateGroups: Set<String> = emptySet(),
    val cantCheck: Set<String> = emptySet(),
    val changes: Map<String, List<KeyChange>> = emptyMap(),
    val waiting: Map<String, Pair<Int, Int>> = emptyMap(),
) : Enc3View {
    override fun groupPrivate(h: String): Boolean = h in privateGroups
    override fun groupCantCheck(h: String): Boolean = h in cantCheck
    override fun groupChanges(h: String, candidates: Collection<String>): List<KeyChange> = changes[h].orEmpty()
    override fun groupWaiting(h: String): Pair<Int, Int> = waiting[h] ?: (0 to 0)
    override fun encrypted(conv: String): Boolean = conv in encryptedConvs
    override fun firstKeyAt(conv: String): Long? = encryptedConvs[conv]
    override fun count(account: String): Int? = counts[account]
    override fun mine(): MyDevices? = myDevices
    override suspend fun sessions(): List<SessionInfo>? = mySessions
}
