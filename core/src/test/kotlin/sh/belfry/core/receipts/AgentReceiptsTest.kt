package sh.belfry.core.receipts

import kotlin.test.Test
import kotlin.test.assertEquals

/** MSG-109 (receipts.md §1 at server da0ab86): in a DM with agents only, the agents' receipts move the ticks. */
class AgentReceiptsTest {
    private val a = "a".repeat(64)
    private val b = "b".repeat(64)
    private val bot = "c".repeat(64)
    private val bot2 = "d".repeat(64)
    private fun r(delivered: Long, read: Long) = Receipt(delivered, ReadValue.At(read))
    private fun mark(where: Where, others: List<String>, agents: Set<String>, receipts: Map<String, Receipt>, reading: Set<String> = emptySet()) =
        Receipts.markFor(MarkInput(where, Sent.OK, 1000, null, others, agents, reading, receipts = receipts)).key

    @Test
    fun aDmWithAnAgentCountsItsReceipts() {
        assertEquals("one", mark(Where.PEOPLE, listOf(bot), setOf(bot), emptyMap()), "no receipt yet")
        assertEquals("two", mark(Where.PEOPLE, listOf(bot), setOf(bot), mapOf(bot to r(1000, 0))), "delivered")
        assertEquals("blue", mark(Where.PEOPLE, listOf(bot), setOf(bot), mapOf(bot to r(1000, 1000))), "read")
    }

    @Test
    fun severalAgentsAndNobodyElseCountToo() {
        assertEquals("half", mark(Where.PEOPLE, listOf(bot, bot2), setOf(bot, bot2), mapOf(bot to r(1000, 1000), bot2 to r(1000, 0))), "one read")
        assertEquals("blue", mark(Where.PEOPLE, listOf(bot, bot2), setOf(bot, bot2), mapOf(bot to r(1000, 1000), bot2 to r(1000, 1000))), "both read")
    }

    @Test
    fun withAPersonInItAgentsStillDontCount() {
        assertEquals("one", mark(Where.PEOPLE, listOf(a, bot), setOf(bot), mapOf(bot to r(1000, 1000))), "the agent alone delivers nothing")
        assertEquals("blue", mark(Where.PEOPLE, listOf(a, b, bot), setOf(bot), mapOf(a to r(1000, 1000), b to r(1000, 1000))), "the people decide")
    }

    @Test
    fun aReadingGuestDoesntMakeItMixed() {
        assertEquals("blue", mark(Where.PEOPLE, listOf(bot, a), setOf(bot), mapOf(bot to r(1000, 1000)), reading = setOf(a)), "guest left out, agent counts")
    }

    @Test
    fun groupsAndChannelsAreUnchanged() {
        assertEquals("one", mark(Where.CHANNEL, listOf(bot), setOf(bot), mapOf(bot to r(1000, 1000))), "channel")
        assertEquals("one", mark(Where.PRIVATE_GROUP, listOf(bot), setOf(bot), mapOf(bot to r(1000, 1000))), "private group")
    }

    @Test
    fun theSheetListsTheAgent() {
        val m = MarkInput(Where.PEOPLE, Sent.OK, 1000, null, listOf(bot), setOf(bot))
        assertEquals(listOf(bot), Receipts.counted(m))
        assertEquals(listOf("Bot"), Receipts.recipients(m, emptyMap()) { "Bot" }.map { it.name })
    }
}
