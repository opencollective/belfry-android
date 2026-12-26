package sh.belfry.core.model

import sh.belfry.core.Vectors
import sh.belfry.core.crypto.Bech32
import sh.belfry.core.crypto.sha256Hex
import sh.belfry.core.markdown.Inline
import sh.belfry.core.markdown.Markdown
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.arr
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.s
import sh.belfry.core.nostr.str
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals

/** UI-120, vectors/no-keys.json (made here, tools/no-keys-vectors.py; the web and the iPhone run the same file): no key is ever shown as text. */
class NoKeysVectorsTest {
    private val doc = Vectors.load("no-keys.json")
    private val people = doc["people"].arr()!!.map { it.obj()!! }.associate { it.s("pubkey")!! to it.s("name")!! }
    private val me = "a".repeat(64)
    private val w = World(
        people.map { (pk, n) -> Event("1".repeat(64), pk, 5, 0, emptyList(), """{"name":"$n"}""") }, emptyList(),
        WorldContext(me = me, domain = "example.net", communityName = "Example", zone = ZoneOffset.UTC),
    )

    @Test
    fun theFileIsTheSharedOne() {
        assertEquals("38299759b908432d2bf003006bf7f3793b83a76731621622b7e6df1414b61eb0", sha256Hex(Vectors.file("no-keys.json").readBytes()))
        for (p in doc["people"].arr()!!.map { it.obj()!! }) assertEquals(p.s("pubkey"), Bech32.npubToHex(p.s("npub")!!))
    }

    @Test
    fun addresses() {
        for (c in doc["addresses"].arr()!!.map { it.obj()!! }) assertEquals(c.s("out"), NoKeys.address(c.s("in")!!), c.s("name"))
        // hidden first, cut afterwards: a cut key would no longer look like one
        assertEquals("preview.belfry.example/p/…", Links.short(doc["addresses"].arr()!!.first().obj()!!.s("in")!!))
    }

    /** The words as the message view writes them (app MarkdownText.add), and which of them open a profile. */
    private fun shown(nodes: List<Inline>, taps: MutableList<String>, inLink: Boolean = false): String = nodes.joinToString("") { n ->
        when (n) {
            is Inline.Text -> NoKeys.pieces(n.text, w::knownName).joinToString("") { p ->
                if (p is NoKeys.Piece.Person) "@${p.name}".also { if (!inLink) taps.add(it) } else (p as NoKeys.Piece.Text).text
            }
            is Inline.Code -> NoKeys.code(n.text)
            is Inline.Bold -> shown(n.children, taps, inLink)
            is Inline.Italic -> shown(n.children, taps, inLink)
            is Inline.Strike -> shown(n.children, taps, inLink)
            is Inline.Link -> if ((n.children.singleOrNull() as? Inline.Text)?.text == n.href) NoKeys.address(n.href) else shown(n.children, taps, true)
            is Inline.Mention -> ("@" + w.displayName(Bech32.npubToHex(n.npub)!!)).also { taps.add(it) }
            else -> error("not in this file: $n")
        }
    }

    @Test
    fun messagesAndTheirOneLine() {
        for (c in doc["messages"].arr()!!.map { it.obj()!! }) {
            val name = c.s("name")
            val taps = ArrayList<String>()
            assertEquals(c.s("out"), shown(Markdown.inline(c.s("in")!!, Markdown.rich), taps), name)
            assertEquals(c["taps"].arr()!!.map { it.str() }, taps, "$name: what opens a profile")
            val line = w.plainLine(c.s("in")!!) { "@" + w.displayName(Bech32.npubToHex(it)!!) }
            assertEquals(c.s("line"), line, "$name: on one line")
        }
    }

    /** The marks go before the names come (found on the iPhone): a name's own underscore is not a mark. */
    @Test
    fun aNameKeepsItsUnderscore() {
        val ben = "b".repeat(64); val ana = "c".repeat(64)
        val x = World(listOf(ben to "ben_o", ana to "ana_k").mapIndexed { i, (pk, n) -> Event("$i".repeat(64), pk, 5, 0, emptyList(), """{"name":"$n"}""") }, emptyList(), w.ctx)
        assertEquals("Ask @ben_o and @ana_k", x.plainLine("Ask ${Bech32.npub(ben)} and **${Bech32.npub(ana)}**"))
    }

    @Test
    fun aPreviewCard() {
        for (c in doc["cards"].arr()!!.map { it.obj()!! }) {
            val want = c["shown"].obj()!!
            assertEquals(want.s("title"), w.shownLine(c.s("title")!!))
            assertEquals(want.s("description"), w.shownLine(c.s("description")!!))
            assertEquals(want.s("address"), NoKeys.address(c.s("address")!!))
        }
    }

    /** Nothing that is saved goes through the rule: the address stays whole in the to-do. */
    @Test
    fun whatIsSavedStaysWhole() {
        for (c in doc["kept"].arr()!!.map { it.obj()!! }) {
            val e = Event("2".repeat(64), me, 9, 9, listOf(listOf("h", "general")), c.s("in")!!)
            val m = World(listOf(e), emptyList(), w.ctx).messages("general").single()
            assertEquals(c.s("saved"), w.todoTitle(m), c.s("name"))
            assertEquals(c.s("saved"), m.text)
        }
    }
}
