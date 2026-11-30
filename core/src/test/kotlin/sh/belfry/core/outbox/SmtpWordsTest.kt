package sh.belfry.core.outbox

import sh.belfry.core.receipts.ReceiptPeople
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** A mail server's refusal in plain words, its own words kept in parentheses (canvas messages/ticks-sheet-email-failed). */
class SmtpWordsTest {
    @Test
    fun mailboxFull() {
        assertEquals("Lou's mailbox is full (552 mailbox full)", SmtpWords.plain("Lou", "552 mailbox full"))
        assertEquals("Lou's mailbox is full (452 4.2.2 Over quota)", SmtpWords.plain("Lou", "452 4.2.2 Over quota"))
        assertEquals("Lou's mailbox is full (550 5.2.2 The email account is over quota)", SmtpWords.plain("Lou", "550 5.2.2 The email account is over quota"))
    }

    @Test
    fun addressDoesNotExist() {
        assertEquals("Lou's address doesn't exist (550 5.1.1 User unknown)", SmtpWords.plain("Lou", "550 5.1.1 User unknown"))
        assertEquals("Lou's address doesn't exist (550 No such user here)", SmtpWords.plain("Lou", "550 No such user here"))
        assertEquals("Lou's address doesn't exist (553 mailbox unavailable)", SmtpWords.plain("Lou", "553 mailbox unavailable"))
        assertEquals("Lou's address doesn't exist (551 not local)", SmtpWords.plain("Lou", "551 not local"))
    }

    @Test
    fun refusedByTheServer() {
        assertEquals("Lou's mail server refused it (554 5.7.1 Message rejected as spam)", SmtpWords.plain("Lou", "554 5.7.1 Message rejected as spam"))
        assertEquals("Lou's mail server refused it (550 blocked by policy)", SmtpWords.plain("Lou", "550 blocked by policy"))
        assertEquals("Lou's mail server refused it (554 transaction failed)", SmtpWords.plain("Lou", "554 transaction failed"))
        // anything else: refused, with its words
        assertEquals("Lou's mail server refused it (421 try later)", SmtpWords.plain("Lou", "421 try later"))
        assertEquals("Lou's mail server refused it", SmtpWords.plain("Lou", ""))
        assertEquals("Lou's mail server refused it", SmtpWords.plain("Lou", null))
    }

    @Test
    fun noNameTheAddressAndWordsScrubbed() {
        assertEquals("office@park.example's mailbox is full (552 mailbox full)", SmtpWords.plain("office@park.example", "552 mailbox full"))
        val w = SmtpWords.plain("Lou", "550 5.1.1 <lou@park.example>: user unknown, see https://help.example/x")
        assertEquals("Lou's address doesn't exist (550 5.1.1 <<address>>: user unknown, see <link>)", w)
        assertFalse(w.contains("lou@park.example"))
        assertEquals("Their mail server refused it (500 no)", SmtpWords.plain("", "500 no"))
    }

    @Test
    fun severalRecipientsRowsSayTheirOwnReason() {
        val people = ReceiptPeople.email(
            listOf("lou@park.example" to "Lou", "office@park.example" to ""), "delivered",
            "Delivered to lou@park.example\nNot delivered to office@park.example: 550 5.1.1 User unknown", 130, emptyMap(), 100,
        )
        assertEquals(listOf(null, "550 5.1.1 User unknown"), people.map { it.reason })
        val d = SendDetailsBuilder.of(
            DetailsFacts(MarkFacts(SendPlace.EMAIL, people = people), "E-mail to Lou and the park office", "Today", 100, 110,
                mailStatus = SendDetailsBuilder.REPORT_DELIVERED, mailAt = 130),
            { "t$it" }, { "s$it" },
        )
        assertEquals(listOf("Delivered t130", "office@park.example's address doesn't exist (550 5.1.1 User unknown)"), d.people.map { it.state })
    }
}
