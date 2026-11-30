package sh.belfry.core.dm

import sh.belfry.core.outbox.SendMark
import sh.belfry.core.outbox.SendMarks
import sh.belfry.core.read.ReadState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The mark on a shared inbox's sent card (receipts.md §4; the lead, 439d45b): only where this account holds its reports. */
class MailMarksTest {
    private fun snap(reports: Map<String, Report> = emptyMap(), out: Map<String, MailOut> = emptyMap()) =
        DmSnapshot(emptyList(), reports, ReadState.EMPTY, "me", mailOut = out)

    private fun mark(id: String?, s: DmSnapshot) = MailMarks.facts(id, listOf("lou@x.example" to "Lou"), s)?.let { SendMarks.of(it) }

    @Test
    fun someoneElsesReplyOrACardWithoutEmailIdHasNoMark() {
        assertNull(MailMarks.facts("e1", listOf("lou@x.example" to "Lou"), snap()))
        assertNull(MailMarks.facts(null, listOf("lou@x.example" to "Lou"), snap(mapOf("e1" to Report(Report.DELIVERED, "")))))
    }

    @Test
    fun theSendersDevicesFollowTheReports() {
        assertEquals(SendMark.CLOCK, mark("e1", snap(out = mapOf("e1" to MailOut("e1", "r1", "lou@x.example")))))
        assertEquals(SendMark.ONE, mark("e1", snap(out = mapOf("e1" to MailOut("e1", "r1", "lou@x.example", sentAt = 100)))))
        // not confirmed after two minutes: still one tick (the relay took it)
        assertEquals(SendMark.ONE, mark("e1", snap(mapOf("e1" to Report(Report.QUEUED, "")), mapOf("e1" to MailOut("e1", "r1", "lou@x.example", sentAt = 100)))))
        assertEquals(SendMark.TWO, mark("e1", snap(mapOf("e1" to Report(Report.DELIVERED, "", at = 130)))))
        assertEquals(SendMark.FAILED, mark("e1", snap(mapOf("e1" to Report(Report.FAILED, "552 mailbox full", at = 130)))))
        val f = MailMarks.facts("e1", listOf("lou@x.example" to "Lou", "office@x.example" to ""), snap(mapOf("e1" to Report(Report.DELIVERED, "", at = 130))))!!
        assertEquals(listOf(130L, 130L), f.people.map { it.deliveredAt })
    }

    @Test
    fun openedReportsAndPerRecipientRefusals() {
        val two = listOf("lou@x.example" to "Lou", "office@x.example" to "")
        val delivered = mapOf("e1" to Report(Report.DELIVERED, "", at = 130))
        fun snapOpened(o: Map<String, Long>) = DmSnapshot(emptyList(), delivered, ReadState.EMPTY, "me", opened = mapOf("e1" to o))
        assertEquals(SendMark.TWO_FIRST_BLUE, SendMarks.of(MailMarks.facts("e1", two, snapOpened(mapOf("lou@x.example" to 200)))!!))
        assertEquals(SendMark.TWO_BLUE, SendMarks.of(MailMarks.facts("e1", two, snapOpened(mapOf("lou@x.example" to 200, "office@x.example" to 210)))!!))
        // my receipts off: two grey at most
        assertEquals(SendMark.TWO, SendMarks.of(MailMarks.facts("e1", two, snapOpened(mapOf("lou@x.example" to 200, "office@x.example" to 210)), receiptsOn = false)!!))
        // a 7679 "Not delivered to a@b: …" line fails that one recipient
        val partly = DmSnapshot(emptyList(), mapOf("e1" to Report(Report.DELIVERED, "Not delivered to office@x.example: 550 no such user", at = 130)), ReadState.EMPTY, "me")
        val f = MailMarks.facts("e1", two, partly)!!
        assertEquals(listOf(false, true), f.people.map { it.failed })
        assertEquals(listOf(130L, null), f.people.map { it.deliveredAt })
    }
}
