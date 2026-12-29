package sh.belfry.app

import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.chat.ChannelScreen
import sh.belfry.app.ui.expenses.ExpenseScreen
import sh.belfry.app.ui.expenses.ExpensesScreen
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.engine.addExpense
import sh.belfry.core.engine.setExpenses
import sh.belfry.core.model.Expenses

/** Expenses (docs/expenses.md; the web's hand-over of 29 Dec 2026): recording where a message is written, the account, one record. */
class ExpensesTest : DemoShots() {
    private val pod = Demo.POD_OPEN
    private fun on(who: String = "everyone") {
        runBlocking { session.setExpenses(pod, who, "eur") }
        until { world.group(pod)?.expenses?.on == true }
    }
    private fun until(what: () -> Boolean) = compose.waitUntil(10_000) { settle(); what() }
    private fun shows(text: String) = assertTrue("\"$text\" is not shown", compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty())
    private fun dinner(): Expenses.Expense {
        val all = world.group(pod)!!.members.toList()
        runBlocking { session.addExpense(pod, Expenses.Draft(Expenses.Type.EXPENSE, "Dinner", 4200, "eur", "2026-11-10", listOf(Expenses.Part(session.me, 4200)), Expenses.splitEqually(4200, all, session.me)!!, Expenses.Split.EQUAL)) }
        until { world.expenses(pod).any { !world.isPending(it.id) } }
        return world.expenses(pod).first()
    }

    @Test fun offNothingOfItShows() {
        compose.setContent { BelfryTheme { InDemo { ChannelScreen(pod) } } }
        assertTrue(compose.onAllNodesWithTag("quick-expense").fetchSemanticsNodes().isEmpty())
        assertTrue(world.expenses(pod).isEmpty())
    }

    /** You paid, for everyone: only the amount is needed. */
    @Test fun firstRecordIt() {
        on()
        compose.setContent { BelfryTheme { InDemo { ExpensesScreen(pod) } } }
        shows("No expenses yet")
        compose.onNodeWithTag("expenses-add").performClick()
        compose.onNodeWithTag("quick-send").assertIsNotEnabled()
        compose.onNodeWithTag("quick-amount").performTextInput("42")
        shows("each")
        compose.onNodeWithTag("quick-title").performTextInput("Dinner")
        compose.onNodeWithTag("quick-send").assertIsEnabled().performClick()
        until { world.expenses(pod).size == 1 }
        val v = world.expenses(pod).single().now
        assertEquals(listOf(session.me to 4200L), v.payers.map { it.who to it.amount })
        assertEquals(4200, v.shares.sumOf { it.amount })
        assertEquals("Dinner", v.title)
        compose.waitForIdle()
        shows("You are owed")
    }

    @Test fun oneClearAmountOrNone() {
        on()
        compose.setContent { BelfryTheme { InDemo { ExpensesScreen(pod) } } }
        compose.onNodeWithTag("expenses-add").performClick()
        compose.onNodeWithTag("quick-amount").performTextInput("1.250")
        shows("Write the amount as")
        compose.onNodeWithTag("quick-send").assertIsNotEnabled()
    }

    @Test fun theCardInTheConversationOpensIt() {
        on()
        val x = dinner()
        compose.setContent { BelfryTheme { InDemo { ChannelScreen(pod) } } }
        compose.onNodeWithTag("expense-card").assertExists()
        shows("You paid for everyone")
        compose.onNodeWithText("Dinner").performClick()
        assertEquals(Routes.expense(pod, x.id), nav.went.last())
    }

    @Test fun editedAndRemoved() {
        on()
        val x = dinner()
        compose.setContent { BelfryTheme { InDemo { ExpenseScreen(pod, x.id) } } }
        compose.onNodeWithTag("expense-more").performClick()
        compose.onNodeWithTag("expense-menu-edit").performClick()
        compose.onNodeWithTag("expense-amount").performTextReplacement("60")
        compose.onNodeWithTag("expense-save").performScrollTo().performClick()
        until { world.expenses(pod).single().now.amount == 6000L && !world.isPending(world.expenses(pod).single().now.id) }
        shows("changed the amount: €42.00 → €60.00")
        compose.onNodeWithTag("expense-more").performClick()
        compose.onNodeWithTag("expense-menu-remove").performClick()
        compose.onNodeWithTag("expense-remove").performClick()
        until { world.expenses(pod).single().now.removed }
        compose.waitForIdle()
        shows("It no longer counts")
    }

    /** A private conversation: turned on from its ＋, recorded there, its card and the account. */
    @Test fun inAPrivateConversation() {
        val conv = "n:" + Demo.lena.pubkey
        runBlocking { session.setExpenses(conv, "everyone", "eur") }
        until { session.dms.value.expenses[conv]?.setting?.on == true }
        runBlocking { session.addExpense(conv, Expenses.Draft(Expenses.Type.EXPENSE, "Paint", 3000, "eur", "2026-11-10", listOf(Expenses.Part(Demo.lena.pubkey, 3000)), Expenses.splitEqually(3000, listOf(session.me, Demo.lena.pubkey), Demo.lena.pubkey)!!, Expenses.Split.EQUAL)) }
        until { session.dms.value.expenses[conv]?.records?.size == 1 }
        compose.setContent { BelfryTheme { InDemo { sh.belfry.app.ui.people.ConversationScreen(conv) } } }
        compose.onNodeWithTag("expense-card").assertExists()
        shows("you owe €15.00")
        compose.onNodeWithTag("bar-menu").performClick()
        for (t in listOf("cm-todos", "cm-photos", "cm-files", "cm-profile", "cm-settings")) compose.onNodeWithTag(t).assertExists()
        compose.onNodeWithTag("cm-expenses").performScrollTo().performClick()
        assertEquals(Routes.expenses(conv), nav.went.last())
    }

    /** UI-129 / CH-133: the menu under the bar, in the web's order; leaving asks. */
    @Test fun theMenuUnderTheBar() {
        on(); dinner()
        compose.setContent { BelfryTheme { InDemo { sh.belfry.app.ui.chat.ChannelMenu(pod, NOW) } } }
        val tags = listOf("pd-parent", "pd-who", "pd-search", "pd-todos", "pd-expenses", "pd-notifications", "pd-members", "pd-log", "pd-settings", "pd-leave")
        val tops = tags.map { compose.onNodeWithTag(it).fetchSemanticsNode().positionInRoot.y }
        assertEquals(tops.sorted(), tops)
        shows("Only members can read this")
        assertTrue(compose.onAllNodesWithText("Invite", substring = true).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag("pd-leave").performScrollTo().performClick()
        compose.onNodeWithTag("leave-yes").performClick()
        until { session.me !in world.group(pod)!!.members }
    }

    /** The chip under the text: what was typed goes along to the expense, "Message" takes it back. */
    @Test fun theChipChangesWhatIsSent() {
        on()
        compose.setContent { BelfryTheme { InDemo { ChannelScreen(pod) } } }
        val field = androidx.compose.ui.test.hasSetTextAction() and androidx.compose.ui.test.hasTestTag("composer-field")
        compose.onNode(field).performTextInput("Dinner in the village")
        compose.onNodeWithTag("composer-chip").performClick()
        compose.onNodeWithTag("chip-expense").performClick()
        compose.onNodeWithTag("quick-expense").assertExists()
        shows("Dinner in the village")
        compose.onNodeWithTag("quick-type").performClick()
        compose.onNodeWithTag("quick-type-message").performClick()
        compose.waitForIdle()
        shows("Dinner in the village")
        assertTrue(compose.onAllNodesWithTag("quick-expense").fetchSemanticsNodes().isEmpty())
    }

    /** What was typed is never lost through the chip: closed without saving, it is back in the message field. */
    @Test fun closedWithoutSavingTheTextIsBack() {
        on()
        compose.setContent { BelfryTheme { InDemo { ChannelScreen(pod) } } }
        val field = androidx.compose.ui.test.hasSetTextAction() and androidx.compose.ui.test.hasTestTag("composer-field")
        compose.onNode(field).performTextInput("Bring the long ladder")
        for (kind in listOf("chip-to-do", "chip-expense")) {
            compose.onNodeWithTag("composer-chip").performClick()
            compose.onNodeWithTag(kind).performClick()
            compose.waitForIdle()
            androidx.test.espresso.Espresso.pressBack()
            compose.waitUntil(5_000) { compose.onAllNodes(field and androidx.compose.ui.test.hasText("Bring the long ladder")).fetchSemanticsNodes().size == 1 }
        }
    }

    private val amount = androidx.compose.ui.test.hasTestTag("quick-amount")
    private fun gone(what: String) = waitOrSay(what) { compose.onAllNodesWithTag("quick-expense").fetchSemanticsNodes().isEmpty() }

    /** Xavier, 29 Dec 2026: a tap in the feed, or the menu under the bar opened, puts a new expense away; what is in it is kept. */
    @Test fun aTapInTheFeedPutsItAway() {
        on()
        compose.setContent { BelfryTheme { InDemo { ChannelScreen(pod) } } }
        fun open() { compose.onNodeWithTag("composer-chip").performClick(); compose.onNodeWithTag("chip-expense").performClick(); compose.waitForIdle() }
        // (the chip is there once something is written)
        compose.onNode(androidx.compose.ui.test.hasSetTextAction() and androidx.compose.ui.test.hasTestTag("composer-field")).performTextInput("Paint")
        open()
        compose.onNode(amount).performTextInput("42")
        compose.waitForIdle()
        compose.onNodeWithTag("channel-feed").performTouchInput { click(center) }
        gone("put away by a tap")
        compose.onNodeWithTag("composer-field").assertIsNotFocused()
        open()
        waitOrSay("the amount is back") { compose.onAllNodes(amount and androidx.compose.ui.test.hasText("42", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("bar-menu").performClick()
        gone("put away by the menu")
        compose.onNodeWithTag("pull-open").assertExists()
    }

    /** The keyboard goes with a tap in the feed, and stays through a scroll. */
    @Test fun aTapInTheFeedPutsTheKeyboardAway() {
        compose.setContent { BelfryTheme { InDemo { ChannelScreen(Demo.GENERAL) } } }
        compose.onNodeWithTag("composer-field").performClick().assertIsFocused()
        compose.onNodeWithTag("channel-feed").performTouchInput { swipeDown() }
        compose.onNodeWithTag("composer-field").assertIsFocused()
        compose.onNodeWithTag("channel-feed").performTouchInput { click(center) }
        compose.onNodeWithTag("composer-field").assertIsNotFocused()
    }

    /** The same in a private conversation. */
    @Test fun inAConversationToo() {
        val conv = "n:" + Demo.lena.pubkey
        runBlocking { session.setExpenses(conv, "everyone", "eur") }
        until { session.dms.value.expenses[conv]?.setting?.on == true }
        compose.setContent { BelfryTheme { InDemo { sh.belfry.app.ui.people.ConversationScreen(conv) } } }
        fun open() { compose.onNodeWithTag("composer-chip").performClick(); compose.onNodeWithTag("chip-expense").performClick(); compose.waitForIdle() }
        // (the chip is there once something is written)
        compose.onNode(androidx.compose.ui.test.hasSetTextAction() and androidx.compose.ui.test.hasTestTag("composer-field")).performTextInput("Paint")
        open()
        compose.onNodeWithTag("conv-feed").performTouchInput { click(center) }
        gone("put away by a tap")
        open()
        compose.onNodeWithTag("bar-menu").performClick()
        gone("put away by the menu")
    }

    /** "#" is for channels only. */
    @Test fun theChipSaysWhere() {
        fun word(id: String) = sh.belfry.app.ui.chat.placeWord(world.group(id)!!)
        assertTrue(word(Demo.GARDEN).startsWith("#"))
        assertEquals("in " + world.group(pod)!!.name, word(pod))
        assertTrue(word(Demo.GENERAL).startsWith("in "))
        val event = world.calendar.first { it.groupId.isNotEmpty() && world.group(it.groupId) != null }
        assertTrue(word(event.groupId).startsWith("in "))
    }
}
