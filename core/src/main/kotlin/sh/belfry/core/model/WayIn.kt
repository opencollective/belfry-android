package sh.belfry.core.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * The web's way in (collective-belfry docs/membership.md "Applying from the chat (verified)" and
 * "A name and a username"; canvas onboarding/connect, login, login-unknown, apply-*, member-link-name;
 * `vectors/way-in.json` from belfry-ios). Every call is signed (NIP-98) by this phone's applicant key
 * for that belfry. [next] says what the app shows after an answer; its words are the app's own,
 * never the server's text.
 */
object WayIn {
    enum class Screen { CODE, SIGNED_IN, PENDING, UNKNOWN, DECLINED, START, LOG_IN, SIGN_IN_INSTEAD, WITHOUT_PROOF, STAY, OLDER, AGAIN_WITH_PROOF }

    /** One reply in the request's thread as the belfry tells the person asking (names only, never keys; docs/join-requests.md §4). */
    data class ApplyComment(val id: String, val name: String, val text: String, val at: Long, val mine: Boolean, val editedAt: Long? = null)

    /** /apply/status's `thread`: what members said on the request, and how many of each emoji. */
    data class ApplyThread(val id: String, val comments: List<ApplyComment>, val reactions: List<Pair<String, Int>>)

    /** A session on the account, bound to the applicant key (store it like any sign-in). */
    data class Signed(val bunkerUrl: String, val pubkey: String)

    data class Outcome(
        val screen: Screen,
        val message: String? = null,
        val clearsCode: Boolean = false,
        val suggestions: List<String> = emptyList(),
        val proof: String? = null,
        /** The address said ("Signed in as …", Log in filled in): only name@<this domain>. */
        val nip05: String? = null,
        /** /apply/status's own words back: name, username, email, motivation. */
        val pending: Map<String, String>? = null,
        val signed: Signed? = null,
        /** Stage 2: the request's thread (absent: no message, the relay unreadable just now, a week after a decline). */
        val thread: ApplyThread? = null,
    )

    const val SOMEBODY = "Somebody"

    /** One comment, checked field by field (the web's threadOf). */
    fun commentOf(o: JsonObject?): ApplyComment? {
        val id = o.str("id") ?: return null
        val text = o.str("text") ?: return null
        val at = (o?.get("at") as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toLong() ?: 0L
        val edited = (o?.get("edited_at") as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.toLong()
        return ApplyComment(id.take(64), (o.str("name") ?: "").take(100).ifEmpty { SOMEBODY }, text.take(2000), at.coerceAtLeast(0), o.bool("mine") == true, edited)
    }

    fun threadOf(x: kotlinx.serialization.json.JsonElement?): ApplyThread? {
        val t = x as? JsonObject ?: return null
        val id = t.str("id") ?: return null
        val comments = (t["comments"] as? JsonArray)?.mapNotNull { commentOf(it as? JsonObject) } ?: emptyList()
        val reactions = (t["reactions"] as? JsonArray)?.mapNotNull { r ->
            val o = r as? JsonObject ?: return@mapNotNull null
            val e = o.str("emoji")?.take(16) ?: return@mapNotNull null
            val n = o.int("count")?.takeIf { it > 0 } ?: return@mapNotNull null
            e to n
        } ?: emptyList()
        return ApplyThread(id.take(64), comments, reactions)
    }

    // the person asking's side of the thread (the web's ApplyThreadView, chat 14e6efc)
    const val REPLIES = "Replies"
    fun replies(n: Int) = if (n == 0) REPLIES else "$n ${if (n == 1) "reply" else "replies"}"
    const val NO_REPLIES = "Members can ask you questions here. You can reply."
    const val YOU = "You"
    const val REPLY = "Reply"
    const val SEND = "Send"
    const val NOT_SENT = "Not sent. Try again."

    /** What a refused POST /apply/comment says (our words, never the server's text). */
    fun commentRefusal(status: Int, body: JsonObject?): String = when (body.str("error")) {
        "too_many" -> "Too many replies for now. Try again in a while."
        "decided" -> "Your request has been answered: replies are closed."
        "not_found" -> "This request is no longer here."
        "no_thread" -> "This request has no conversation."
        "invalid" -> "Write 1 to 2000 characters."
        "relay", "signer" -> "The belfry can't post it just now. Try again in a moment."
        else -> if (status == 0) "No connection. Try again." else NOT_SENT
    }

    const val TRY_AGAIN = "That did not work. Try again."
    const val CHARS = "Use lowercase letters, digits and dashes, 3 to 30 characters."
    const val RESERVED = "That name is kept for the belfry."

    private val USERNAME = Regex("^[a-z0-9](?:[a-z0-9._-]{0,28}[a-z0-9])?$")
    private val BUNKER = Regex("^bunker://[0-9a-f]{64}(\\?.*)?$")
    private val KEY = Regex("^[0-9a-f]{64}$")

    fun isUsername(s: String): Boolean = USERNAME.matches(s)

    private fun JsonObject?.str(k: String): String? = (this?.get(k) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    private fun JsonObject?.bool(k: String): Boolean? = (this?.get(k) as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject?.int(k: String): Int? = (this?.get(k) as? JsonPrimitive)?.intOrNull

    /** name@DOMAIN only, else null. */
    fun address(nip05: String?, domain: String): String? =
        nip05?.trim()?.lowercase()?.takeIf { it.endsWith("@$domain") && isUsername(it.substringBefore('@')) && it.count { c -> c == '@' } == 1 }

    fun suggestions(body: JsonObject?): List<String> =
        (body?.get("suggestions") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }?.filter(::isUsername)?.take(3) ?: emptyList()

    private fun signed(body: JsonObject?, domain: String): Outcome {
        val bunker = body.str("bunker_url")
        val pubkey = body.str("pubkey")
        if (bunker == null || !BUNKER.matches(bunker) || pubkey == null || !KEY.matches(pubkey)) return Outcome(Screen.STAY, TRY_AGAIN)
        return Outcome(Screen.SIGNED_IN, nip05 = address(body.str("nip05"), domain), signed = Signed(bunker, pubkey))
    }

    /** What `POST /apply/status {"peek": true}` says; null = no answer of the belfry's. */
    enum class Peek { WAITING, IN, DECLINED, NONE }

    fun peek(status: Int, body: JsonObject?): Peek? = if (status !in 200..299 || body.str("error") != null) null else when (body.str("state")) {
        "pending" -> Peek.WAITING
        "approved" -> Peek.IN // `ready` false: fetched already, the ordinary question then leads to the log-in
        "declined" -> Peek.DECLINED
        "none" -> Peek.NONE
        else -> null
    }

    fun next(call: String, status: Int, body: JsonObject?, domain: String): Outcome {
        val error = body.str("error")
        if (error == null && (status == 404 || status == 405)) return Outcome(Screen.OLDER)
        if (status == 202 && body.bool("sent") == true) return Outcome(Screen.CODE)
        // not the belfry's own answer (a Wi-Fi's log-in page): nothing is decided by it
        if (call == "apply/status" && status in 200..299 && body == null) return Outcome(Screen.STAY, TRY_AGAIN)
        if (status in 200..299 && error == null) {
            if (call == "welcome") {
                return if (body.str("username") != null || body.str("nip05") != null) Outcome(Screen.SIGNED_IN, nip05 = address(body.str("nip05"), domain)) else Outcome(Screen.STAY, TRY_AGAIN)
            }
            return when (body.str("state")) {
                "signed_in" -> signed(body, domain)
                "approved" -> if (body.bool("signed_in") == true) signed(body, domain) else Outcome(Screen.LOG_IN, nip05 = address(body.str("nip05"), domain))
                "pending" -> {
                    val back = listOf("name", "username", "email", "motivation").mapNotNull { k -> body.str(k)?.let { k to it } }.toMap()
                    Outcome(Screen.PENDING, pending = back.ifEmpty { null }, thread = threadOf(body?.get("thread")))
                }
                "unknown" -> body.str("proof")?.takeIf { it.isNotEmpty() }?.let { Outcome(Screen.UNKNOWN, proof = it) } ?: Outcome(Screen.STAY, TRY_AGAIN)
                "none" -> Outcome(Screen.START)
                "declined" -> Outcome(Screen.DECLINED)
                // a state we don't know: as none (the lead), the applicant key kept, asked again on the next open
                else -> if (call == "apply/status") Outcome(Screen.START) else Outcome(Screen.STAY, TRY_AGAIN)
            }
        }
        // the code was used but the belfry couldn't post the request yet (503 relay / signer with a proof, docs/join-requests.md §2):
        // the form goes again to /apply/start with the proof, once; never the code again
        if (call == "apply/verify" && status == 503) body.str("proof")?.takeIf { it.isNotEmpty() && it.length < 2000 }?.let { return Outcome(Screen.AGAIN_WITH_PROOF, proof = it) }
        // the lead's ruling: nothing to pick (set already, own key, not a member, not proven) = straight to the chat
        if (call == "welcome" && error in setOf("already_set", "own_key", "not_member", "unverified")) return Outcome(Screen.SIGNED_IN)
        return when (error) {
            "unsupported" -> Outcome(Screen.OLDER)
            "invalid" -> Outcome(Screen.STAY, "That doesn’t look like an e-mail address.")
            "too_many" -> Outcome(Screen.STAY, "Too many codes for now. Try again in half an hour.")
            "wrong_code" -> {
                val left = body.int("tries_left")
                Outcome(Screen.STAY, when {
                    left == null -> "That code is not right."
                    left <= 0 -> "That code is not right. Send a new one."
                    left == 1 -> "That code is not right. 1 try left."
                    else -> "That code is not right. $left tries left."
                }, clearsCode = true)
            }
            "expired" -> Outcome(Screen.STAY, "That code has expired. Send a new one.", clearsCode = true)
            "taken" -> Outcome(Screen.SIGN_IN_INSTEAD, nip05 = address(body.str("nip05"), domain))
            "key_taken" -> Outcome(Screen.STAY, "That did not work. Send a new code and try again.", clearsCode = true)
            "signer" -> Outcome(Screen.STAY, "The belfry’s signer is not answering. Send a new code and try again.", clearsCode = true)
            "proof" -> Outcome(Screen.WITHOUT_PROOF)
            "missing" -> Outcome(Screen.STAY, "Please give your name and a few words on why you would like to join.")
            "unticked" -> Outcome(Screen.STAY, "Please tick each agreement of the charter: joining means agreeing to them.")
            "username_invalid" -> Outcome(Screen.STAY, if (body.str("reason") == "reserved") RESERVED else CHARS)
            "username_taken" -> Outcome(Screen.STAY, "This username is taken.", suggestions = suggestions(body))
            "already_set" -> Outcome(Screen.STAY, "Your username is set already. You change it from your profile.")
            "not_member" -> Outcome(Screen.STAY, "Only members pick a username here.")
            else -> Outcome(Screen.STAY, TRY_AGAIN)
        }
    }

    /** The line under "Pick a username:" for an answer of POST /username/check. */
    fun usernameLine(body: JsonObject, domain: String): String {
        val name = body.str("username") ?: ""
        val offers = usernameOffers(body)
        val tries = when (offers.size) {
            0 -> null
            1 -> offers[0]
            else -> offers.dropLast(1).joinToString(", ") + " or " + offers.last()
        }
        return when (body.str("state")) {
            "available" -> "$name@$domain is available"
            "taken" -> if (tries != null) "Taken. Try $tries" else "Taken. Try another one."
            "invalid" -> if (body.str("reason") == "reserved") RESERVED + (tries?.let { " Try $it" } ?: "") else CHARS
            else -> ""
        }
    }

    /** The suggestions shown as one-tap chips: up to three, in the server's order (taken or reserved only). */
    fun usernameOffers(body: JsonObject): List<String> = when {
        body.str("state") == "taken" -> suggestions(body)
        body.str("state") == "invalid" && body.str("reason") == "reserved" -> suggestions(body)
        else -> emptyList()
    }
}
