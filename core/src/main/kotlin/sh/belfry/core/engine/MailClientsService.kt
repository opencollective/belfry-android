package sh.belfry.core.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import sh.belfry.core.net.ApiException
import sh.belfry.core.net.MailClientsApi
import sh.belfry.core.net.MailNewPassword
import sh.belfry.core.net.MailPassword
import sh.belfry.core.net.MailServer
import sh.belfry.core.net.MailStatus

/**
 * Mail client (docs/imap.md): `Session.mailClients`. Members only, where belfry.json has `imap` (`here()`). Every call
 * needs the connection (one carries a password): never the outbox. The status is kept in memory only (it is small and
 * read again on each visit); a password just made is handed back once and never kept here.
 * The demo answers on the device.
 */
class MailClientsService internal constructor(private val s: Session) {
    private val demo: Boolean get() = s.localOnly

    private val _status = MutableStateFlow<MailStatus?>(null)
    /** The last answer of `status`, null until one came. */
    val status: StateFlow<MailStatus?> = _status

    /** The Mail client row shows: this belfry offers it and I'm a member (not a guest, not an agent). */
    fun here(): Boolean = (demo || s.community.mailClients) && !s.guestSession() && s.me !in s.community.agents.keys && !s.world.value.amGuest

    private suspend fun <T> api(block: suspend (MailClientsApi) -> T): T = s.apiCall(write = true) { block(MailClientsApi(it, s.signer)) }

    suspend fun refresh(): MailStatus {
        val st = if (demo) demoStatus() else api { it.status() }
        _status.value = st
        return st
    }

    /** Turn on with a first password named NAME. */
    suspend fun turnOn(name: String): MailNewPassword {
        val made = if (demo) demoMake(MailClientsApi.clean(name)) else api { it.on(name) }
        try { refresh() } catch (e: Exception) { }
        return made
    }

    /** Another password; UNLOCK = one already in use (never kept). */
    suspend fun create(name: String, unlock: String): MailNewPassword {
        val made = if (demo) {
            if (unlock.trim() != demoUnlock) throw ApiException("wrong_unlock", 403, MailClientsApi.WORDS.getValue("wrong_unlock"))
            demoMake(MailClientsApi.clean(name))
        } else api { it.create(name, unlock) }
        try { refresh() } catch (e: Exception) { }
        return made
    }

    suspend fun delete(id: String) {
        if (demo) {
            if (demoPasswords.size <= 1) throw ApiException("last_password", 409, MailClientsApi.WORDS.getValue("last_password"))
            demoPasswords = demoPasswords.filter { it.id != id }
        } else api { it.delete(id) }
        try { refresh() } catch (e: Exception) { }
    }

    suspend fun turnOff() {
        if (demo) { demoOn = false; demoPasswords = emptyList() } else api { it.off() }
        try { refresh() } catch (e: Exception) { }
    }

    // the demo's belfry
    internal var demoOn = false
    internal var demoPasswords: List<MailPassword> = emptyList()
    /** The demo's unlock: the first password made here (tests read it from what `turnOn` hands back). */
    private var demoUnlock: String? = null
    private val demoServer = MailServer("mail.${Demo.DOMAIN}", 993, "tls", listOf(465 to "tls", 587 to "starttls"), "")

    private fun demoAddress(): String = (s.world.value.profiles[s.me]?.nip05?.substringBefore('@')?.ifEmpty { null } ?: "you") + "@" + Demo.DOMAIN

    private fun demoStatus() = MailStatus(
        available = true, on = demoOn, address = demoAddress(), username = demoAddress(), server = if (demoOn) demoServer else null,
        passwords = demoPasswords, folders = if (demoOn) listOf("garden@${Demo.DOMAIN}", "kitchen@${Demo.DOMAIN}") else emptyList(),
    )

    private fun demoMake(name: String): MailNewPassword {
        if (name.isEmpty()) throw ApiException("invalid", 400, MailClientsApi.WORDS.getValue("invalid"))
        val now = s.now()
        val id = "pw-${demoPasswords.size + 1}"
        // a made-up password for the demo only: never kept anywhere but this in-memory check
        val pw = (1..4).joinToString("-") { i -> listOf("lark", "moss", "fern", "tide", "reed", "dune", "pine", "wren")[((now / 7 + i * 3 + demoPasswords.size) % 8).toInt()] }
        if (demoUnlock == null) demoUnlock = pw
        demoOn = true
        demoPasswords = demoPasswords + MailPassword(id, name, now, null)
        return MailNewPassword(pw, id, name, demoServer)
    }

}
