package sh.belfry.core.enc

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import sh.belfry.core.Vectors
import sh.belfry.core.crypto.Hex
import sh.belfry.core.crypto.sha256Hex
import sh.belfry.core.enc.SharedKeys.Checked
import sh.belfry.core.enc.SharedKeys.orNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** vectors/groupkeys.json is the web's file byte for byte (open-belfry/chat main; pinned in the server too): never edit it here. */
class SharedKeysVectorsTest {
    private val v = Vectors.load("groupkeys.json")
    private val now = v["now"]!!.long()
    private val hosts = v.s("hosts_group"); private val thread = v.s("thread_group")
    private val members = v["members"]!!.jsonObject

    private fun JsonElement.long() = jsonPrimitive.long
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content
    private fun JsonObject.sOrNull(k: String) = this[k]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content
    private fun JsonObject.cases(k: String) = this[k]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.strings(k: String) = this[k]!!.jsonArray.map { it.jsonPrimitive.content }
    private fun ev(section: String, name: String) = assertNotNull(EncJson.event(v[section]!!.jsonObject[name]), "$section $name")
    private fun secret(device: String) = Hex.decode(v["secrets"]!!.jsonObject.s(device))
    private fun code(c: Checked<*>) = when (c) { is Checked.Ok -> "ok"; is Checked.No -> c.why.name.lowercase() }

    private fun trust(which: String, known: (String, Long) -> Int? = { _, _ -> null }) = SharedKeys.Trust(
        v.s("belfry"), assertNotNull(SharedKeys.membersOf(EncJson.event(members[which])!!, v.s("relay"), if (which == "hosts") hosts else thread)), knownListN = known,
    )
    private fun ann(name: String) = assertNotNull(SharedKeys.checkAnnouncement(ev("announcements", name), hosts, trust("hosts"), now).orNull(), name)
    private fun env(name: String) = assertNotNull(SharedKeys.checkThreadEnvelope(ev("thread_envelopes", name), thread, trust("thread"), now).orNull(), name)
    private fun groupSecret(n: String) = ann(n).let { SharedKeys.GroupSecret(v["group_secrets"]!!.jsonObject.s(n), it.Gp, hosts, it.n) }

    @Test fun theFileIsTheWebs() {
        assertEquals("858875d2", sha256Hex(Vectors.file("groupkeys.json").readBytes()).take(8))
        assertEquals("a8c9", sha256Hex(Vectors.file("groupkeys.json").readBytes()).takeLast(4))
        assertEquals(v["stale_after"]!!.long(), SharedKeys.STALE); assertEquals(v["rotate_after"]!!.long(), SharedKeys.ROTATE_AGE)
        assertNull(SharedKeys.membersOf(EncJson.event(members["hosts"])!!, v.s("belfry"), hosts), "only the groups relay's own list")
        assertNull(SharedKeys.membersOf(EncJson.event(members["hosts"])!!, v.s("relay"), thread), "of that group")
    }

    @Test fun announcements() {
        val cases = v.cases("announcement_checks"); assertEquals(17, cases.size)
        for (c in cases) {
            val same = c["known_list_n"] as? JsonObject; val dated = c["known_lists"] as? JsonObject
            val t = trust("hosts") { a, at ->
                same?.get(a)?.jsonPrimitive?.long?.toInt() ?: (dated?.get(a) as? JsonArray)?.map { it.jsonArray }?.filter { it[1].long() <= at }?.maxOfOrNull { it[0].long().toInt() }
            }
            val got = SharedKeys.checkAnnouncement(ev("announcements", c.s("announcement")), hosts, t, now)
            assertEquals(c.s("expect"), code(got), c.s("name"))
            val p = c["parsed"] as? JsonObject ?: continue
            assertEquals(SharedKeys.Announcement(got.orNull()!!.id, hosts, p.s("Gp"), p["n"]!!.long().toInt(), p.sOrNull("prev"), p.s("maker"), p.s("account"), p["at"]!!.long(), p.strings("devices")), got.orNull(), c.s("name"))
        }
        for (c in v.cases("current")) {
            val got = SharedKeys.currentGroupKey(c.strings("valid").map(::ann), c.strings("held").map { ev("announcements", it).id }.toSet())
            assertEquals(ann(c.s("expect")).id, got?.id, c.s("name"))
        }
        assertNull(SharedKeys.currentGroupKey(emptyList()))
        for (c in v.cases("opens")) {
            val got = SharedKeys.openAnnouncement(secret(c.s("device")), ev("announcements", c.s("announcement")), ann(c.s("announcement")))
            assertEquals((c["expect"] as? JsonObject)?.let { Triple(it.s("Gs"), it.s("Gp"), it["n"]!!.long().toInt()) }, (got as Checked.Ok).value?.let { Triple(it.secret, it.Gp, it.n) }, c.s("name"))
        }
        for (c in v.cases("entries_match")) assertEquals(c["expect"]!!.jsonPrimitive.boolean, SharedKeys.entriesMatch(ann(c.s("announcement")), c.strings("devices")), c.s("name"))
        for (c in v.cases("stale")) assertEquals(c["expect"]!!.jsonPrimitive.boolean, SharedKeys.isStale(ann(c.s("announcement")), c["now"]!!.long()), c.s("name"))
        for (c in v.cases("rotation")) assertEquals(c.strings("expect"), SharedKeys.rotationDue(c.sOrNull("announcement")?.let(::ann), c.strings("devices"), c["now"]!!.long()).map { it.name.lowercase() }, c.s("name"))
    }

    @Test fun threads() {
        val cases = v.cases("thread_checks"); assertEquals(9, cases.size)
        for (c in cases) {
            val got = SharedKeys.checkThreadEnvelope(ev("thread_envelopes", c.s("envelope")), thread, trust("thread"), now)
            assertEquals(c.s("expect"), code(got), c.s("name"))
            val p = c["parsed"] as? JsonObject ?: continue
            val g = got.orNull()!!
            assertEquals(listOf(p.s("Tp"), p.s("maker"), p.s("account"), p.sOrNull("prev_thread")), listOf(g.Tp, g.maker, g.account, g.prevThread), c.s("name"))
            assertEquals((p["for"] as? JsonObject)?.let { SharedKeys.ForGroup(it.s("group"), it.s("Gp"), it["n"]!!.long().toInt()) }, g.forGroup, c.s("name"))
            assertEquals(p.strings("devices"), g.devices, c.s("name"))
        }
        val opens = v.cases("thread_opens"); assertEquals(10, opens.size)
        for (c in opens) {
            val e = ev("thread_envelopes", c.s("envelope")); val by = c["by"]!!.jsonObject
            val got = by.sOrNull("device")?.let { SharedKeys.openThread(e, env(c.s("envelope")), secret(it)) } ?: SharedKeys.openThread(e, env(c.s("envelope")), groupSecret(by.s("group")))
            assertEquals((c["expect"] as? JsonObject)?.let { it.s("Ts") to it.s("Tp") }, (got as Checked.Ok).value?.let { it.secret to it.Tp }, c.s("name"))
        }
        for (c in v.cases("thread_current")) assertEquals(c.s("expect"), SharedKeys.currentThreadKey(c.strings("envelopes").map(::env)), c.s("name"))
    }

    @Test fun messages() {
        val cases = v.cases("thread_reads"); assertEquals(7, cases.size)
        for (c in cases) {
            val got = SharedKeys.readThreadMessage(c.s("thread_key"), ev("thread_messages", c.s("message")), thread, trust("thread"))
            assertEquals(c.s("expect"), code(got), c.s("name"))
            val r = c["rumor"] as? JsonObject ?: continue
            val o = got.orNull()!!
            assertEquals(listOf(r.s("pubkey"), r["kind"]!!.long().toString(), r.s("content")), listOf(o.rumor.pubkey, o.rumor.kind.toString(), o.rumor.content), c.s("name"))
            assertEquals(r["tags"]!!.jsonArray.map { t -> t.jsonArray.map { it.jsonPrimitive.content } }, o.rumor.tags, c.s("name"))
            assertEquals(c.s("seal_signer"), o.seal.pubkey, c.s("name"))
        }
    }

    /** What the file has no case for: an entry that opens to something else is refused, never taken. */
    @Test fun anEntryThatLiesIsRefused() {
        val e = ev("announcements", "1"); val a = ann("1")
        assertEquals("entry", code(SharedKeys.openAnnouncement(secret("hd1"), e, a.copy(n = 2))))
        assertEquals("entry", code(SharedKeys.openAnnouncement(secret("hd1"), e, a.copy(group = thread))))
        assertEquals("entry", code(SharedKeys.openThread(ev("thread_envelopes", "start"), env("start").copy(Tp = a.Gp), secret("pd1"))))
        assertEquals("GroupSecret($hosts, 1)", groupSecret("1").toString(), "a secret is never printed")
    }
}
