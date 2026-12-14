package sh.belfry.core.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import sh.belfry.core.dm.DmSnapshot
import sh.belfry.core.mail.MailThreads
import sh.belfry.core.model.World
import sh.belfry.core.nostr.Event
import sh.belfry.core.read.ReadState
import sh.belfry.core.receipts.NoteReceipts
import sh.belfry.core.receipts.ReadValue
import sh.belfry.core.receipts.Receipt
import sh.belfry.core.receipts.ReceiptGates
import sh.belfry.core.receipts.Receipts
import sh.belfry.core.store.Store

/**
 * A session's receipts (receipts.md): every receipt seen ([book]: 38576 and a private group's 8576 from the log,
 * a people conversation's 8576 from the direct messages), my Read receipts setting ([settings]), and my two writers,
 * each behind its gate ([ReceiptGates]): the group writer (38576; a private group: an 8576 sealed like its messages)
 * and the people writer (8576). Both ride the outbox; a failure is silent.
 */
internal class SessionReceipts(
    store: Store,
    private val scope: CoroutineScope,
    private val me: String,
    private val clock: () -> Long,
    private val host: Host,
    settingsHost: ReceiptSettings.Host,
) {
    interface Host {
        fun world(): World
        fun dms(): DmSnapshot
        fun read(): ReadState
        /** False: nothing is written (guests in guest mode, the demo, a stopped session). */
        fun writes(): Boolean
        /** The group is private and written sealed (format 3): its receipt is an 8576. */
        fun privateGroup(groupId: String): Boolean
        /** The newest created_at of an event of the group this device has. */
        fun newestIn(groupId: String): Long
        /** Queues my receipt for the group (kind and tags as given), replacing one of mine still waiting there. */
        suspend fun enqueueGroup(groupId: String, kind: Int, tags: List<List<String>>): Boolean
        suspend fun sendDm(conv: String, tags: List<List<String>>): Boolean
        /** This device's format-3 key (Notes' receipts are per device, MSG-106); null: none. */
        fun device(): String? = null
    }

    val book = ReceiptBook(store)
    val settings = ReceiptSettings(store, me, scope, settingsHost)
    val readReceipts: StateFlow<Boolean> get() = settings.readReceipts

    val groupWriter = ReceiptWriter(store, scope, K_SENT_GROUPS, { groupValues(it) }) { g, r -> emitGroup(g, r) }
    val dmWriter = ReceiptWriter(store, scope, K_SENT_DMS, { dmValues(it) }) { c, r -> host.sendDm(c, Receipts.tags(r)) }

    // the newest message of someone else per conversation, as last seen (a new one moves my delivered)
    private val dmNewest = HashMap<String, Long>()

    /** Events that arrived in the log: receipts into the book; others' messages move my group receipts (TRIGGER: not at start). */
    fun offer(fresh: Collection<Event>, trigger: Boolean = true) {
        val taken = ArrayList<ReceiptBook.Taken>()
        val moved = HashSet<String>()
        val weekAgo = clock() - WEEK
        for (e in fresh) {
            val h = e.tag("h") ?: continue
            if (e.kind == Receipts.KIND_GROUP || e.kind == Receipts.KIND_PRIVATE) {
                if (e.kind == Receipts.KIND_GROUP && !Receipts.groupCopyCounts(e.tags)) continue
                Receipts.receiptOf(e.tags)?.let { taken.add(ReceiptBook.Taken(ReceiptBook.group(h), e.pubkey, it, e.createdAt)) }
            } else if (Receipts.triggers(e.kind, e.pubkey == me) && e.createdAt >= weekAgo) moved.add(h)
        }
        book.takeAll(taken)
        settings.offer(fresh)
        if (trigger) for (g in moved) groupWriter.changed(g)
    }

    /** A receipt opened from a people conversation (DirectMessages.onReceipt). */
    fun dmReceipt(conv: String, author: String, tags: List<List<String>>, createdAt: Long) {
        Receipts.receiptOf(tags)?.let { book.take(ReceiptBook.conv(conv), author, it, createdAt) }
    }

    /** The direct messages changed: a newer message from someone else moves my receipt in its conversation. */
    fun dmsChanged(s: DmSnapshot) {
        val weekAgo = clock() - WEEK
        val moved = ArrayList<String>()
        synchronized(dmNewest) {
            for (t in s.threads) {
                if (t.isMail) continue
                val newest = answerable(s, t.conv).maxOfOrNull { it.at } ?: continue
                val had = dmNewest[t.conv]
                dmNewest[t.conv] = newest
                // trigger on new conversations too (dmWriter deduplicates against persisted K_SENT_DMS)
                if ((had == null || newest > had) && newest >= weekAgo) moved.add(t.conv)
            }
        }
        moved.forEach { dmWriter.changed(it) }
    }

    /** I read in a channel or a thread of GROUP_ID. */
    fun readGroup(groupId: String) { if (recentFromOthers(groupId)) groupWriter.changed(groupId) }

    /** Notes, up to AT, was on THIS device's screen (never from the synced read state; MSG-106, the lead 2026-12-14). */
    @Volatile private var notesShown: Long = store.get(K_NOTES_SHOWN)?.toLongOrNull() ?: 0L
    private val shownStore = store

    fun shownHere(conv: String, at: Long) {
        if (conv != host.dms().notesConv || at <= notesShown) return
        notesShown = at
        shownStore.set(K_NOTES_SHOWN, at.toString())
        dmWriter.changed(conv)
    }

    /** I read conversation CONV. */
    fun readConv(conv: String) { if (!MailThreads.isMail(conv)) dmWriter.changed(conv) }

    private fun recentFromOthers(groupId: String): Boolean {
        val weekAgo = clock() - WEEK
        return host.world().messages(groupId).any { it.pubkey != me && it.at >= weekAgo }
    }

    private fun readValue(sec: Char, key: String): ReadValue =
        if (!settings.readReceipts.value) ReadValue.Off else ReadValue.At(host.read().readUpTo(sec, key, clock()))

    /** What my receipt in GROUP_ID says now (null: nothing to write there). */
    internal fun groupValues(groupId: String): Receipt? {
        if (!host.writes()) return null
        val sealedGroup = host.privateGroup(groupId)
        if (if (sealedGroup) !ReceiptGates.privateWriter else !ReceiptGates.groupWriter) return null
        val w = host.world()
        val g = w.group(groupId) ?: return null
        if (me !in g.members || g.members.size > Receipts.MAX_MEMBERS) return null
        if (!recentFromOthers(groupId)) return null
        val read = host.read()
        val roots = w.messages(groupId).map { it.id }.toSet()
        val threads = read.t.filterKeys { it in roots }.entries.sortedByDescending { it.value }.take(Receipts.MAX_THREADS).associate { it.key to it.value }
        // a private group's 8576 carries no thread entries (receipts.md §3: the h tag, delivered, read; receipt-copies.json)
        val now = Receipt(host.newestIn(groupId), readValue('c', groupId), if (settings.readReceipts.value && !sealedGroup) threads else emptyMap())
        // another device of mine may be ahead: the relay's copy of mine counts too
        val merged = Receipts.merge(book.of(ReceiptBook.group(groupId))[me]?.receipt, now, nextIsNewer = true)
        return if (sealedGroup) merged.copy(threads = emptyMap()) else merged
    }

    /**
     * The messages of CONV a receipt answers: someone else's; in Notes (MSG-106) my notes written on ANOTHER device of
     * mine (format 3: their seal's device), never one written here.
     */
    private fun answerable(s: DmSnapshot, conv: String): List<sh.belfry.core.dm.Dm> {
        val notes = conv == s.notesConv
        val here = if (notes) host.device() ?: return emptyList() else null
        return s.thread(conv).filter {
            (if (notes) it.device != null && it.device != here else !it.mine) &&
                !it.opening && !it.pending && it.failed == null && (it.kind == 14 || it.kind == sh.belfry.core.dm.DmFiles.KIND)
        }
    }

    /** What my receipt in people conversation CONV says now (null: nothing to write). */
    internal fun dmValues(conv: String): Receipt? {
        if (!host.writes() || !ReceiptGates.privateWriter) return null
        val s = host.dms()
        if (MailThreads.isMail(conv)) return null
        val notes = conv == s.notesConv
        if (notes) {
            // MSG-106 (vectors receipt-copies.json notes.send): only up to what THIS device showed
            val here = host.device() ?: return null
            val r = NoteReceipts.answer(s.thread(conv).filter { !it.opening && !it.pending && it.failed == null && (it.kind == 14 || it.kind == sh.belfry.core.dm.DmFiles.KIND) }
                .map { NoteReceipts.Note(it.at, it.device) }, here, notesShown) ?: return null
            if (r.delivered < clock() - WEEK) return null
            return Receipts.merge(book.of(ReceiptBook.conv(conv))[here]?.receipt, r, nextIsNewer = true)
        }
        val theirs = answerable(s, conv)
        val delivered = theirs.maxOfOrNull { it.at } ?: return null
        if (delivered < clock() - WEEK) return null
        // Notes: my own devices, so the Read receipts setting does not apply (receipts.md §3); and read only up to what
        // THIS device showed, never a mark synced from the device that wrote it (the lead, 2026-12-14)
        val readVal = if (!notes && !settings.readReceipts.value) ReadValue.Off else {
            val mark = if (notes) notesShown else host.read().readUpTo('d', conv, clock())
            ReadValue.At(theirs.filter { it.at <= mark }.maxOfOrNull { it.at } ?: 0L)
        }
        val now = Receipt(delivered, readVal)
        // another device of mine may be ahead (people), or this device's own last one came back (Notes: by device)
        val mine = if (notes) host.device() else me
        return Receipts.merge(mine?.let { book.of(ReceiptBook.conv(conv))[it]?.receipt }, now, nextIsNewer = true)
    }

    private suspend fun emitGroup(groupId: String, r: Receipt): Boolean {
        val sealedGroup = host.privateGroup(groupId)
        val tags = if (sealedGroup) listOf(listOf("h", groupId)) + Receipts.tags(r.copy(threads = emptyMap()))
            else Receipts.groupPlaceTags(groupId) + Receipts.tags(r)
        return host.enqueueGroup(groupId, if (sealedGroup) Receipts.KIND_PRIVATE else Receipts.KIND_GROUP, tags)
    }

    fun stop() { groupWriter.stop(); dmWriter.stop() }

    fun launchDms(flow: StateFlow<DmSnapshot>): kotlinx.coroutines.Job =
        scope.launch(Dispatchers.Default) { flow.collect { try { dmsChanged(it) } catch (e: Exception) { } } }

    companion object {
        const val K_SENT_GROUPS = "receipts-sent-groups"
        const val K_SENT_DMS = "receipts-sent-dms"
        const val K_NOTES_SHOWN = "receipts-notes-shown"
        const val WEEK = 7 * 86400L
    }
}
