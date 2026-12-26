package sh.belfry.app

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.cards.CreateEventScreen
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.model.eventByKey
import sh.belfry.core.model.tickets
import sh.belfry.core.nostr.EventTemplate

/** The event form, opened on an event and saved: what it has no field for stays, and nothing is added that nobody chose. */
class EditEventTest : DemoShots() {
    @Test
    fun aNewTitleIsAllThatChanges() {
        val old = world.calendar.first { it.isNew && !it.allDay && session.me in it.hosts }
        // as another app left it: no end, its own time zone, a parent, a second link, something new
        val tags = old.ev.tags.filter { it[0] !in setOf("end", "end_tzid", "start_tzid", "client") } +
            listOf(listOf("start_tzid", "America/New_York"), listOf("a", "31923:${old.creator}:parent", "", "parent"), listOf("r", "https://doc.example/b"), listOf("future", "x", "y"), listOf("notify", "1"))
        session.demoAddEvents(listOf(sh.belfry.core.engine.Demo.me().signNow(EventTemplate(old.ev.kind, old.ev.content, tags, session.now()))))
        compose.setContent { BelfryTheme { InDemo { CreateEventScreen(old.groupId, edit = old.coord) } } }
        compose.waitForIdle()
        compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("event-title"))).performTextReplacement("Another title")
        compose.onNodeWithTag("create-submit").performScrollTo().performClick()
        compose.waitUntil(10_000) { nav.went.contains("<back>") }
        settle()
        val now = world.eventByKey(old.coord)!!
        assertEquals("Another title", now.title)
        assertEquals(tags.filter { it[0] !in setOf("notify", "title") }.toSet(), now.ev.tags.filter { it[0] !in setOf("client", "title") }.toSet())
        assertTrue("the words as they were", now.ev.content == old.ev.content)
    }

    /** A ticket of another app, renamed here: its prices, what it needs and what this app has never heard of are all still on it. */
    @Test
    fun aRenamedTicketKeepsItsPricesAndWhatItNeeds() {
        val e = world.calendar.first { it.isNew && !it.allDay && session.me in it.hosts }
        val tags = listOf(
            listOf("d", "${e.d}:other1"), listOf("a", e.coord, "wss://main.example"), listOf("h", e.groupId), listOf("title", "Day pass"), listOf("t", "ticket"), listOf("position", "9"),
            listOf("price", "20", "EUR"), listOf("price_at", "15", "EUR", "", "1799000000"), listOf("price_at", "25", "EUR", "1799000000", ""), listOf("vat", "21", "included"),
            listOf("requires", "31923:${e.creator}:village", "village:three", "3"), listOf("future", "x", "y"), listOf("notify", "1"),
        )
        session.demoAddEvents(listOf(sh.belfry.core.engine.Demo.me().signNow(EventTemplate(30402, "", tags, session.now()))))
        compose.setContent { BelfryTheme { InDemo { sh.belfry.app.ui.cards.TicketsSheet(world.eventByKey(e.coord)!!) {} } } }
        compose.waitForIdle()
        compose.onNode(androidx.compose.ui.test.hasContentDescription("Edit Day pass")).performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("ticket-name"))).performTextReplacement("Day ticket")
        compose.onNodeWithTag("ticket-save").performScrollTo().performClick()
        fun now() = world.tickets(world.eventByKey(e.coord)!!).first { it.id == "other1" }
        compose.waitUntil(10_000) { settle(); now().title == "Day ticket" }
        val want = tags.filter { it[0] != "notify" }.map { if (it[0] == "title") listOf("title", "Day ticket") else it }
        assertEquals(want, now().ev!!.tags.filter { it[0] != "client" })
    }
}
