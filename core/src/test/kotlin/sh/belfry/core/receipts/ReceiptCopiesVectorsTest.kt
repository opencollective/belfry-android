package sh.belfry.core.receipts

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import sh.belfry.core.Vectors
import sh.belfry.core.crypto.Hex
import sh.belfry.core.crypto.sha256Hex
import sh.belfry.core.dm.GiftWrap
import sh.belfry.core.enc.EncKeys
import sh.belfry.core.enc.EncMessages
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.sealed.Sealing
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * vectors/receipt-copies.json, iPhone's file byte for byte (belfry-ios 50e23ea; never edit it here): the outer tags of a
 * message's copy and of the receipt's copy to the same reader, built here by the very functions that send them, and the
 * receipt rumor's tags. Placeholders: a = me, b = the other person; d / lb values are the copy's own.
 */
class ReceiptCopiesVectorsTest {
    private val v = Vectors.load("receipt-copies.json")
    private val me = LocalSigner.random()
    private val other = LocalSigner.random()
    private val device = LocalSigner.random()
    private val lb = LocalSigner.random().pubkey

    @Test
    fun theFileIsIPhonesOwn() {
        assertEquals(PINNED, sha256Hex(Vectors.file("receipt-copies.json").readBytes()))
        assertEquals(setOf("about", "outer", "rumor"), v.keys)
    }

    private fun tags(e: JsonElement?) = e!!.jsonArray.map { t -> t.jsonArray.map { it.jsonPrimitive.content } }

    /** The vector's tags with a / b as this test's keys, and each d / lb value as the copy's own (checked present). */
    private fun expected(want: List<List<String>>, got: List<List<String>>): List<List<String>> = want.map { t ->
        when (t[0]) {
            "p" -> listOf("p", if (t[1] == "a".repeat(64)) me.pubkey else other.pubkey)
            "d", "lb" -> listOf(t[0], got.firstOrNull { it[0] == t[0] }?.getOrNull(1) ?: "missing")
            else -> t
        }
    }

    private fun rumor(kind: Int, place: List<List<String>>, at: Long = 1_800_000_100): Event =
        GiftWrap.rumor(kind, me.pubkey, place + if (kind == 8576) listOf(listOf("delivered", "$at"), listOf("read", "$at")) else emptyList(), if (kind == 8576) "" else "hi", at)

    /** The outer copy the sending code makes for case NAME, of a kind KIND rumor (14 / 9: a message, 8576: a receipt). */
    private fun copy(name: String, receipt: Boolean): Event = runBlocking {
        val toMe = name.contains("my own")
        val reader = if (toMe) me.pubkey else other.pubkey
        val peopleP = listOf(listOf("p", other.pubkey))
        when {
            name.startsWith("format 3, people") -> {
                val k = EncKeys.newKey()
                EncMessages.peopleMessage(Hex.decode(device.secretHex), rumor(if (receipt) 8576 else 14, peopleP), k.pub, listOf(me.pubkey, other.pubkey), me.pubkey)
                    .single { it.tags.any { t -> t == listOf("p", reader) } }
            }
            name.startsWith("format 3, private group") -> {
                val k = EncKeys.newKey()
                val tpl = EncMessages.groupMessage(Hex.decode(device.secretHex), rumor(if (receipt) 8576 else 9, listOf(listOf("h", "pod-garden-7f3a"))), k.pub, "pod-garden-7f3a")
                Event("", me.pubkey, tpl.createdAt, tpl.kind, tpl.tags, tpl.content, "")
            }
            name.startsWith("format 1, NIP-17") -> GiftWrap.wrap(rumor(if (receipt) 8576 else 14, peopleP), reader, me)
            name.startsWith("format 1, version-1 sealed") -> Sealing.seal(rumor(if (receipt) 8576 else 14, peopleP), device, reader, lb, silent = toMe)
            else -> error("unknown case: $name")
        }
    }

    @Test
    fun outer() {
        val cases = v["outer"]!!.jsonArray.map { it.jsonObject }
        assertEquals(7, cases.size)
        for (c in cases) {
            val name = c["name"]!!.jsonPrimitive.content
            for ((field, receipt) in listOf("message" to false, "receipt" to true)) {
                val e = copy(name, receipt)
                assertEquals(c["kind"]!!.jsonPrimitive.int, e.kind, "$name: kind")
                assertEquals(expected(tags(c[field]), e.tags), e.tags, "$name: $field")
            }
        }
    }

    @Test
    fun rumorTags() {
        for (c in v["rumor"]!!.jsonArray.map { it.jsonObject }) {
            val name = c["name"]!!.jsonPrimitive.content
            val r = c["receipt"]!!.jsonObject
            val read = r["read"]!!.jsonPrimitive
            val receipt = Receipt(r["delivered"]!!.jsonPrimitive.long, if (read.isString && read.content == "off") ReadValue.Off else ReadValue.At(read.long))
            // what SessionReceipts / DirectMessages.sendReceipt put in the rumor: the place's own tags, then Receipts.tags
            assertEquals(tags(c["tags"]), tags(c["place"]) + Receipts.tags(receipt), name)
            assertEquals(8576, c["kind"]!!.jsonPrimitive.int)
            assertEquals("", c["content"]!!.jsonPrimitive.content)
        }
    }

    private companion object {
        const val PINNED = "8531ac7346b11b8eaaafd6ba0dd3cf0a76eda3c56d1d6084483b9c43b4ef393b"
    }
}
