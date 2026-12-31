package sh.belfry.app

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.cards.EventScreen
import sh.belfry.app.ui.cards.GiftLinksSheet
import sh.belfry.app.ui.cards.OrderContent
import sh.belfry.app.ui.nav.LocalStatus
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo
import sh.belfry.core.engine.Status
import sh.belfry.core.model.GiftLink
import sh.belfry.core.model.GiftText
import sh.belfry.core.model.eventPeople

/** "Tickets for others" (EV-120; board events/ev120-paid). */
class GiftLinksTest : DemoShots() {
    private val swap get() = world.calendar.first { it.d == Demo.SWAP_D }
    private fun link(n: Int, used: Boolean = false) = GiftLink("CODE$n", "Day pass", "https://example.org/tickets?invite=CODE$n", used, if (used) NOW - 86400 else null)
    private fun has(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private fun shows(text: String) = compose.onAllNodesWithText(text, substring = true, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    private val clipboard get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getSystemService(android.content.ClipboardManager::class.java)
    private fun sheet(online: Boolean = true) = compose.setContent {
        BelfryTheme { InDemo { CompositionLocalProvider(LocalStatus provides Status(online = online, localOnly = true)) { GiftLinksSheet(swap, {}, {}) } } }
    }

    @Test fun shotLinks() {
        session.events.demoGifts = { listOf(link(1, used = true), link(2), link(3)) }
        demoScreenShot("gift-links") { GiftLinksSheet(swap, {}, {}) }
        assertTrue(shows("2 of 3 links left to give away") && shows("Used on 9 November"))
        assertFalse("a used one can't be handed on", has("gift-copy-1") || has("gift-share-1"))
        assertFalse("a link never stands on the screen", shows("CODE"))
    }

    @Test fun aCopiedLinkIsMarkedSensitive() {
        session.events.demoGifts = { listOf(link(1)) }
        sheet()
        compose.onNodeWithTag("gift-copy-1").performClick()
        compose.waitUntil(5_000) { clipboard.primaryClip?.getItemAt(0)?.text?.toString() == link(1).url }
        assertTrue(clipboard.primaryClipDescription!!.extras.getBoolean("android.content.extra.IS_SENSITIVE"))
    }

    /** Used by somebody while I look at it: Copy hands nothing out and the row says so. */
    @Test fun aLinkUsedWhileTheScreenIsOpen() {
        var used = false
        session.events.demoGifts = { listOf(link(1, used)) }
        sheet()
        assertTrue(has("gift-copy-1"))
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("x", "before"))
        used = true
        compose.onNodeWithTag("gift-copy-1").performClick()
        compose.waitUntil(5_000) { !has("gift-copy-1") }
        assertTrue(shows("Used on") && shows(GiftText.ALL_USED))
        assertEquals("before", clipboard.primaryClip!!.getItemAt(0).text.toString())
    }

    @Test fun offlineSaysWhenTheyShow() {
        session.events.demoGifts = { null }
        sheet(online = false)
        assertTrue(shows(GiftText.OFFLINE))
        assertFalse(shows("to give away") || shows(GiftText.ALL_USED))
    }

    @Test fun onlyTheBuyerSeesThem() {
        session.events.demoGifts = { emptyList() }
        compose.setContent { BelfryTheme { InDemo { EventScreen(swap.coord) } } }
        compose.onNodeWithTag("event-more").performClick()
        compose.waitUntil(5_000) { has("event-menu") }
        assertFalse(has("event-gifts") || has("event-menu-gifts"))
    }

    @Test fun shotOnTheEvent() {
        session.events.demoGifts = { listOf(link(1), link(2)) }
        demoShot("gift-event") { EventScreen(swap.coord) }
        assertTrue(has("event-gifts"))
        compose.onNodeWithTag("event-more").performClick()
        compose.waitUntil(5_000) { has("event-menu") }
        compose.onNodeWithTag("event-menu-gifts").performScrollTo().performClick()
        compose.waitUntil(5_000) { has("gift-links") }
    }

    @Test fun shotOrder() {
        val e = world.calendar.first { it.coord != swap.coord && session.me !in world.eventPeople(it).holders }
        demoShot("gift-order", act = { compose.onNodeWithTag("order-more").performClick(); compose.onNodeWithTag("order-more").performClick() }) { OrderContent(e, EventCodesTest.STAY, 12, false) }
        assertTrue(has("order-for-others"))
    }
}
