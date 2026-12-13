package sh.belfry.core.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import sh.belfry.core.crypto.Hex
import sh.belfry.core.dm.Outside
import sh.belfry.core.net.ApiException
import sh.belfry.core.net.OutsideApi
import sh.belfry.core.net.OutsideLookup
import sh.belfry.core.net.OutsideProfile
import sh.belfry.core.net.OutsideSwitch
import sh.belfry.core.nostr.long
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.parseJsonOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * Outside messages for this account (docs/outside-messages.md; MSG-95…103): on only where belfry.json says
 * `"outside": {"messages": true}` and I am a member (never a guest, never an agent: [here]). Their profiles come only
 * through the belfry (`GET /outside-profile`, kept a day, "unknown" an hour; PRIV-21/23: a device never asks a public
 * relay nor fetches an outside picture itself). The decisions about each person live in my `belfry:settings`
 * ([ReceiptSettings.decideOutside]). The demo answers on the device. Port of the web's outside.ts.
 */
class OutsideService internal constructor(private val s: Session) {
    private val demo: Boolean get() = s.localOnly

    /** Outside messages apply to me here: the belfry has them on, I am a member (not a guest, not an agent). */
    fun here(): Boolean = (demoOn || s.community.outsideMessages) && !s.guestSession() && s.me !in s.community.agents.keys && !s.world.value.amGuest

    @Volatile private var demoOn = false

    private class Kept(val p: OutsideProfile?, val at: Long)
    private val profiles = ConcurrentHashMap<String, Kept>()
    private val asking = ConcurrentHashMap.newKeySet<String>()
    private val _version = MutableStateFlow(0)
    /** Bumped when a profile arrived (the screens redraw). */
    val version: StateFlow<Int> get() = _version

    init { load() }

    /** What to show of outside person PK, asked of the belfry when not known or too old (a redraw follows). */
    fun profile(pk: String): OutsideProfile? {
        val c = profiles[pk]
        val now = s.now()
        if (c != null && now - c.at < (if (c.p != null) DAY else HOUR)) return c.p
        if (!demo && Hex.isKey(pk) && here() && asking.add(pk)) {
            s.launchBg {
                try {
                    val p = s.apiCall(write = false) { OutsideApi(it, s.signer).profile(pk) }
                    profiles[pk] = Kept(p, s.now())
                } catch (e: ApiException) {
                    if (e.code == "unknown") profiles[pk] = Kept(null, s.now())
                } catch (e: Exception) {
                } finally {
                    asking.remove(pk)
                    save(); changed()
                }
            }
        }
        return c?.p
    }

    /** The name of outside person PK: never a key or an npub. */
    fun name(pk: String): String = profile(pk)?.shown ?: Outside.SOMEONE

    /** New message: who ADDRESS is (name@domain, a domain, an npub, a key). Throws [ApiException] with fixed words. */
    suspend fun lookup(address: String): OutsideLookup {
        if (demo) {
            val a = address.trim().lowercase()
            val p = DEMO_PEOPLE.values.firstOrNull { it.nip05 == a } ?: throw ApiException("unknown", 404, Outside.lookupWords("unknown"))
            return OutsideLookup(p, false)
        }
        val l = s.apiCall(write = false) { OutsideApi(it, s.signer).lookup(address) }
        if (!l.inside) { profiles[l.profile.pubkey] = Kept(l.profile, s.now()); save(); changed() }
        return l
    }

    /** Me › Privacy: the switch as the belfry says it ({} reads). */
    suspend fun readSwitch(): OutsideSwitch {
        if (demo) return OutsideSwitch(demoSwitch, here(), (s.world.value.myAddress ?: ""))
        return s.apiCall(write = false) { OutsideApi(it, s.signer).switch() }
    }

    suspend fun setSwitch(on: Boolean): OutsideSwitch {
        if (demo) { demoSwitch = on; return readSwitch() }
        return s.apiCall(write = true) { OutsideApi(it, s.signer).switch(on) }
    }
    @Volatile private var demoSwitch = true

    /** Accept / Delete (up to UPTO, the newest message shown) / Block outside person KEY: kept in my settings. */
    suspend fun decide(key: String, state: Outside.State, upto: Long? = null) {
        s.checkWrite()
        s.decideOutside(key, state, upto)
    }

    /** What the Messages screens are given: on or off, my decisions, the names known. */
    internal fun view(people: Map<String, Outside.Entry>): Outside.View {
        if (!here()) return Outside.View.OFF
        val names = HashMap<String, String>()
        for ((k, c) in profiles) c.p?.shown?.let { names[k] = it }
        return Outside.View(true, people, names)
    }

    private fun changed() { _version.value = _version.value + 1; s.outsideChanged() }

    private fun load() {
        val o = parseJsonOrNull(s.store.get(K_PROFILES) ?: "").obj() ?: return
        for ((k, v) in o) {
            val e = v.obj() ?: continue
            val at = e["at"].long() ?: continue
            profiles[k] = Kept(e["p"].obj()?.let { OutsideProfile.parse(it, s.community.apiBase, k) }, at)
        }
    }

    private fun save() {
        if (demo) return
        val now = s.now()
        val keep = profiles.entries.filter { now - it.value.at < DAY }.sortedByDescending { it.value.at }.take(MAX_KEPT)
        val o = buildJsonObject {
            for ((k, c) in keep) put(k, buildJsonObject {
                put("at", JsonPrimitive(c.at))
                c.p?.let { p -> put("p", buildJsonObject {
                    put("pubkey", JsonPrimitive(p.pubkey)); p.name?.let { put("name", JsonPrimitive(it)) }; p.about?.let { put("about", JsonPrimitive(it)) }
                    p.picture?.let { put("picture", JsonPrimitive(it)) }; p.nip05?.let { put("nip05", JsonPrimitive(it)) }
                }) }
            })
        }
        try { s.store.set(K_PROFILES, o.toString()) } catch (e: Exception) { }
    }

    // ---- the demo (tests): the belfry as the web's demo has it ----

    /** Demo only: outside messages on (belfry.json), with the demo's people known. */
    fun demoOn() {
        if (!demo) return
        demoOn = true
        for ((k, p) in DEMO_PEOPLE) profiles[k] = Kept(p, s.now())
        changed()
    }

    companion object {
        const val K_PROFILES = "kept-outside-profiles"
        const val DAY = 86_400L
        const val HOUR = 3_600L
        const val MAX_KEPT = 500
        val NOOR = "1111111111111111111111111111111111111111111111111111111111111111"
        val KAI = "2222222222222222222222222222222222222222222222222222222222222222"
        /** The demo's outside people (Messages v75 boards: Noor Haddad, Kai). */
        val DEMO_PEOPLE: Map<String, OutsideProfile> = mapOf(
            NOOR to OutsideProfile(NOOR, "Noor Haddad", null, null, "noor@harbor.example"),
            KAI to OutsideProfile(KAI, "Kai", null, null, null),
        )
    }
}
