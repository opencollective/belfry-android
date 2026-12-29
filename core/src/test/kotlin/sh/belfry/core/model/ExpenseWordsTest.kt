package sh.belfry.core.model

import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What is typed for an expense and how it reads (docs/expenses.md §1, §7). */
class ExpenseWordsTest {
    private val a = "a".repeat(64)
    private val b = "b".repeat(64)
    private val c = "c".repeat(64)

    @Test fun anAmountIsNeverGuessed() {
        for ((typed, n) in listOf("42" to 4200L, "42.5" to 4250L, "42,50" to 4250L, "1250" to 125000L, "1.250,00" to 125000L, "1,250.00" to 125000L, "1 250.00" to 125000L, "1’250.00" to 125000L, "0.01" to 1L, "12.345.678,9" to 1234567890L))
            assertEquals(n, ExpenseWords.readAmount(typed, "eur"), typed)
        for (typed in listOf("", "0", "0.00", "1.250", "1,250", "4.555", "-4", "4€", "abc", "1.250.00", "99999999999999", "1".repeat(60))) assertNull(ExpenseWords.readAmount(typed, "eur"), typed)
        assertEquals(1250, ExpenseWords.readAmount("1,250", "jpy"))
        assertNull(ExpenseWords.readAmount("12.5", "jpy"))
        assertEquals(1500, ExpenseWords.readAmount("1.5", "kwd"))
    }

    @Test fun moneyInTheReadersWay() {
        assertEquals("€42.50", ExpenseWords.money(4250, "eur", Locale.US))
        assertEquals("42,50", ExpenseWords.plain(4250, "eur", Locale.GERMANY))
        assertEquals("1250.00", ExpenseWords.plain(125000, "eur", Locale.US))
        assertEquals("125", ExpenseWords.plain(125, "jpy", Locale.US))
        assertEquals(listOf("€", "$", "CHF"), listOf("eur", "usd", "chf").map(ExpenseWords::sign))
        // every currency has words, also one this device's Java doesn't know
        for (u in Expenses.UNITS.keys) assertTrue(ExpenseWords.money(100, u, Locale.US).isNotBlank() && ExpenseWords.currencyName(u).isNotBlank(), u)
        assertEquals("eur", ExpenseWords.deviceCurrency(Locale("fr", "BE")))
        assertEquals("eur", ExpenseWords.deviceCurrency(Locale("en")))
    }

    @Test fun aTitlesOwnEmoji() {
        assertEquals("🍕" to "Pizza", ExpenseWords.leadEmoji("🍕 Pizza"))
        assertEquals("👩‍🍳" to "Cook", ExpenseWords.leadEmoji("👩‍🍳 Cook"))
        assertEquals("🇧🇪" to "Beer", ExpenseWords.leadEmoji("🇧🇪 Beer"))
        assertEquals("" to "3 beers", ExpenseWords.leadEmoji("3 beers"))
        assertEquals("" to "", ExpenseWords.leadEmoji(""))
    }

    private val form = ExpenseForm(Expenses.Type.EXPENSE, a, listOf(a, b, c), "2026-12-29", "Dinner", "10")

    @Test fun eachOnesPart() {
        assertEquals(1000, form.work("eur").shares!!.sumOf { it.amount })
        val parts = form.splitBy(Expenses.Split.PARTS, "eur").copy(weights = mapOf(b to 2))
        assertEquals(listOf(250L, 500L, 250L), parts.work("eur").shares!!.map { it.amount })
        // in amounts it starts from what each had; what isn't placed is said and stops it
        val amounts = parts.splitBy(Expenses.Split.AMOUNTS, "eur")
        assertTrue(amounts.work("eur").ok)
        val short = amounts.copy(amounts = amounts.amounts + (a to "1"))
        assertEquals(150, short.work("eur").left)
        assertTrue(!short.work("eur").ok)
        assertTrue(amounts.copy(amount = "7.50", amounts = amounts.amounts + (c to "")).work("eur").blank)
        assertNull(form.copy(amount = "0.01").work("eur").shares)
    }

    @Test fun whomIsAskedInALargePlace() {
        assertTrue(form.copy(people = listOf(a)).asks(large = true))
        assertTrue(!form.copy(people = listOf(a)).asks(large = false))
        assertTrue(form.copy(people = emptyList()).asks(large = false))
        val t = form.ofType(Expenses.Type.TRANSFER, ExpenseFaces(listOf(a, b), false))
        assertEquals(b, t.to)
        assertTrue(!t.asks(false) && t.copy(to = a).asks(false))
    }

    @Test fun whatWasTypedComesBackTheSameDay() {
        val kept = form.fields().toMap()
        val fresh = ExpenseForm(Expenses.Type.EXPENSE, a, listOf(a), "2026-12-29")
        assertEquals(form, fresh.restored(kept))
        assertEquals("", fresh.copy(date = "2026-12-30").restored(kept).amount)
    }
}
