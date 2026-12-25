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
}
