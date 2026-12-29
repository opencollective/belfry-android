package sh.belfry.core.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import sh.belfry.core.Vectors
import sh.belfry.core.crypto.sha256Hex
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.arr
import sh.belfry.core.nostr.long
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.s
import kotlin.test.Test
import kotlin.test.assertEquals

/** vectors/expenses.json: open-belfry/server docs/expenses-vectors.json, byte for byte; the same cases on the web and the server. */
class ExpensesVectorsTest {
    private val v = Vectors.load("expenses.json")
    private fun cases(k: String) = (v[k] as JsonArray).map { it as JsonObject }
    private fun yes(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.content == "true"
    private fun strings(o: JsonObject, k: String): List<String>? = (o[k] as? JsonArray)?.map { (it as JsonPrimitive).content }
    private fun list(o: JsonObject, k: String) = (o[k] as JsonArray).map { it as JsonObject }
    private fun tags(o: JsonObject, k: String) = (o[k] as? JsonArray)?.map { t -> (t as JsonArray).map { (it as JsonPrimitive).content } } ?: emptyList()
    private fun seen(o: JsonObject) = Expenses.Seen(Event(o.s("id")!!, o.s("pubkey")!!, o["created_at"].long()!!, o["kind"].long()!!.toInt(), tags(o, "tags"), o.s("content")!!), o["outer"].long())
    private fun events(c: JsonObject) = list(c, "events").map(::seen)
    private fun parts(o: JsonObject, k: String) = list(o, k).map { Expenses.Part(it.s("who")!!, it["amount"].long()!!, it["weight"].long()?.toInt()) }
    private fun type(o: JsonObject) = Expenses.Type.entries.first { it.key == o.s("type") }
    private fun split(o: JsonObject) = Expenses.Split.entries.first { it.key == o.s("split") }
    private fun version(o: JsonObject) = Expenses.Version(
        o.s("id")!!, o.s("by")!!, o["at"].long()!!, type(o), o.s("title")!!, o["amount"].long()!!, o.s("unit")!!, o.s("date")!!, parts(o, "payers"), parts(o, "shares"), split(o), tags(o, "files"), yes(o, "removed"),
    )
    private fun draft(o: JsonObject) = Expenses.Draft(type(o), o.s("title")!!, o["amount"].long()!!, o.s("unit")!!, o.s("date")!!, parts(o, "payers"), parts(o, "shares"), split(o), tags(o, "files"), yes(o, "removed"))
    private fun setting(o: JsonObject?) = o?.let { Expenses.Setting(yes(it, "on"), it.s("who")!!, it.s("unit")!!) }
    private fun amounts(o: JsonObject) = o.mapValues { it.value.long()!! }
    private fun payments(l: List<JsonObject>) = l.map { Expenses.Payment(it.s("from")!!, it.s("to")!!, it["amount"].long()!!) }

    @Test fun theSharedFile() = assertEquals("637bb9f697311c8cf68c30706cd683bec571b2f4aec36a683c103b65f1d245d3", sha256Hex(Vectors.file("expenses.json").readBytes()))

    @Test fun units() = assertEquals(v["units"].obj()!!.mapValues { it.value.long()!!.toInt() }, Expenses.UNITS)

    @Test fun read() {
        for (c in cases("read")) assertEquals(c["version"].obj()?.let(::version), Expenses.readVersion(seen(c["event"].obj()!!), strings(c, "people")), c.s("name"))
    }

    @Test fun histories() {
        for (c in cases("histories")) {
            val got = Expenses.of(events(c), null)
            val want = list(c, "records")
            assertEquals(want.map { it.s("id") }, got.map { it.id }, c.s("name"))
            for ((w, x) in want.zip(got)) {
                assertEquals(w.s("author"), x.author, c.s("name"))
                assertEquals(version(w["now"].obj()!!), x.now, c.s("name"))
                assertEquals(strings(w, "versions"), x.versions.map { it.id }, c.s("name"))
                assertEquals(tags(w, "history"), x.versions.zipWithNext { a, b -> Expenses.changed(a, b) }, c.s("name"))
                assertEquals(strings(w, "comments"), x.comments.map { it.text }, c.s("name"))
            }
        }
    }

    @Test fun splits() {
        for (c in cases("splits")) assertEquals(
            if (c["shares"] is JsonNull) null else parts(c, "shares"),
            Expenses.splitParts(c["amount"].long()!!, list(c, "people").map { it.s("who")!! to it["weight"].long()!!.toInt() }, c.s("first")!!), c.s("name"),
        )
    }

    @Test fun accounts() {
        for (c in cases("accounts")) {
            val b = Expenses.balances(Expenses.of(events(c), null))
            assertEquals(c["balances"].obj()!!.mapValues { amounts(it.value.obj()!!) }, b, c.s("name"))
            assertEquals(c["settle"].obj()!!.mapValues { (_, l) -> payments((l as JsonArray).map { it as JsonObject }) }, b.mapValues { Expenses.settle(it.value) }, c.s("name"))
        }
        for (c in cases("settles")) assertEquals(payments(list(c, "payments")), Expenses.settle(amounts(c["balances"].obj()!!)), c.s("name"))
    }

    @Test fun settings() {
        for (c in cases("settings")) assertEquals(setting(c["setting"].obj()), Expenses.settingOf(events(c), strings(c, "people")), c.s("name"))
    }

    @Test fun silent() {
        for (c in cases("silent")) for ((who, quiet) in c["copies"].obj()!!) assertEquals((quiet as JsonPrimitive).content == "true", Expenses.copyIsSilent(seen(c["event"].obj()!!).e, who), c.s("name"))
    }

    @Test fun write() {
        for (c in cases("write")) assertEquals(tags(c, "tags"), Expenses.versionTags(draft(c["draft"].obj()!!)), c.s("name"))
    }

    @Test fun whoMay() {
        for (c in cases("offers")) { val p = c["payment"].obj()!!; assertEquals(yes(c, "settle"), Expenses.maySettle(setting(c["setting"].obj()), p.s("from")!!, p.s("to")!!, strings(c, "who")!!), c.s("name")) }
        for (c in cases("rights")) {
            val x = Expenses.of(events(c), null).single(); val s = setting(c["setting"].obj()); val a = c["author"].obj()!!; val w = c["viewer"].obj()!!
            assertEquals(yes(c, "marked"), Expenses.isMarked(s, yes(a, "steward"), x, strings(a, "who")!!), c.s("name"))
            assertEquals(yes(c, "change"), Expenses.mayChange(s, yes(w, "steward"), x, strings(w, "who")!!), c.s("name"))
        }
        for (c in cases("changes")) {
            val x = Expenses.of(events(c), null).single(); val w = c["viewer"].obj()!!
            assertEquals(yes(c, "allowed"), Expenses.mayBecome(setting(c["setting"].obj()), yes(w, "steward"), x, draft(c["draft"].obj()!!), strings(w, "who")!!), c.s("name"))
        }
    }
}
