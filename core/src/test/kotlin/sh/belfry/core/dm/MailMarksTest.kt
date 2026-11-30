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

    private fun mark(id: String?, s: DmSnapshot) = MailMarks.facts(id, listOf("Lou"), s)?.let { SendMarks.of(it) }

    @Test
    fun someoneElsesReplyOrACardWithoutEmailIdHasNoMark() {
        assertNull(MailMarks.facts("e1", listOf("Lou"), snap()))
        assertNull(MailMarks.facts(null, listOf("Lou"), snap(mapOf("e1" to Report(Report.DELIVERED, "")))))
    }

    @Test
    fun theSendersDevicesFollowTheReports() {
        assertEquals(SendMark.CLOCK, mark("e1", snap(out = mapOf("e1" to MailOut("e1", "r1", "lou@x.example")))))
        assertEquals(SendMark.ONE, mark("e1", snap(out = mapOf("e1" to MailOut("e1", "r1", "lou@x.example", sentAt = 100)))))
        // not confirmed after two minutes: still one tick (the relay took it)
        assertEquals(SendMark.ONE, mark("e1", snap(mapOf("e1" to Report(Report.QUEUED, "")), mapOf("e1" to MailOut("e1", "r1", "lou@x.example", sentAt = 100)))))
        assertEquals(SendMark.TWO, mark("e1", snap(mapOf("e1" to Report(Report.DELIVERED, "", at = 130)))))
        assertEquals(SendMark.FAILED, mark("e1", snap(mapOf("e1" to Report(Report.FAILED, "552 mailbox full", at = 130)))))
        val f = MailMarks.facts("e1", listOf("Lou", "office@x.example"), snap(mapOf("e1" to Report(Report.DELIVERED, "", at = 130))))!!
        assertEquals(listOf(130L, 130L), f.people.map { it.deliveredAt })
    }
}
