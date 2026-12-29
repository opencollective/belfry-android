package sh.belfry.core.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import sh.belfry.core.model.Actions
import sh.belfry.core.model.Expenses
import sh.belfry.core.model.FeedItem
import sh.belfry.core.model.expenseNotBySteward
import sh.belfry.core.model.groupMeta
import sh.belfry.core.model.expensePart
import sh.belfry.core.model.mayAddExpense
import sh.belfry.core.model.mayChangeExpense
import sh.belfry.core.model.maySetExpenses
import sh.belfry.core.model.maySettleExpense
import sh.belfry.core.nostr.EventTemplate
import sh.belfry.core.nostr.LocalSigner
import sh.belfry.core.store.MemoryStore
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Expenses of a channel or group in the app (docs/expenses.md): the setting, adding, changing, removing, who may. */
class ExpensesHereTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sessions = ArrayList<Session>()
    private var now = 1_800_000_000L
    private val pod = Demo.POD_OPEN

    @AfterTest
    fun tearDown() { sessions.forEach { it.stop() }; scope.cancel() }

    private fun demo(local: Boolean = true): Session = runBlocking {
        val me = Demo.me()
        val store = MemoryStore()
        Demo.seed(store, now, me)
        Session(Demo.community(me.pubkey), store, me, OkHttpClient(), scope, local, { now }, null, ZoneOffset.UTC).also { sessions.add(it); if (!local) it.formatKnownForTests().setOnline(false) }
    }

    private suspend fun waitFor(why: String, what: () -> Boolean) { var n = 0; while (!what()) { check(n++ < 200) { why }; delay(25) } }
    private suspend fun out(s: Session) { s.flush(); s.settle() }
    private fun dinner(s: Session, amount: Long = 4000) = listOf(s.me, Demo.ines.pubkey, Demo.lena.pubkey, Demo.maya.pubkey).let {
        Expenses.Draft(Expenses.Type.EXPENSE, "Dinner", amount, "eur", "2027-01-15", listOf(Expenses.Part(s.me, amount)), Expenses.splitEqually(amount, it, s.me)!!, Expenses.Split.EQUAL)
    }

    @Test fun turnedOnAddedChangedAndRemoved() = runBlocking {
        val s = demo()
        fun w() = s.world.value
        fun g() = w().group(pod)!!
        assertNull(g().expenses)
        assertFalse(w().mayAddExpense(g()))
        assertTrue(w().maySetExpenses(g(), offered = true))
        assertFalse(w().maySetExpenses(g(), offered = false))
        s.setExpenses(pod, "everyone", "eur")
        waitFor("on") { g().expenses?.on == true }
        assertTrue(w().mayAddExpense(g()))
        out(s)

        s.addExpense(pod, dinner(s))
        waitFor("added") { w().expenses(pod).size == 1 }
        out(s)
        waitFor("out") { w().expenses(pod).single().let { !w().isPending(it.id) } }
        val x = w().expenses(pod).single()
        assertEquals("Dinner", x.now.title)
        assertEquals("you lent", w().expensePart(x.now).text.take(8))
        assertEquals(3000, Expenses.balances(w().expenses(pod))["eur"]!![s.me])
        assertTrue(w().feed(pod).any { (it as? FeedItem.Money)?.x?.id == x.id })

        // changed in the same second: dated after the version it changes, so that it counts
        s.changeExpense(pod, x, dinner(s, 6000))
        waitFor("changed") { w().expenses(pod).single().now.amount == 6000L }
        out(s)
        val y = w().expenses(pod).single()
        assertTrue(y.now.at > x.now.at)
        assertTrue(w().feed(pod).any { it is FeedItem.MoneyLine && it.was?.amount == 4000L })

        s.removeExpense(pod, y)
        waitFor("removed") { w().expenses(pod).single().now.removed }
        out(s)
        assertTrue(Expenses.balances(w().expenses(pod)).values.all { b -> b.values.all { it == 0L } })
        assertTrue(w().feed(pod).none { it is FeedItem.Money })
        s.restoreExpense(pod, w().expenses(pod).single())
        waitFor("back") { !w().expenses(pod).single().now.removed }
        out(s)
        s.commentExpense(pod, w().expenses(pod).single(), "Thanks!")
        waitFor("comment") { w().expenses(pod).single().comments.size == 1 }
        // none of it is a to-do or a message
        assertTrue(w().tasks(pod).none { it.title == "Dinner" })
    }

    @Test fun oneNotOutYetIsTakenBackWhole() = runBlocking {
        val s = demo(local = false) // (offline: nothing leaves)
        s.setExpenses(pod, "everyone", "eur")
        s.addExpense(pod, dinner(s))
        val x = s.world.value.expenses(pod).single()
        assertTrue(s.world.value.isPending(x.id))
        assertTrue(runCatching { s.changeExpense(pod, x, dinner(s, 6000)) }.exceptionOrNull() is ActionException)
        s.removeExpense(pod, x)
        waitFor("gone") { s.world.value.expenses(pod).isEmpty() }
    }

    @Test fun everyMetadataWriteKeepsTheSetting() = runBlocking {
        val s = demo()
        s.setExpenses(pod, "stewards", "chf")
        waitFor("on") { s.world.value.group(pod)!!.expenses?.on == true }
        val g = s.world.value.group(pod)!!
        fun tag(d: sh.belfry.core.model.Draft) = d.tags.filter { it[0] == "expenses" }
        assertEquals(listOf(listOf("expenses", "stewards", "chf")), tag(Actions.groupMeta(g, about = "new")))
        assertEquals(listOf(listOf("expenses", "off", "chf")), tag(Actions.groupMeta(g, expenses = listOf("expenses", "off", "chf"))))
        // an older app's 9002 without the tag changes nothing
        now += 60
        s.demoAddEvents(listOf(Demo.relay.signNow(EventTemplate(9002, "", listOf(listOf("h", pod), listOf("name", "Reading circle"), listOf("open")), now))))
        assertEquals("chf", s.world.value.group(pod)!!.expenses?.unit)
    }

    /** Only stewards add: what a member adds counts, marked; their own repayment is not. */
    @Test fun aMembersIsMarkedWhereOnlyStewardsAdd() = runBlocking {
        val s = demo()
        s.setExpenses(pod, "stewards", "eur")
        waitFor("on") { s.world.value.group(pod)!!.expenses?.on == true }
        now += 60
        val lena = Demo.lena as LocalSigner
        fun add(d: Expenses.Draft) = lena.signNow(EventTemplate(Expenses.RECORD, d.title, listOf(listOf("h", pod)) + Expenses.versionTags(d), now))
        val theirs = dinner(s).copy(title = "Lena's", payers = listOf(Expenses.Part(lena.pubkey, 4000)))
        val back = Expenses.Draft(Expenses.Type.TRANSFER, "Back", 500, "eur", "2027-01-15", listOf(Expenses.Part(lena.pubkey, 500)), listOf(Expenses.Part(s.me, 500)), Expenses.Split.AMOUNTS)
        s.demoAddEvents(listOf(add(theirs), add(back)))
        val w = s.world.value
        val g = w.group(pod)!!
        val (a, b) = w.expenses(pod).partition { it.now.title == "Lena's" }
        assertTrue(w.expenseNotBySteward(g, a.single()))
        assertFalse(w.expenseNotBySteward(g, b.single()))
        assertTrue(w.mayChangeExpense(g, a.single()))
        assertTrue(w.maySettleExpense(g, Expenses.Payment(lena.pubkey, s.me, 1)))
    }
}
