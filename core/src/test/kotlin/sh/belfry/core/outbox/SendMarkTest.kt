package sh.belfry.core.outbox

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** MSG-80…: the one mark under a message of mine, and the details sheet's steps (Messages canvas messages/ticks-*). */
class SendMarkTest {
    private val lina = Recipient("Lina Moreau")
    private fun t(s: Long) = "t$s"
    private fun sec(ms: Long) = "s${ms / 1000}"

    @Test
    fun theMarkFollowsWhatTheAppKnows() {
        assertEquals(SendMark.FAILED, SendMarks.of(MarkFacts(SendPlace.DM, waiting = true, failed = true)))
        assertEquals(SendMark.CLOCK, SendMarks.of(MarkFacts(SendPlace.DM, waiting = true, people = listOf(lina))))
        assertEquals(SendMark.ONE, SendMarks.of(MarkFacts(SendPlace.DM, people = listOf(lina))))
        assertEquals(SendMark.TWO, SendMarks.of(MarkFacts(SendPlace.DM, people = listOf(lina.copy(deliveredAt = 10)))))
        assertEquals(SendMark.TWO_BLUE, SendMarks.of(MarkFacts(SendPlace.DM, people = listOf(lina.copy(deliveredAt = 10, readAt = 20)))))
        val three = listOf(Recipient("Ben", 10, 20), Recipient("Ana", 10), Recipient("Lina"))
        assertEquals(SendMark.TWO_FIRST_BLUE, SendMarks.of(MarkFacts(SendPlace.GROUP, people = three)))
        // my receipts off: two grey at most
        assertEquals(SendMark.TWO, SendMarks.of(MarkFacts(SendPlace.GROUP, people = three, receiptsOn = false)))
        // people whose receipts are off are left out of "everyone"; nobody shares: two grey
        assertEquals(SendMark.TWO_BLUE, SendMarks.of(MarkFacts(SendPlace.GROUP, people = listOf(Recipient("Ben", 10, 20), Recipient("Ana", 10, receiptsOff = true)))))
        assertEquals(SendMark.TWO, SendMarks.of(MarkFacts(SendPlace.GROUP, people = listOf(Recipient("Ana", 10, receiptsOff = true)))))
        // Notes (MSG-106): my other devices, at least one is enough; one device = one tick; the setting never applies
        val other = Recipient(sh.belfry.core.receipts.ReceiptPeople.NOTE_DEVICE)
        assertEquals(SendMark.ONE, SendMarks.of(MarkFacts(SendPlace.NOTE)))
        assertEquals(SendMark.ONE, SendMarks.of(MarkFacts(SendPlace.NOTE, people = listOf(other, other))))
        assertEquals(SendMark.TWO, SendMarks.of(MarkFacts(SendPlace.NOTE, people = listOf(other, other.copy(deliveredAt = 1)))))
        assertEquals(SendMark.TWO_BLUE, SendMarks.of(MarkFacts(SendPlace.NOTE, people = listOf(other.copy(deliveredAt = 1), other.copy(deliveredAt = 1, readAt = 2)), receiptsOn = false)))
        assertEquals("Shown on another device of yours. Show details", SendMarks.label(SendMark.TWO_BLUE, MarkFacts(SendPlace.NOTE)))
        // channels of more than 100: one tick at most
        assertEquals(SendMark.ONE, SendMarks.of(MarkFacts(SendPlace.CHANNEL, people = listOf(lina.copy(deliveredAt = 1)), large = true)))
        assertTrue(SendMark.CLOCK.faded && SendMark.FAILED.faded)
        assertFalse(SendMark.ONE.faded || SendMark.TWO_BLUE.faded)
    }

    @Test
    fun labelsSayTheStateThenShowDetails() {
        assertEquals("Read by Lina. Show details", SendMarks.label(SendMark.TWO_BLUE, MarkFacts(SendPlace.DM, people = listOf(lina.copy(deliveredAt = 1, readAt = 2)))))
        assertEquals("Not sent. Show details", SendMarks.label(SendMark.FAILED, MarkFacts(SendPlace.DM, failed = true)))
        assertEquals("At the belfry. Show details", SendMarks.label(SendMark.ONE, MarkFacts(SendPlace.DM, people = listOf(lina))))
        // an e-mail at one tick says it in its own words, everywhere
        assertEquals("The belfry got it. Show details", SendMarks.label(SendMark.ONE, MarkFacts(SendPlace.EMAIL, people = listOf(Recipient("Lou")))))
        assertEquals("The belfry got it", SendMarks.title(SendMark.ONE, MarkFacts(SendPlace.EMAIL)))
        assertEquals("Not sent yet. Show details", SendMarks.label(SendMark.CLOCK, MarkFacts(SendPlace.DM, waiting = true)))
        assertEquals("Delivered to Lina. Show details", SendMarks.label(SendMark.TWO, MarkFacts(SendPlace.DM, people = listOf(lina.copy(deliveredAt = 1)))))
    }

    @Test
    fun failedSheetSaysWhyUnderTheStepAndOffersTheActions() {
        val f = DetailsFacts(
            MarkFacts(SendPlace.DM, failed = true, people = listOf(lina)), SendDetailsText.what(SendPlace.DM, "Lina Moreau"), "Today",
            writtenAt = 100, error = "rate-limited: slow down", tries = 3, byYou = 1, lastTryWall = 220_000, connection = "Wi-Fi, good",
            text = "And gloves.",
        )
        val d = SendDetailsBuilder.of(f, ::t, ::sec)
        assertEquals("Not sent", d.title)
        assertEquals("Message to Lina Moreau · Today", d.what)
        assertEquals(listOf("Sent", "Refused by the belfry", "Delivered to Lina"), d.steps.map { it.label })
        assertEquals("Too many at once, try again later", d.steps[1].sub)
        assertEquals(StepState.FAILED, d.steps[1].state)
        assertEquals(StepState.NOT_YET, d.steps[2].state)
        assertNull(d.steps[2].right)
        assertEquals(listOf("Attempts" to "3 · 2 automatic, 1 by you", "Last attempt" to "s220 · refused", "Connection" to "Wi-Fi, good"), d.facts)
        assertTrue(d.actions && d.canRetry)
    }

    @Test
    fun aClockWithTriesSaysWhichStepItWaitsOn() {
        val f = DetailsFacts(
            MarkFacts(SendPlace.DM, waiting = true, people = listOf(lina)), "Message to Lina Moreau", "Today", writtenAt = 100,
            tries = 3, byYou = 1, online = false, offlineSince = 120, connection = "None since t120",
        )
        val d = SendDetailsBuilder.of(f, ::t, ::sec)
        assertEquals("Not sent yet", d.title)
        assertEquals(SendStep("Arrived at the belfry", StepState.WAITING, "waiting", "No connection since t120"), d.steps[1])
        assertEquals(listOf("Sent", "Arrived at the belfry", "Delivered to Lina", "Read by Lina"), d.steps.map { it.label })
        assertTrue(d.actions)
        // a clock with no try ended yet: nothing to do, no buttons, no second group
        val fresh = SendDetailsBuilder.of(f.copy(tries = 0, online = true, step = "waiting for the relay"), ::t, ::sec)
        assertFalse(fresh.actions)
        assertTrue(fresh.facts.isEmpty())
        assertEquals("Waiting for the relay to answer", fresh.steps[1].sub)
    }

    @Test
    fun oneTickWaitsOnDeliveryAndNoButtons() {
        val d = SendDetailsBuilder.of(DetailsFacts(MarkFacts(SendPlace.DM, people = listOf(lina)), "Message to Lina Moreau", "Today", 100, arrivedAt = 101), ::t, ::sec)
        assertEquals("At the belfry", d.title)
        assertEquals(SendStep("Arrived at the belfry", StepState.DONE, "t101"), d.steps[1])
        assertEquals(SendStep("Delivered to Lina", StepState.WAITING, "waiting"), d.steps[2])
        assertEquals(SendStep("Read by Lina", StepState.NOT_YET, null), d.steps[3])
        assertFalse(d.actions)
    }

    @Test
    fun notPickedUpYetOnlyForSomeoneWhoseAppWritesReceiptsAfterTwoMinutes() {
        val writes = Recipient("Lina Moreau", writes = true)
        val f = DetailsFacts(MarkFacts(SendPlace.DM, people = listOf(writes)), "Message to Lina Moreau", "Today", 100, arrivedAt = 101, now = 101 + 119)
        assertNull(SendDetailsBuilder.of(f, ::t, ::sec).steps[2].sub, "not yet two minutes")
        assertEquals(SendDetailsText.NOT_PICKED_UP, SendDetailsBuilder.of(f.copy(now = 101 + 120), ::t, ::sec).steps[2].sub)
        // an app that has sent none: never
        val silent = f.copy(mark = MarkFacts(SendPlace.DM, people = listOf(lina)), now = 101 + 600)
        assertNull(SendDetailsBuilder.of(silent, ::t, ::sec).steps[2].sub)
        // several: the person's row
        val group = DetailsFacts(MarkFacts(SendPlace.GROUP, people = listOf(Recipient("Ana", 101), Recipient("Ben", writes = true), Recipient("Lou"))),
            "Message to Ladder crew", "Today", 100, 101, now = 400)
        assertEquals(listOf("Delivered t101", "Not picked up yet", "Waiting"), SendDetailsBuilder.of(group, ::t, ::sec).people.map { it.state })
    }

    @Test
    fun aGroupOrChannelWhereNobodyHasItYetSaysWaitingThenNotPickedUp() {
        // Messages canvas v29, n-messages-ticks "AS BUILT ON THE WEB" (chat 9bb62c2)
        for (place in listOf(SendPlace.GROUP, SendPlace.CHANNEL)) {
            val people = listOf(Recipient("Ana"), Recipient("Ben", writes = true), Recipient("Lou"), Recipient("Mia"), Recipient("Noa"), Recipient("Ola"), Recipient("Pia"))
            val f = DetailsFacts(MarkFacts(place, people = people), "Message", "Today", 100, arrivedAt = 101, now = 101 + 119)
            val d = SendDetailsBuilder.of(f, ::t, ::sec)
            // no "0 of 7"
            assertEquals(SendStep("Delivered", StepState.WAITING, "waiting"), d.steps[2], "$place")
            assertEquals(SendStep("Read", StepState.NOT_YET, null), d.steps[3], "$place")
            // two minutes on, someone waited for has sent receipts before
            assertEquals(SendStep("Delivered", StepState.WAITING, "waiting", SendDetailsText.NOT_PICKED_UP), SendDetailsBuilder.of(f.copy(now = 101 + 120), ::t, ::sec).steps[2], "$place")
            // nobody waited for has ever sent one: no line
            val silent = f.copy(mark = MarkFacts(place, people = people.map { it.copy(writes = false) }), now = 101 + 600)
            assertNull(SendDetailsBuilder.of(silent, ::t, ::sec).steps[2].sub, "$place")
            // someone has it: the step counts, no line
            val one = f.copy(mark = MarkFacts(place, people = listOf(Recipient("Ana", 150)) + people.drop(1)), now = 101 + 600)
            val d1 = SendDetailsBuilder.of(one, ::t, ::sec).steps[2]
            assertEquals("Delivered to 1 of 7", d1.label)
            assertNull(d1.sub, "$place")
        }
    }

    @Test
    fun noPeopleListOnAFailedOrWaitingMessage() {
        val people = listOf(Recipient("Ana"), Recipient("Ben"), Recipient("Lou"))
        for (m in listOf(MarkFacts(SendPlace.CHANNEL, failed = true, people = people), MarkFacts(SendPlace.CHANNEL, waiting = true, people = people))) {
            val d = SendDetailsBuilder.of(DetailsFacts(m, "Message in #garden", "Today", 100, error = "rate-limited: slow down", tries = 2), ::t, ::sec)
            assertTrue(d.people.isEmpty())
            assertNull(d.peopleTitle)
            assertTrue(d.actions)
        }
    }

    @Test
    fun severalPeopleListedReadFirst() {
        val people = listOf(Recipient("Lina Moreau"), Recipient("Ana Silva", 140), Recipient("Ben Okafor", 140, 160))
        val d = SendDetailsBuilder.of(DetailsFacts(MarkFacts(SendPlace.GROUP, people = people), "Message to Ladder crew", "Today", 140, 140), ::t, ::sec)
        assertEquals("Read by 1 of 3", d.title)
        assertEquals(listOf("Sent", "Arrived at the belfry", "Delivered to 2 of 3", "Read by 1 of 3"), d.steps.map { it.label })
        assertEquals("People", d.peopleTitle)
        assertEquals(listOf(PersonLine("Ben Okafor", "Read t160"), PersonLine("Ana Silva", "Delivered t140"), PersonLine("Lina Moreau", "Waiting")), d.people)
    }

    @Test
    fun receiptsOffAndLargeChannels() {
        val off = SendDetailsBuilder.of(DetailsFacts(MarkFacts(SendPlace.DM, people = listOf(lina.copy(deliveredAt = 101)), receiptsOn = false), "x", "Today", 100, 101), ::t, ::sec)
        assertEquals("Delivered", off.title)
        assertEquals(SendStep("Read", StepState.NOT_YET, null, "Read receipts are off"), off.steps.last())
        val large = SendDetailsBuilder.of(DetailsFacts(MarkFacts(SendPlace.CHANNEL, large = true), "Message in #town-hall", "Today", 100, 100), ::t, ::sec)
        assertEquals("At the belfry", large.title)
        assertEquals(listOf("Sent", "Arrived at the belfry", "Delivered"), large.steps.map { it.label })
        assertEquals("No receipts in a channel of more than 100 people", large.steps.last().sub)
    }

    @Test
    fun notesStopAtTheBelfry() {
        val d = SendDetailsBuilder.of(DetailsFacts(MarkFacts(SendPlace.NOTE), "Note to yourself", "Today", 100, 100), ::t, ::sec)
        assertEquals(listOf("Sent", "Arrived at the belfry"), d.steps.map { it.label })
    }

    @Test
    fun emailSteps() {
        val lou = Recipient("Lou", deliveredAt = 120)
        val d = SendDetailsBuilder.of(
            DetailsFacts(MarkFacts(SendPlace.EMAIL, people = listOf(lou.copy(readAt = 200))), "E-mail to Lou (lou@parkfriends.example)", "Today", 100, 110,
                mailStatus = SendDetailsBuilder.REPORT_DELIVERED, mailAt = 120),
            ::t, ::sec,
        )
        assertEquals("Opened", d.title)
        assertEquals(listOf("Sent", "The belfry got it", "Delivered to Lou's mail", "Opened by Lou"), d.steps.map { it.label })
        assertEquals(SendDetailsText.OPENED_CAVEAT, d.steps[3].sub)
        assertEquals("t200", d.steps[3].right)

        // the provider refused it: red !, its words on the Delivered step (scrubbed), no Try again possible here
        val failed = SendDetailsBuilder.of(
            DetailsFacts(MarkFacts(SendPlace.EMAIL, failed = true, people = listOf(Recipient("Lou"))), "E-mail to Lou", "Today", 100, 110,
                mailStatus = SendDetailsBuilder.REPORT_FAILED, mailWords = "552 mailbox full for lou@parkfriends.example", mailAt = 130, tries = 2, byYou = 1,
                retryable = false),
            ::t, ::sec,
        )
        assertEquals("Not sent", failed.title)
        assertEquals(listOf("Sent", "The belfry got it", "Refused by Lou's mail"), failed.steps.map { it.label })
        assertEquals("Lou's mailbox is full (552 mailbox full for <address>)", failed.steps[2].sub)
        assertEquals(StepState.DONE, failed.steps[1].state)
        assertEquals("Attempts" to "2 · 1 automatic, 1 by you", failed.facts.first())
        assertTrue(failed.actions)
        assertFalse(failed.canRetry)

        // several recipients
        val two = SendDetailsBuilder.of(
            DetailsFacts(MarkFacts(SendPlace.EMAIL, people = listOf(Recipient("Lou", 120, 200), Recipient("office@parkfriends.example", 120))), "E-mail to Lou and the park office", "Today",
                100, 110, mailStatus = SendDetailsBuilder.REPORT_DELIVERED, mailAt = 120),
            ::t, ::sec,
        )
        assertEquals("Opened by 1 of 2", two.title)
        assertEquals("Delivered to 2 of 2", two.steps[2].label)
        assertEquals("Recipients", two.peopleTitle)
        assertEquals(listOf(PersonLine("Lou", "Opened t200"), PersonLine("office@parkfriends.example", "Delivered t120")), two.people)
    }

    @Test
    fun anUnconfirmedEmailStaysAtOneTickWithTryAgainAndDiscard() {
        // the lead (receipts.md 439d45b): the relay took it, so never a red !
        val facts = MarkFacts(SendPlace.EMAIL, people = listOf(Recipient("Lou")))
        assertEquals(SendMark.ONE, SendMarks.of(facts))
        val d = SendDetailsBuilder.of(
            DetailsFacts(facts, "E-mail to Lou", "Today", 100, 110, unconfirmed = true, tries = 1, connection = "Wi-Fi, good"),
            ::t, ::sec,
        )
        assertEquals("The belfry got it", d.title)
        assertEquals(SendStep("Delivered to Lou's mail", StepState.NOT_YET, null, "The belfry has not confirmed yet"), d.steps[2])
        // no Connection row: it is at the belfry; Tries stays
        assertEquals(listOf("Attempts"), d.facts.map { it.first })
        assertEquals(StepState.DONE, d.steps[1].state)
        assertTrue(d.actions && d.canRetry)
        // not yet unconfirmed: nothing to do
        assertFalse(SendDetailsBuilder.of(DetailsFacts(facts, "E-mail to Lou", "Today", 100, 110), ::t, ::sec).actions)
    }

    @Test
    fun detailsNeverCarryKeysAddressesOrTheText() {
        val f = DetailsFacts(
            MarkFacts(SendPlace.DM, failed = true, people = listOf(lina)), "Message to Lina", "Today", 100,
            error = "blocked: And gloves. from npub1qqqqqqqqqqqqqqqqqqqqqqqqq see https://x.example", text = "And gloves.",
        )
        val sub = SendDetailsBuilder.of(f, ::t, ::sec).steps[1].sub!!
        assertFalse(sub.contains("And gloves."))
        assertFalse(sub.contains("npub1"))
        assertFalse(sub.contains("https://"))
    }

    @Test
    fun wordsOfTheSecondGroup() {
        assertEquals("none yet", SendDetailsText.tries(0, 0))
        assertEquals("2", SendDetailsText.tries(2, 0))
        assertEquals("Wi-Fi, good", SendDetailsText.connection(true, true, "Wi-Fi", null))
        assertEquals("None since 10:42", SendDetailsText.connection(false, false, "Wi-Fi", "10:42"))
        assertEquals("Connecting", SendDetailsText.connection(true, false, null, null))
    }
}
