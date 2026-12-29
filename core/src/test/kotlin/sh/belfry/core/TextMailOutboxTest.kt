package sh.belfry.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import sh.belfry.core.mail.KnownMail
import sh.belfry.core.mail.MailThreads
import sh.belfry.core.mail.Mime
import sh.belfry.core.markdown.Block
import sh.belfry.core.markdown.Inline
import sh.belfry.core.markdown.Markdown
import sh.belfry.core.nostr.arr
import sh.belfry.core.nostr.bool
import sh.belfry.core.nostr.int
import sh.belfry.core.nostr.long
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.s
import sh.belfry.core.nostr.str
import sh.belfry.core.outbox.Outbox
import sh.belfry.core.outbox.OutboxItem
import sh.belfry.core.outbox.OutboxStatus
import sh.belfry.core.outbox.SendOutcome
import sh.belfry.core.outbox.Target
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TextMailOutboxTest {
    private fun JsonObject.list(key: String): List<JsonObject> = (this[key] as? JsonArray)?.map { it as JsonObject } ?: emptyList()
    private fun JsonObject.strs(key: String): List<String> = (this[key] as? JsonArray)?.map { it.str()!! } ?: emptyList()

    // ---- markdown ----

    private fun inl(e: JsonElement): Inline {
        val n = e as JsonObject
        val kids = { (n["c"] as? JsonArray)?.map(::inl) ?: emptyList() }
        return when (n.s("t")) {
            "bold" -> Inline.Bold(kids())
            "italic" -> Inline.Italic(kids())
            "strike" -> Inline.Strike(kids())
            "code" -> Inline.Code(n.s("v") ?: "")
            "link" -> Inline.Link(n.s("href") ?: "", kids())
            "mention" -> Inline.Mention(n.s("npub") ?: "")
            "topic" -> Inline.Topic(n.s("name") ?: "")
            "text" -> Inline.Text(n.s("v") ?: "")
            else -> error("unknown inline " + n.s("t"))
        }
    }

    private fun lineList(e: JsonElement?): List<List<Inline>> = (e as? JsonArray)?.map { l -> (l as JsonArray).map(::inl) } ?: emptyList()

    private fun block(b: JsonObject): Block = when (b.s("type")) {
        "heading" -> Block.Heading(b["level"].int() ?: 1, b["c"].arr()?.map(::inl) ?: emptyList())
        "list" -> Block.ListBlock(false, lineList(b["items"]))
        "ordered_list" -> Block.ListBlock(true, lineList(b["items"]))
        "quote" -> Block.Quote(lineList(b["lines"]))
        "code" -> Block.CodeBlock(b.s("text") ?: "")
        "paragraph" -> Block.Paragraph(lineList(b["lines"]))
        else -> error("unknown block " + b.s("type"))
    }

    @Test
    fun markdownVectors() {
        val cases = Vectors.load("markdown.json").list("cases")
        assertTrue(cases.isNotEmpty())
        for (c in cases) {
            val text = c.s("text")!!
            val got = Markdown.parse(text).map { Markdown.merged(it) }
            val want = c.list("blocks").map { Markdown.merged(block(it)) }
            assertEquals(want, got, text)
        }
    }

    @Test
    fun markdownExtras() {
        val npub = "npub180cvv07tjdrrgpa0j7j7tmnyl2yr6yr7l8j4s3evf6u64th6gkwsyjh6w6"
        // descriptions: no mentions or topics
        assertEquals(
            listOf<Block>(Block.Paragraph(listOf(listOf(Inline.Text("see #plan"))))),
            Markdown.parse("see #plan", Markdown.asIs),
        )
        // nsite links in chat text (newer than the vectors)
        assertEquals(
            listOf<Inline>(Inline.Text("look "), Inline.Nsite(npub, "blog", "nsite:$npub/blog"), Inline.Text(" ok")),
            Markdown.merged(Markdown.inline("look nsite:$npub/blog ok", Markdown.rich)),
        )
        // unsafe links stay text
        assertEquals(listOf<Inline>(Inline.Text("[x](javascript:alert(1))")), Markdown.merged(Markdown.inline("[x](javascript:alert(1))")))
        // previews
        assertEquals("Hello bold and @Ana code", Markdown.plain("Hello **bold** and nostr:$npub `code`") { "@Ana" })
        assertEquals("one two", Markdown.plain("one\ntwo"))
        assertEquals("Big news see the page and this one", Markdown.plain("## Big news\n\n> see [the page](https://x.org/a_b)\n- and *this* _one_"))
        assertEquals("1. first https://x.org/a_b_c", Markdown.plain("1. first https://x.org/a_b_c"))
        assertEquals("a b #t", Markdown.text(Markdown.inline("**a** _b_ #t", Markdown.rich)))
    }

    @Test
    fun markdownHtml() {
        val html = Markdown.html("# Title\n\nHello **you** & <b>\n- one\n- [site](https://x.org/a)\n\n> quoted _it_\n\n```\n<pre>\n```\nsee https://belfry.sh.")
        val open = "<div style=\"font-family:-apple-system,Segoe UI,Roboto,sans-serif;font-size:15px;line-height:1.5\">"
        assertEquals(
            open + listOf(
                "<p><strong>Title</strong></p>",
                "<p>Hello <strong>you</strong> &amp; &lt;b&gt;</p>",
                "<ul><li>one</li><li><a href=\"https://x.org/a\">site</a></li></ul>",
                "<blockquote style=\"border-left:3px solid #d4d4d8;margin:0;padding-left:10px;color:#52525b\">quoted <em>it</em></blockquote>",
                "<pre style=\"background:#f4f4f5;padding:8px;border-radius:6px\">&lt;pre&gt;</pre>",
                "<p>see <a href=\"https://belfry.sh\">https://belfry.sh</a>.</p>",
            ).joinToString("\n") + "</div>",
            html,
        )
        assertFalse(Markdown.html("[x](javascript:alert(1)) <script>").contains("<script>"))
        assertFalse(Markdown.html("[x](javascript:alert(1))").contains("<a "))
    }

    // ---- MIME ----

    @Test
    fun mimeVectors() {
        val v = Vectors.load("mime.json")
        assertTrue(v.list("mails").isNotEmpty())
        for (c in v.list("mails")) {
            val name = c.s("name")!!
            val m = Mime.parseMail(c.s("raw")!!)
            val e = c["expect"].obj()!!
            assertEquals(e.s("subject"), m.subject, name)
            assertEquals(e.s("from"), m.from, name)
            assertEquals(e.s("text"), m.text, name)
            assertEquals(e.s("full"), m.full, name)
            assertEquals(e.s("message_id"), m.headers["message-id"], name)
            assertEquals(e.s("in_reply_to"), m.headers["in-reply-to"], name)
            assertEquals(e.s("references"), m.headers["references"], name)
            assertEquals(e.list("attachments").map { it.s("name") }, m.attachments.map { it.name }, name)
            assertEquals(e.list("attachments").map { it.s("type") }, m.attachments.map { it.type }, name)
            assertEquals(e.list("attachments").map { it["size"].int() }, m.attachments.map { it.data.size }, name)
        }
        for (a in v.list("addresses")) {
            val r = Mime.addressOf(a.s("value")!!)
            assertEquals(a.s("name"), r.name)
            assertEquals(a.s("address"), r.address)
        }
    }

    @Test
    fun buildMailRoundTrip() {
        val built = Mime.buildMail(
            fromName = "Zoë", from = "zoe@example.org", to = "ana@example.org", subject = "Re: Café ☕",
            text = "Yes **please**, à bientôt 😀\n\n" + "long line ".repeat(30), domain = "example.org",
            inReplyTo = "<a1@x>", references = "<a0@x>", now = 1793000000,
        )
        assertTrue(built.raw.lines().all { it.length <= 78 || it.startsWith("Content-Type") }, "base64 lines are wrapped")
        assertTrue(built.raw.contains("Date: Mon, 26 Oct 2026 07:33:20 +0000\r\n"), built.raw.lineSequence().first { it.startsWith("Date") })
        val m = Mime.parseMail(built.raw)
        assertEquals("Re: Café ☕", m.subject)
        assertEquals("Yes **please**, à bientôt 😀\n\n" + "long line ".repeat(30).trim(), m.text)
        assertEquals(built.messageId, m.headers["message-id"])
        assertTrue(built.messageId.endsWith("@example.org>"))
        assertEquals("<a0@x> <a1@x>", m.headers["references"])
        assertEquals("<a1@x>", m.headers["in-reply-to"])
        assertEquals("Zoë", Mime.addressOf(m.from).name)
        assertEquals("zoe@example.org", Mime.addressOf(m.from).address)
        assertEquals("<ana@example.org>", m.headers["to"])

        val plain = Mime.buildMail(fromName = "Ana \"A\"", from = "ana@example.org", to = "bob@example.net", subject = "Hello", text = "Hi", domain = "example.org")
        assertTrue(plain.raw.startsWith("From: \"Ana A\" <ana@example.org>\r\nTo: <bob@example.net>\r\nSubject: Hello\r\n"))
        assertFalse(plain.raw.contains("In-Reply-To"))
    }

    @Test
    fun mimeOddities() {
        assertEquals("Café déjà", Mime.decodeWords("=?iso-8859-1?Q?Caf=E9?= =?utf-8?B?IGTDqWrDoA==?="))
        val html = "Content-Type: text/html; charset=utf-8\r\n\r\n<html><head><style>p{}</style></head><body><p>Hi &amp; bye&#33;</p><div>Second<br>line</div><blockquote>old</blockquote></body></html>"
        assertEquals("Hi & bye!\nSecond\nline", Mime.parseMail(html).text)
        val qp = "Content-Type: text/plain; charset=iso-8859-1\r\nContent-Transfer-Encoding: quoted-printable\r\n\r\nd=E9j=E0 vu=\r\n encore"
        assertEquals("déjà vu encore", Mime.parseMail(qp).text)
    }

    // ---- mail threads ----

    @Test
    fun mailThreadVectors() {
        val v = Vectors.load("mail-threads.json")
        assertTrue(v.list("subjects").isNotEmpty())
        for (s in v.list("subjects")) {
            val subject = s.s("subject")
            assertEquals(s.s("base"), MailThreads.baseSubject(subject), subject)
            assertEquals(s.s("thread_key_for_ana"), MailThreads.mailThreadOf("Ana@Example.ORG", subject), subject)
        }
        for (c in v.list("conversations")) {
            val conv = c.s("conv")!!
            assertEquals(c["is_new_mail"].bool(), MailThreads.isNewMail(conv), conv)
            assertEquals(c["is_mail"].bool(), MailThreads.isMail(conv), conv)
            c.s("address")?.let { assertEquals(it, MailThreads.mailAddress(conv)) }
        }
        for (seq in v.list("sequences")) {
            val known = ArrayList<KnownMail>()
            for (m in seq.list("messages")) {
                val conv = MailThreads.place(m.s("address")!!, m.s("subject"), m.s("in_reply_to"), m.s("references"), known)
                assertEquals(m.s("expect_conv"), conv, m.s("label"))
                known.add(KnownMail(m.s("message_id"), conv))
            }
        }
    }

    @Test
    fun conversationKeys() {
        assertEquals("a%20b%2Fc%C3%A9!~*'()", MailThreads.encodeURIComponent("a b/cé!~*'()"))
        assertEquals("m:ana@example.org|-", MailThreads.mailThreadOf("ana@example.org", "Re: "))
        assertEquals("n:aa,cc", MailThreads.nostrConv("cc", listOf("me", "aa"), "me"))
        assertEquals("n:me", MailThreads.nostrConv("me", listOf("me"), "me"))
        assertEquals(listOf("aa", "cc"), MailThreads.peers("n:aa,cc"))
        assertEquals(emptyList(), MailThreads.peers("m:ana@example.org"))
    }

    // ---- outbox ----

    @Test
    fun outboxVectors() = runBlocking {
        val v = Vectors.load("outbox.json")
        assertTrue(v.list("classify").isNotEmpty())
        for (c in v.list("classify")) assertEquals(c.s("result"), Outbox.classify(c.s("message")!!).key, c.s("message"))
        for (s in v.list("sequences")) {
            var items = s.list("items").map {
                OutboxItem(
                    localId = it.s("localId")!!, target = Target.of(it.s("target")!!), kind = 9, content = it.s("content") ?: "", tags = emptyList(),
                    createdAt = it["created_at"].long()!!,
                    status = if (it.s("status") == "failed") OutboxStatus.FAILED else OutboxStatus.QUEUED,
                    tries = it["tries"].int() ?: 0,
                )
            }
            for (r in s.list("rounds")) {
                val retry = r.strs("retry")
                // Retry: back to queued (the web keeps the old reason until the next try)
                items = items.map { if (it.localId in retry) it.copy(status = OutboxStatus.QUEUED, error = null) else it }
                val outcomes = r["outcomes"].obj()!!
                // the store as the pass finds it at each turn; "while_sending" changes it while that item is being sent
                val store = LinkedHashMap(items.associateBy { it.localId })
                val whileSending = r["while_sending"].obj()
                val sentContent = LinkedHashMap<String, String>()
                val result = Outbox.run(items, current = { store[it] }) { item ->
                    whileSending?.get(item.localId).obj()?.let { w ->
                        for (d in w.strs("drop")) store.remove(d)
                        for (u in w.list("update")) store[u.s("localId")!!]?.let { o -> store[o.localId] = o.copy(content = u.s("content") ?: o.content) }
                    }
                    val msg = outcomes.s(item.localId)
                    if (msg == null) sentContent[item.localId] = item.content
                    if (msg != null) SendOutcome.Error(msg) else SendOutcome.Ok()
                }
                val e = r["expect"].obj()!!
                val name = s.s("name")
                e["sent_content"].obj()?.let { want -> assertEquals(want.mapValues { it.value.str() }, sentContent, name) }
                assertEquals(e.strs("attempted"), result.attempted, name)
                assertEquals(e.strs("sent"), result.sent.map { it.item.localId }, name)
                val remaining = e.list("remaining")
                assertEquals(remaining.map { it.s("localId") }, result.items.map { it.localId }, name)
                assertEquals(remaining.map { it.s("status") }, result.items.map { it.status.key }, name)
                assertEquals(remaining.map { it["tries"].int() }, result.items.map { it.tries }, name)
                assertEquals(remaining.map { it.s("error") }, result.items.map { it.error }, name)
                items = result.items
            }
        }
    }

    /** vectors/outbox.json "copies": a direct message's wrapped copies, how they are queued and the order they leave. */
    @Test
    fun outboxCopies() = runBlocking {
        val v = Vectors.load("outbox.json")["copies"].obj()!!
        val me = v.s("me")!!
        val key = sh.belfry.core.nostr.LocalSigner.random()
        fun wrap(to: String, at: Long) = key.signNow(sh.belfry.core.nostr.EventTemplate(1059, "x", listOf(listOf("p", to)), at))
        assertEquals(3, v.list("queue").size)
        for (q in v.list("queue")) assertEquals(q.strs("queued"), Outbox.ownLast(q.strs("made").map { wrap(it, 1) }, me).map { it.tag("p") }, q.s("name"))
        // here a file is ONE item until it is uploaded; its message's copies are made only then: no copy ever stands beside a waiting upload
        val (files, lines) = v.list("lines").partition { l -> l.list("items").any { it.s("upload") != null } }
        assertEquals(2, files.size)
        assertEquals(8, lines.size)
        for (l in lines) {
            var items = l.list("items").map {
                val w = wrap(it.s("to")!!, it["created_at"].long()!!)
                OutboxItem(it.s("id")!!, Target.MAIN, 1059, w.content, w.tags, w.createdAt, signed = w, dm = it.s("message"), queuedAt = it["queued_at"].long() ?: 0, seq = it["seq"].long() ?: 0)
            }
            for (p in l.list("passes")) {
                val refused = p.strs("refused"); val silent = p.strs("no_answer")
                val r = Outbox.run(items) {
                    when (it.localId) {
                        in refused -> SendOutcome.Error("rate-limited: slow down")
                        in silent -> SendOutcome.Error("timeout: the relay did not answer")
                        else -> SendOutcome.Ok()
                    }
                }
                val e = p["expect"].obj()!!
                assertEquals(e.strs("attempted"), r.attempted, l.s("name"))
                assertEquals(e.strs("sent"), r.sent.map { it.item.localId }, l.s("name"))
                assertEquals(e.strs("remaining"), r.items.sortedWith(Outbox.byLine).map { it.localId }, l.s("name"))
                items = r.items
            }
        }
        val w = wrap(me, 5)
        val kept = OutboxItem("k", Target.MAIN, 1059, w.content, w.tags, 5, signed = w, dm = "m", queuedAt = 7_000, seq = 3)
        assertEquals(kept, OutboxItem.fromJson(kept.toJson()), "its place in line is kept with it")
        val n = List(3) { Outbox.nextSeq() }
        assertEquals(n.sorted().distinct(), n)
    }

    // the shared rule (2026-12-08, iOS and web had it too): the pass reads each item again at its turn
    @Test
    fun aPassTakesEachItemAsStoredAtItsTurn() = runBlocking {
        val slow = OutboxItem("slow", Target.MAIN, 9, "", emptyList(), 1)
        val gone = OutboxItem("gone", Target.GROUPS, 9, "", emptyList(), 2)
        val changed = OutboxItem("changed", Target.API, Outbox.CALL_KIND, "", listOf(listOf("d", "k")), 3, path = "/notifications", body = """{"set":{"dms":false}}""")
        val store = linkedMapOf(slow.localId to slow, gone.localId to gone, changed.localId to changed)
        val sentAs = ArrayList<OutboxItem>()
        val r = Outbox.run(listOf(slow, gone, changed), current = { store[it] }) { item ->
            if (item.localId == "slow") { // meanwhile, behind the slow send: one dropped, one changed (Try again, a newer body)
                store.remove("gone")
                store["changed"] = changed.copy(body = """{"set":{"dms":true}}""", tries = 2)
            }
            sentAs.add(item)
            if (item.localId == "changed") SendOutcome.Error("timeout: no answer") else SendOutcome.Ok()
        }
        assertEquals(listOf("slow", "changed"), r.attempted, "a gone item is skipped, not attempted")
        assertEquals("""{"set":{"dms":true}}""", sentAs.last().body, "sent as its current copy")
        assertEquals(listOf("changed"), r.items.map { it.localId }, "nothing left for the gone one")
        assertEquals(3, r.items.single().tries, "the try counts on the current copy")
        assertEquals("""{"set":{"dms":true}}""", r.items.single().body)
        // two items of the same second keep the order they were made in (sortedBy is stable; Session dates each one a
        // second after the last, Outbox.nextCreatedAt, so a same-key pair never shares a second here anyway)
        val first = OutboxItem("first", Target.API, Outbox.CALL_KIND, "", emptyList(), 5, path = "/a")
        val second = OutboxItem("second", Target.API, Outbox.CALL_KIND, "", emptyList(), 5, path = "/b")
        assertEquals(listOf("first", "second"), Outbox.run(listOf(first, second)) { SendOutcome.Ok() }.attempted)
        assertEquals(6, Outbox.nextCreatedAt(5, 5))
    }

    @Test
    fun outboxRules() = runBlocking {
        assertEquals(101, Outbox.nextCreatedAt(100, 50))
        assertEquals(200, Outbox.nextCreatedAt(100, 200))
        val a = OutboxItem("a", Target.GROUPS, 9, "", emptyList(), 1)
        val b = OutboxItem("b", Target.MAIN, 9, "", emptyList(), 2)
        val c = OutboxItem("c", Target.GROUPS, 9, "", emptyList(), 3)
        val r = Outbox.run(listOf(c, b, a)) { if (it.localId == "a") SendOutcome.Error("auth-required: sign in") else SendOutcome.Ok() }
        assertEquals(listOf("a", "b"), r.attempted)
        assertEquals(setOf(Target.GROUPS), r.stalled)
        assertEquals(listOf("c", "a"), r.items.map { it.localId })
        assertEquals("Waiting for the connection…", Outbox.stateText(r.items[1]))
        assertEquals("Sending…", Outbox.stateText(r.items[0]))
        val f = Outbox.run(listOf(a)) { SendOutcome.Error("You are not allowed") }
        assertEquals(listOf("a"), f.failed.map { it.localId })
        assertEquals("Not sent", Outbox.stateText(f.items[0]))
        // the item round-trips through its JSON form (what the store keeps)
        assertEquals(f.items[0], OutboxItem.fromJson(f.items[0].toJson()))
    }

    /** receipts.md §3: a failed receipt is silent: never failed, dropped when refused or after its tries. */
    @Test
    fun aReceiptIsDroppedNeverFailed() = runBlocking {
        val group = OutboxItem("g", Target.GROUPS, 38576, "", listOf(listOf("d", "x"), listOf("h", "x")), 1)
        val sealed = OutboxItem("s", Target.GROUPS, 8576, "", listOf(listOf("h", "x")), 2)
        val copy = OutboxItem("c", Target.MAIN, 8572, "", listOf(listOf("p", "b"), listOf("d", "k"), listOf("silent", "1"), listOf("receipt", "1")), 3)
        val mine = OutboxItem("m", Target.MAIN, 8572, "", listOf(listOf("p", "a"), listOf("d", "k"), listOf("silent", "1")), 4)
        val msg = OutboxItem("n", Target.GROUPS, 9, "", emptyList(), 5)
        assertTrue(group.isReceipt && sealed.isReceipt && copy.isReceipt)
        assertFalse(mine.isReceipt, "my own copy of a message is silent, not a receipt")
        assertFalse(msg.isReceipt)
        val refused = Outbox.run(listOf(group, sealed, copy, msg)) { SendOutcome.Error("invalid: no") }
        assertEquals(listOf("n"), refused.failed.map { it.localId }, "only the message is Not sent")
        assertEquals(listOf("g", "s", "c"), refused.dropped.map { it.localId })
        assertEquals(listOf("n"), refused.items.map { it.localId })
        var left = listOf(copy)
        repeat(Outbox.RECEIPT_TRIES - 1) {
            val r = Outbox.run(left) { SendOutcome.Error("timeout: no answer") }
            assertTrue(r.dropped.isEmpty() && r.failed.isEmpty())
            left = r.items
        }
        val last = Outbox.run(left) { SendOutcome.Error("timeout: no answer") }
        assertEquals(listOf("c"), last.dropped.map { it.localId }, "dropped after its tries")
        assertTrue(last.items.isEmpty() && last.failed.isEmpty())
    }

    /** SPEC 19.50: the line under an unsent message, and the trace (no content). */
    @Test
    fun sendLinesAndTrace() {
        val S = sh.belfry.core.outbox.SendState
        val p = sh.belfry.core.outbox.SendProgress(1_000, "signing")
        assertEquals("Sending…", S.line(false, 0, null, 0, true).text)
        assertEquals("Sending…", S.line(false, 0, p, 5_999, true).text)
        // UI-66: a try has 30 s, then "Not sent" with Try again · Discard
        assertEquals("Sending…", S.line(false, 0, p, 30_999, true).text)
        assertEquals(sh.belfry.core.outbox.SendLine("Not sent", retry = true), S.line(false, 0, p, 31_000, true))
        // an upload: 2 minutes at least, 10 s per MB for a big one
        assertEquals(120_000L, S.uploadMs(0))
        assertEquals(120_000L, S.uploadMs(4_800_000))
        assertEquals(480_000L, S.uploadMs(48_000_000))
        assertEquals(48_000_000L, S.uploadTotal(S.uploading(2_200_000, 48_000_000)))
        val big = p.copy(upload = true, uploadBytes = 48_000_000)
        assertEquals("Sending…", S.line(false, 0, big, 400_000, true).text)
        assertEquals("Not sent", S.line(false, 0, big, 481_000, true).text)
        assertEquals("2 minutes", S.span(120_000))
        assertEquals("30 seconds", S.span(30_000))
        assertEquals("connecting", S.shown("checking the connection"))
        assertEquals("encrypting", S.shown("preparing"))
        assertEquals("uploading 2.2 of 4.8 MB", S.shown(S.uploading(2_200_000, 4_800_000)))
        assertEquals("waiting for the server", S.shown("waiting for the relay"))
        // an upload has 2 minutes and shows its progress
        val up = p.copy(step = S.uploading(2_200_000, 4_800_000), upload = true)
        assertEquals("Sending… · uploading 2.2 of 4.8 MB", S.line(false, 0, up, 30_000, true).text)
        assertEquals("Not sent", S.line(false, 0, up, 121_000, true).text)
        assertEquals("Waiting for the connection…", S.line(false, 1, p, 31_000, false).text)
        // offline is never "Not sent", even after giving up; refused for good still is
        assertEquals("Waiting for the connection…", S.line(false, 2, p.copy(gaveUp = true), 31_000, false).text)
        assertEquals("Not sent", S.line(true, 2, p, 31_000, false).text)
        assertEquals("Sending… · try 2", S.line(false, 1, p, 2_000, true).text)
        assertEquals("Waiting for the connection…", S.line(false, 1, null, 2_000, true).text)
        // nothing works on it (held behind another one): "Not sent" after 30 s, never "Sending…" for ever
        assertEquals("Sending…", S.line(false, 0, null, 30_999, true, idleSince = 1_000).text)
        assertEquals("Not sent", S.line(false, 0, null, 31_000, true, idleSince = 1_000).text)
        assertEquals(29_000L, S.nextChangeMs(p, 2_000))
        assertEquals(null, S.nextChangeMs(p, 40_000))
        assertEquals(29_000L, S.nextChangeMs(null, 2_000, idleSince = 1_000))
        var now = 0L
        val t = sh.belfry.core.outbox.SendTrace({ now }, { 0L }, java.time.ZoneOffset.UTC)
        t.step("x", "DM", "preparing"); now = 2_100
        t.step("x", "DM", "waiting for the relay"); now = 2_400
        t.end("x", "OK", left = false)
        assertEquals(listOf("00:00:00 DM · preparing 2.1s · waiting for the relay 0.3s · → OK 2.4s"), t.lines())
        assertTrue(t.progress.value.isEmpty())
        t.step("y", "message", "signing"); now = 3_000
        t.end("y", "retry (timeout)", left = true)
        assertEquals("trying again", t.progress.value["y"]?.step)
        assertEquals(2_400L, t.progress.value["y"]?.since)
        repeat(30) { t.note("n$it") }
        assertEquals(20, t.lines().size)
    }

    /** SPEC 19.50: a direct message never waits behind an older item that is not one; lanes keep their own order. */
    @Test
    fun outboxLanes() = runBlocking {
        val me = sh.belfry.core.nostr.LocalSigner.random()
        fun wrap(to: String, at: Long) = me.signNow(sh.belfry.core.nostr.EventTemplate(1059, "x$at", listOf(listOf("p", to)), at))
        val read = OutboxItem("read", Target.MAIN, 30078, "", listOf(listOf("d", "belfry:read")), 1)
        val dm = OutboxItem("dm", Target.MAIN, 1059, "", emptyList(), 2, signed = wrap("aa", 2), dm = "r1")
        val profile = OutboxItem("profile", Target.MAIN, 0, "", emptyList(), 3)
        val stuck = mapOf("read" to "timeout: the relay did not answer")
        var r = Outbox.run(listOf(read, dm, profile)) { stuck[it.localId]?.let { m -> SendOutcome.Error(m) } ?: SendOutcome.Ok() }
        assertEquals(listOf("read", "dm"), r.attempted, "the message goes; the profile waits behind the relay that did not answer")
        // the third time out of the read marker: it no longer holds back the others
        r = Outbox.run(listOf(read.copy(tries = 3), profile)) { stuck[it.localId]?.let { m -> SendOutcome.Error(m) } ?: SendOutcome.Ok() }
        assertEquals(listOf("read", "profile"), r.attempted)
        assertEquals(listOf("profile"), r.sent.map { it.item.localId })

        // lanes: a group's messages keep their order; another group's go
        val a1 = OutboxItem("a1", Target.GROUPS, 9, "", listOf(listOf("h", "a")), 10)
        val a2 = OutboxItem("a2", Target.GROUPS, 9, "", listOf(listOf("h", "a")), 11)
        val b1 = OutboxItem("b1", Target.GROUPS, 9, "", listOf(listOf("h", "b")), 12)
        val api = OutboxItem("api", Target.API, 9002, "", listOf(listOf("h", "a")), 13, path = "/group-meta", body = "{}")
        r = Outbox.run(listOf(a1, a2, b1, api)) { if (it.localId == "a1") SendOutcome.Error("rate-limited: slow down") else SendOutcome.Ok() }
        assertEquals(listOf("a1", "b1", "api"), r.attempted, "a2 waits behind a1; lanes are per relay, the API is not the groups relay")
        assertEquals(setOf(Target.GROUPS), r.stalled)

        // the signer did not answer: nothing that needs signing goes; a wrap signed already does
        val dm2 = OutboxItem("dm2", Target.MAIN, 1059, "", emptyList(), 14, signed = wrap("bb", 14), dm = "r2")
        r = Outbox.run(listOf(a1, b1, api, dm2)) { if (it.localId == "a1") SendOutcome.Error("timeout: the signer did not answer") else SendOutcome.Ok() }
        assertEquals(listOf("a1", "dm2"), r.attempted)

        // a direct message that times out holds back its relay for everyone (the socket is dead)
        val dm3 = OutboxItem("dm3", Target.MAIN, 1059, "", emptyList(), 15, signed = wrap("aa", 15), dm = "r3")
        r = Outbox.run(listOf(dm, dm3, dm2, profile.copy(createdAt = 16))) { if (it.localId == "dm") SendOutcome.Error("timeout: the relay did not answer") else SendOutcome.Ok() }
        assertEquals(listOf("dm"), r.attempted)
        assertEquals("dm:aa", Outbox.lane(dm3))
        assertEquals("h:a", Outbox.lane(api))
        assertEquals("k:30078:belfry:read", Outbox.lane(read))
    }
}
