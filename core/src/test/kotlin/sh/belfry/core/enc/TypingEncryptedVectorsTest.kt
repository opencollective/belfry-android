package sh.belfry.core.enc

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import sh.belfry.core.Vectors
import sh.belfry.core.crypto.sha256
import sh.belfry.core.crypto.sha256Hex
import sh.belfry.core.nostr.Event
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * vectors/typing-encrypted.json (collective-belfry docs/typing.md §7 @a7f508c: typing in an encrypted conversation, kind
 * 28572), the web chat's file byte for byte (f70f79d; written by its tools/vectors/gen-typing-encrypted.mjs, checked by its
 * tools/vectors/check.mjs). Never edit it here: copy a new one and update [PINNED]. Every case is run; on top of what the
 * web's checker asserts, the people copies and the group event are made again here with the generator's fixed keys,
 * nonces and aux and compared byte for byte. Test keys sha256("belfry-vector:<name>"), nonces sha256("nonce:<label>:<i>"),
 * aux 32 zero bytes, one-time keys sk("once:<label>"); a typing event's seal is dated as its outer event.
 */
class TypingEncryptedVectorsTest {
    private val v = Vectors.load("typing-encrypted.json")

    private fun o(e: JsonElement?) = e as JsonObject
    private fun a(e: JsonElement?) = e as JsonArray
    private fun s(e: JsonElement?) = (e as JsonPrimitive).content
    private fun l(e: JsonElement?) = (e as JsonPrimitive).long
    private fun ev(e: JsonElement?): Event = assertNotNull(EncJson.event(e), "a signed event in the file")
    private fun norm(e: JsonElement?): Any? = when (e) {
        null, JsonNull -> null
        is JsonObject -> e.mapValues { norm(it.value) }
        is JsonArray -> e.map { norm(it) }
        is JsonPrimitive -> if (e.isString) e.content else e.booleanOrNull ?: e.longOrNull ?: e.content
    }

    private fun sk(name: String) = sha256("belfry-vector:$name".toByteArray(Charsets.UTF_8))
    private fun nonce(label: String): (Int) -> ByteArray = { i -> sha256("nonce:$label:$i".toByteArray(Charsets.UTF_8)) }
    private val aux = ByteArray(32)
    private fun fixed(label: String, at: Long) = Fixed(at, at, sk("once:$label"), nonce(label), aux)

    private val keys = o(v["keys"])
    private fun key(name: String) = s(keys[name])
    private val belfry = s(v["belfry"])
    private val lists: List<Event> = a(v["lists"]).map { ev(it) }
    /** §20: a chain, SERVICE (exactly the belfry key), or Unknown, from the file's lists (those of encrypted.json). */
    private val chains: (String) -> Devices = { acc -> Devices.of(acc, belfry, null, EncLists.chainOf(lists, belfry, acc)) }

    private val people = o(v["people"])
    private val group = o(v["group"])

    /** The web's TypingSeen as JSON would hold it (absent fields left out). */
    private fun view(x: EncTyping.Seen?): Any? = x?.let {
        buildMap<String, Any?> {
            put("from", it.from); put("at", it.at); put("stop", it.stop)
            it.h?.let { h -> put("h", h) }
            it.root?.let { r -> put("root", r) }
            it.peers?.let { p -> put("peers", p) }
        }
    }

    @Test fun theFileIsTheWebsCopy() {
        assertEquals(PINNED, sha256Hex(Vectors.file("typing-encrypted.json").readBytes()))
        assertEquals(setOf("about", "keys", "belfry", "lists", "skew", "people", "group"), v.keys, "a section was added or removed: teach this test")
        assertTrue(s(v["about"]).isNotEmpty())
    }

    @Test fun keysAndConstants() {
        for ((name, pub) in keys) assertEquals(s(pub), Enc.pub(sk(name)), name)
        assertEquals(belfry, key("belfry"))
        assertEquals(EncTyping.SKEW, l(v["skew"]))
        assertEquals(10L, EncTyping.SKEW)
        val pk = EncKeys.newKey(sk("typing-conv-key"))
        assertEquals(s(people["K"]), pk.pub)
        assertEquals(s(people["k"]), pk.secret)
        val gk = EncKeys.newKey(sk("typing-group-key"))
        assertEquals(s(group["K"]), gk.pub)
        assertEquals(s(group["k"]), gk.secret)
        assertEquals(s(people["key_people"]), EncKeys.peopleId(a(people["people"]).map { s(it) }))
    }

    @Test fun peopleSend() {
        val send = o(people["send"])
        val K = s(people["K"])
        val k = s(people["k"])
        val sam = key("sam")
        val all = a(people["people"]).map { s(it) }
        val fileRumor = o(send["rumor"])
        val rumor = EncTyping.rumor(sam, listOf(listOf("p", key("agent")), listOf("p", key("lina"))), 3300)
        assertEquals(s(fileRumor["id"]), rumor.id, "the rumor")
        assertEquals(EncTyping.RUMOR, rumor.kind)
        val events = a(send["events"]).map { ev(it) }
        // one per OTHER person, none to the sender
        assertEquals(l(send["expect_count"]).toInt(), events.size)
        assertEquals(all.size - 1, events.size)
        assertTrue(events.none { it.tags[0][1] == sam })
        // kind 28572, tags p then d = alias(K, p)
        assertEquals(norm(send["expect_tags"]), events.map { it.tags })
        for (e in events) {
            assertEquals(EncTyping.KIND, e.kind)
            assertEquals(EncKeys.alias(K, e.tags[0][1]), e.tags[1][1])
            assertTrue(e.pubkey != sam, "never the sender's key outside")
            val opened = EncMessages.openPeopleMessage(k, e, EncTyping.KIND)
            assertEquals(rumor.id, opened.rumor.id, "each copy opens with k to the same rumor")
            assertEquals(EncTyping.RUMOR, opened.rumor.kind)
        }
        for (x in a(send["expect_aliases"]).map { o(it) }) assertEquals(s(x["alias"]), EncKeys.alias(K, s(x["account"])))
        // byte for byte: the copies made again (Sam's device d2, the generator's label t1)
        assertEquals(events, EncTyping.people(sk("d2"), rumor, K, all, sam, fixed("t1", 3300)))
    }

    @Test fun peopleRead() {
        val cases = a(people["read"]).map { o(it) }
        assertEquals(13, cases.size)
        for (c in cases) {
            val got = EncTyping.readPeople(ev(c["message"]), s(c["k"]), s(people["key_people"]), chains, s(c["me"]), l(c["now"]).toDouble())
            assertEquals(norm(c["expect"]), view(got), s(c["name"]))
        }
    }

    @Test fun groupSend() {
        val send = o(group["send"])
        val G = s(group["group"])
        val K = s(group["K"])
        val e = ev(send["event"])
        assertEquals(EncTyping.KIND, e.kind)
        assertEquals(listOf(listOf("h", G), listOf("d", K)), e.tags)
        assertEquals(norm(send["expect_tags"]), e.tags)
        assertEquals(key("sam"), e.pubkey, "by the account")
        // byte for byte: Sam's device d2 seals, his account signs (the generator's label g1)
        val rumor = EncTyping.rumor(key("sam"), listOf(listOf("h", G)), 3300)
        val tpl = EncTyping.group(sk("d2"), rumor, K, G, fixed("g1", 3300))
        assertEquals(e, Enc.signWith(sk("sam"), tpl.kind, tpl.createdAt, tpl.tags, tpl.content, aux))
        val opened = EncMessages.openGroupMessage(s(group["k"]), e, EncTyping.KIND)
        assertEquals(rumor.id, opened.rumor.id)
    }

    @Test fun groupRead() {
        val cases = a(group["read"]).map { o(it) }
        assertEquals(9, cases.size)
        for (c in cases) {
            val got = EncTyping.readGroup(ev(c["message"]), s(c["k"]), s(group["group"]), chains, s(c["me"]), l(c["now"]).toDouble())
            assertEquals(norm(c["expect"]), view(got), s(c["name"]))
        }
    }

    @Test fun aMessageIsNeverTyping() {
        // the 8572 case handed to the typing reader is dropped; and a 28572 never opens as a message
        val e = ev(a(o(people["send"])["events"])[0])
        assertTrue(runCatching { EncMessages.openPeopleMessage(s(people["k"]), e) }.isFailure)
    }

    private companion object {
        const val PINNED = "44deb3b16428df17e7a1d1448e0ad0af846b3f71698085e0785e419085b1929b"
    }
}
