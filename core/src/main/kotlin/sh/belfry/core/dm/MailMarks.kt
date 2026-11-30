package sh.belfry.core.dm

import sh.belfry.core.outbox.MarkFacts
import sh.belfry.core.outbox.SendPlace

/**
 * The mark of an e-mail reply sent as a shared inbox (receipts.md §4; the lead, 439d45b): the bridge's sent card (kind 9
 * `client belfry-mail-out`) carries `["email-id", id]`, the id the 7679 / 8577 reports name. Only the member who sent
 * it can open those reports, so the mark shows only where this account has a report or a send on its way for that id;
 * anyone else sees the card without a mark.
 */
object MailMarks {
    /**
     * The facts for EMAIL_ID going to RECIPIENTS (address to name), from this account's SNAPSHOT; null when this
     * account knows nothing of it (someone else's reply, or a card from before the email-id tag). In the outbox = the
     * clock; the relay took it = one tick, also when the belfry has not confirmed yet; delivered = two; opened (8577)
     * = blue (first tick when some opened it); failed = the red !. RECEIPTS_ON false: no blue (receipts.md §5).
     */
    fun facts(emailId: String?, recipients: List<Pair<String, String>>, snapshot: DmSnapshot, receiptsOn: Boolean = true): MarkFacts? {
        if (emailId.isNullOrEmpty()) return null
        val r = snapshot.report(emailId)
        val out = snapshot.mailOut[emailId]
        if (r == null && out == null) return null
        val failed = r?.status == Report.FAILED
        val rcpts = recipients.filter { it.first.isNotEmpty() || it.second.isNotEmpty() }.ifEmpty { listOf((out?.to.orEmpty()) to (out?.to.orEmpty())) }
        val people = sh.belfry.core.receipts.ReceiptPeople.email(rcpts, r?.status, r?.details, r?.at, snapshot.opened[emailId].orEmpty(), out?.sentAt ?: 0L)
        return MarkFacts(
            SendPlace.EMAIL,
            waiting = out != null && out.sentAt == null && r?.status != Report.DELIVERED && !failed,
            failed = failed,
            people = people,
            receiptsOn = receiptsOn,
        )
    }
}
