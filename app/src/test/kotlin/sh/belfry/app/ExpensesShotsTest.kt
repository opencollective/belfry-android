package sh.belfry.app

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import kotlinx.coroutines.runBlocking
import org.junit.Test
import sh.belfry.app.ui.chat.ChannelScreen
import sh.belfry.app.ui.expenses.ExpenseScreen
import sh.belfry.app.ui.expenses.ExpenseSheet
import sh.belfry.app.ui.expenses.ExpensesScreen
import sh.belfry.core.engine.Demo
import sh.belfry.core.engine.addExpense
import sh.belfry.core.engine.setExpenses
import sh.belfry.core.model.Expenses
import sh.belfry.core.model.expensePlace

/** Pictures of expenses against the web's 14 to 23 and 26 (by hand, `-f shots='*ExpensesShots*'`). */
class ExpensesShotsTest : DemoShots() {
    private val pod = Demo.POD_OPEN
    private fun on(records: Boolean = true) {
        runBlocking { session.setExpenses(pod, "everyone", "eur") }
        val all = world.group(pod)!!.members.toList()
        fun add(title: String, n: Long, by: String) = runBlocking { session.addExpense(pod, Expenses.Draft(Expenses.Type.EXPENSE, title, n, "eur", "2026-11-10", listOf(Expenses.Part(by, n)), Expenses.splitEqually(n, all, by)!!, Expenses.Split.EQUAL)) }
        if (records) { add("Dinner in the village", 4200, session.me); add("🚌 Bus tickets", 1860, Demo.lena.pubkey) }
        repeat(20) { settle(); Thread.sleep(25) }
    }
    private fun tap(tag: String) = compose.onNodeWithTag(tag).performClick()
    private fun quick(name: String, vararg open: String) { on(false); demoShot(name, act = {
        tap("expenses-add")
        compose.onNodeWithTag("quick-amount").performTextInput("42"); compose.onNodeWithTag("quick-title").performTextInput("Dinner in the village")
        open.forEach(::tap)
    }) { ExpensesScreen(pod) } }

    @Test fun start() { on(false); demoShot("expenses-quick-start", act = { tap("expenses-add") }) { ExpensesScreen(pod) } }
    @Test fun quickFilled() = quick("expenses-quick-filled")
    @Test fun quickPayer() = quick("expenses-quick-payer", "quick-payer")
    @Test fun quickSplit() = quick("expenses-quick-split", "quick-split")
    @Test fun card() { on(); demoShot("expenses-card") { ChannelScreen(pod) } }
    @Test fun account() { on(); demoShot("expenses-account") { ExpensesScreen(pod) } }
    @Test fun record() { on(); demoShot("expenses-record") { ExpenseScreen(pod, world.expenses(pod).first { it.author == session.me && it.now.amount == 4200L }.id) } }
    @Test fun edit() { on(); demoScreenShot("expenses-edit") { ExpenseSheet(world.expensePlace(pod)!!, world.expenses(pod).first { it.now.amount == 4200L }) {} } }
    @Test fun editSplit() { on(); demoScreenShot("expenses-edit-split", act = { tap("expense-row-whom") }) { ExpenseSheet(world.expensePlace(pod)!!, world.expenses(pod).first { it.now.amount == 4200L }) {} } }
    @Test fun settings() { on(false); demoShot("expenses-settings") {
        androidx.compose.foundation.layout.Column { sh.belfry.app.ui.expenses.ExpenseSettingRows(world.expensePlace(pod)!!, Expenses.Setting(true, "everyone", "eur"), {}, enabled = true) }
    } }
    private val conv = "n:" + Demo.lena.pubkey
    private fun privately() {
        runBlocking {
            session.setExpenses(conv, "everyone", "eur")
            session.addExpense(conv, Expenses.Draft(Expenses.Type.EXPENSE, "Paint for the shed", 3000, "eur", "2026-11-10", listOf(Expenses.Part(Demo.lena.pubkey, 3000)), Expenses.splitEqually(3000, listOf(session.me, Demo.lena.pubkey), Demo.lena.pubkey)!!, Expenses.Split.EQUAL))
        }
        repeat(20) { settle(); Thread.sleep(25) }
    }
    @Test fun conversation() { privately(); demoShot("expenses-conversation") { sh.belfry.app.ui.people.ConversationScreen(conv) } }
    @Test fun conversationSettings() { privately(); demoScreenShot("expenses-conversation-settings", act = { tap("expenses-settings") }) { ExpensesScreen(conv) } }
    @Test fun plus() { on(false); demoShot("expenses-plus") {
        androidx.compose.foundation.layout.Column { sh.belfry.app.ui.chat.PlusSheetContent(pod, true, sh.belfry.app.ui.chat.rememberComposerState(pod), {}, {}, {}, {}, {}) }
    } }
}
