package sh.belfry.core.net

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import sh.belfry.core.nostr.Signer
import sh.belfry.core.nostr.arr
import sh.belfry.core.nostr.bool
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.s
import sh.belfry.core.nostr.str

/*
 * Mail client (IMAP and SMTP): open-belfry/server docs/imap.md; boards home/mail-client-* (Home canvas); the web's
 * src/core/imap.ts. A member reads and sends their belfry mail in Thunderbird, Apple Mail, Outlook… Every call is one
 * NIP-98 POST to <api>/imap with an `action`; only where belfry.json has an `imap` block (Community.mailClients).
 *
 * An app password is shown ONCE: it lives in the screen's state only, never in the store, the outbox or any log;
 * nothing here keeps it. These calls never go through the outbox (one holds a password): they need the connection.
 */

/** Where a mail client connects: `server` of status / on. */
data class MailServer(val host: String, val imapPort: Int, val imapSecurity: String, val smtp: List<Pair<Int, String>>, val username: String) {
    companion object {
        fun parse(o: JsonObject?): MailServer? {
            if (o == null) return null
            val host = o.s("host")?.trim()?.takeIf { it.isNotEmpty() && it.length <= 253 } ?: return null
            val imap = o["imap"].obj()
            val smtp = o["smtp"].arr()?.mapNotNull { e -> e.obj()?.let { (it["port"] as? JsonPrimitive)?.intOrNull?.let { p -> p to (it.s("security") ?: "tls") } } }.orEmpty()
            return MailServer(host, (imap?.get("port") as? JsonPrimitive)?.intOrNull ?: 993, imap?.s("security") ?: "tls", smtp, o.s("username").orEmpty())
        }

        /** "SSL/TLS", "STARTTLS". */
        fun security(s: String): String = when (s.lowercase()) { "tls" -> "SSL/TLS"; "starttls" -> "STARTTLS"; else -> s.uppercase() }
    }
}

/** A password's row: never its secret. Times in Unix seconds. */
data class MailPassword(val id: String, val name: String, val created: Long?, val lastUsed: Long?)

data class MailStatus(
    val available: Boolean,
    val on: Boolean,
    val address: String,
    val username: String,
    val server: MailServer?,
    val passwords: List<MailPassword>,
    /** One folder per closed group with an address: the group's address. */
    val folders: List<String>,
) {
    /** "On since 16 Dec": the oldest password's day. */
    val since: Long? get() = passwords.mapNotNull { it.created }.minOrNull()

    companion object {
        fun parse(o: JsonObject): MailStatus {
            val address = o.s("address").orEmpty()
            return MailStatus(
                available = o["available"].bool() != false, on = o["on"].bool() == true, address = address,
                username = o.s("username")?.ifEmpty { null } ?: address, server = MailServer.parse(o["server"].obj()),
                passwords = o["passwords"].arr()?.mapNotNull { e ->
                    val p = e.obj() ?: return@mapNotNull null
                    val id = p.s("id")?.takeIf { it.isNotEmpty() && it.length <= 64 } ?: return@mapNotNull null
                    MailPassword(id, p.s("name")?.trim()?.ifEmpty { null }?.take(60) ?: "Mail client", RemoteApp.time(p["created"]), RemoteApp.time(p["last_used"]))
                }.orEmpty(),
                folders = o["folders"].arr()?.mapNotNull { it.str() }?.filter { it.contains('@') && it.length <= 254 }.orEmpty(),
            )
        }
    }
}

/** A password just made: shown once, then forgotten. Its toString never shows the secret. */
class MailNewPassword(val password: String, val id: String, val name: String, val server: MailServer?) {
    override fun toString(): String = "MailNewPassword($id, $name)"
}

/** `<api>/imap`, NIP-98 signed. Errors: fixed words by the server's `error` code (never its text). */
class MailClientsApi(private val api: BelfryApi, private val signer: Signer) {
    private val url: String get() = api.community.apiBase + "/imap"

    private suspend fun call(body: JsonObject): JsonObject {
        val (status, b) = api.signedFetch(signer, url, "POST", body)
        if (status !in 200..299 || b == null) {
            val code = b?.s("error")?.ifEmpty { null } ?: if (status == 0) "network" else "http"
            throw ApiException(code, status, WORDS[code] ?: OTHER)
        }
        return b
    }

    suspend fun status(): MailStatus = MailStatus.parse(call(buildJsonObject { put("action", JsonPrimitive("status")) }))

    suspend fun on(name: String): MailNewPassword = made(call(buildJsonObject { put("action", JsonPrimitive("on")); put("name", JsonPrimitive(clean(name))) }))

    suspend fun off() { call(buildJsonObject { put("action", JsonPrimitive("off")) }) }

    /** Another password: UNLOCK is one the member already uses (it unwraps the mailbox for the new one, §2). */
    suspend fun create(name: String, unlock: String): MailNewPassword =
        made(call(buildJsonObject { put("action", JsonPrimitive("create")); put("name", JsonPrimitive(clean(name))); put("unlock", JsonPrimitive(unlock.trim())) }))

    suspend fun delete(id: String) { call(buildJsonObject { put("action", JsonPrimitive("delete")); put("id", JsonPrimitive(id)) }) }

    private fun made(b: JsonObject): MailNewPassword {
        val pw = b.s("password")?.takeIf { it.isNotEmpty() } ?: throw ApiException("http", 200, OTHER)
        return MailNewPassword(pw, b.s("id").orEmpty(), b.s("name")?.ifEmpty { null } ?: "Mail client", MailServer.parse(b["server"].obj()))
    }

    companion object {
        fun clean(name: String): String = name.trim().take(60)

        const val OTHER = "That didn’t work. Try again."
        /** The web's words, by error code (docs/imap.md §4). */
        val WORDS = mapOf(
            "imap_off" to "This belfry has mail clients turned off.",
            "guest" to "Mail clients are for members.",
            "agent" to "Mail clients are for members.",
            "not_member" to "Mail clients are for members.",
            "already_on" to "It is already on.",
            "not_on" to "It is off.",
            "invalid" to "A name of 1 to 60 characters.",
            "too_many" to "You have 10 passwords already: remove one first.",
            "unknown_password" to "That password is already gone.",
            "last_password" to "This is your last password: to stop, turn the mail client off.",
            "unlock_needed" to "Type one of your passwords first.",
            "wrong_unlock" to "That password doesn’t open your mailbox. Type one your mail clients already use.",
            "imap_unavailable" to "The mail server didn’t answer. Nothing was changed. Try again in a moment.",
        )
    }
}

/** The screens' words (boards home/mail-client-*; the web's MailClient.tsx). */
object MailClientText {
    const val TITLE = "Mail client"
    const val LEAD = "Read and send your Belfry mail in Thunderbird, Apple Mail or Outlook."
    const val ADDRESS = "Your address"
    const val FOLDERS = "A folder for each group"
    const val FOLDERS_SUB = "Closed groups you’re in that have an address"
    const val SEND = "Send and reply"
    const val SEND_SUB = "As you, or as a group you may reply for"
    const val ONLY_YOU = "Only you can read it"
    const val ONLY_YOU_SUB = "Stored encrypted with your password. Belfry can read it only while your mail client is signed in."
    const val EXTRA = "It’s an extra copy: your mail still comes to Belfry as today. Mail from before you turn it on isn’t in it; channels and private groups aren’t either."
    const val TURN_ON = "Turn on"
    const val ACCESS = "Mail client access"
    const val IN_MAILBOX = "In your mailbox"
    const val INBOX = "Inbox"
    const val PASSWORDS = "Passwords"
    const val MAKE = "Make a password"
    const val MAKING = "Making…"
    const val MAKE_HINT = "One per mail client. Remove one and that mail client stops getting mail."
    const val SETUP = "Setup details"
    const val NEW = "New password"
    const val NEW_LEAD = "Each mail client gets its own password. Name it so you know which is which."
    const val NAME = "Name"
    val SUGGEST = listOf("Thunderbird on laptop", "iPhone Mail", "Outlook at work")
    const val UNLOCK = "A password you already use"
    const val UNLOCK_HINT = "It unlocks your mailbox for the new one. Belfry doesn’t keep it."
    const val SHOWN_ONCE = "Here is the password for this mail client. You’ll see it only now."
    const val KEEP_HINT = "It also unlocks your mailbox. Belfry doesn’t keep it: lost, make a new one."
    const val SET_UP = "Set up the mail client"
    const val SETUP_LEAD = "In your mail client, add an account and choose to set it up yourself (“manual”). Fill in:"
    const val JUST_MADE = "The one you just made"
    const val ANY_PASSWORD = "One from the list: each is shown once, when made"
    const val FIND_REST = "Most mail clients find the rest by themselves once you give your address and password."
    const val DONE = "Done"
    const val OFF_TITLE = "Turn off and delete your mailbox?"
    const val OFF_TEXT = "Your mail clients stop getting mail and their passwords stop working. The mailbox is deleted from the belfry; your messages and groups in Belfry stay. Turning on again starts an empty mailbox."
    const val OFF_CONFIRM = "Turn off and delete"
    const val REMOVE_TEXT = "That mail client stops getting mail. The others keep working."
    const val REMOVE = "Remove"
    const val LAST_TITLE = "This is your last password"
    const val LAST_TEXT = "To stop, turn the mail client off."
    const val DEVICES_TITLE = "Mail client passwords"
    const val DEVICES_HINT = "Read only your mailbox. Remove one and that mail client stops getting mail. Make one in Mail client."
    const val NOT_USED = "Not used yet"

    fun removeTitle(name: String) = "Remove “$name”?"
    fun onSince(day: String?) = "On" + (day?.let { " since $it" } ?: "") + " · only you can read it"

    /** Under a group card sent from a mail app (docs/imap.md §11, board home/mail-client-group-reply). */
    fun via(address: String) = "Sent from a mail client · as $address"

    /** A card's `["via", "mail-client"]`. */
    fun fromMailClient(tags: List<List<String>>): Boolean = tags.any { it.size >= 2 && it[0] == "via" && it[1] == "mail-client" }
}
