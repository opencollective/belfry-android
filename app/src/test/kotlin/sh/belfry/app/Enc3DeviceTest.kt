package sh.belfry.app

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.app.ui.people.EarlierWhere
import sh.belfry.app.ui.people.Enc3DeviceCards
import sh.belfry.app.ui.people.Enc3EarlierLine
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.enc.DeviceCard
import sh.belfry.core.enc.DeviceName
import sh.belfry.core.enc.Enc3DeviceState
import sh.belfry.core.enc.EncDeviceText

/** SPEC 19.85 (format 3, part 5): Share goes once per tap, Remove asks first, Ask once; on a made-up part-5 state. */
class Enc3DeviceTest : DemoShots() {
    /** ENC-112: no Share for a key nobody names. */
    @Test fun aDeviceNobodyNamesOffersRemoveOnly() {
        session.demoEnc3Device(Enc3DeviceState(on = true, listed = true, cards = listOf(card.copy(name = sh.belfry.core.engine.MyDeviceText.CANT_NAME, known = false))))
        show { Enc3DeviceCards() }
        waitForText(sh.belfry.core.enc.EncDeviceText.CARD_UNKNOWN)
        compose.onNodeWithTag("enc3-remove").assertExists()
        assertEquals(0, compose.onAllNodesWithTag("enc3-share").fetchSemanticsNodes().size)
    }

    private val card = DeviceCard("3".repeat(64), DemoShots.NOW - 600, name = "Chrome on Android")
    private val base = Enc3DeviceState(on = true, listed = true, older = listOf(DeviceName("1".repeat(64), "Safari on iPhone")))

    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent { BelfryTheme { InDemo(content) } }
        compose.waitForIdle()
    }

    private fun waitForText(text: String) =
        compose.waitUntil(10_000) { compose.mainClock.advanceTimeBy(100); compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    @Test fun shareGoesOncePerTap() {
        session.demoEnc3Device(base.copy(cards = listOf(card)))
        show { Enc3DeviceCards() }
        compose.onNodeWithText(EncDeviceText.CARD_TEXT).assertIsDisplayed()
        compose.onNodeWithTag("enc3-share").performClick()
        compose.onNodeWithTag("enc3-share").performClick() // disabled while it works
        compose.onNodeWithTag("enc3-remove").performClick() // so is Remove
        compose.waitUntil(10_000) { compose.mainClock.advanceTimeBy(100); compose.onAllNodesWithTag("enc3-card").fetchSemanticsNodes().isEmpty() }
        assertEquals("ENC-120: nothing more to OK", 0, compose.onAllNodesWithTag("enc3-notice").fetchSemanticsNodes().size)
        assertEquals(1, session.demoShares)
        assertEquals(0, session.demoRemovals)
        assertTrue(compose.onAllNodesWithTag("enc3-card").fetchSemanticsNodes().isEmpty())
    }

    /** ENC-120: said on the same card, and tried again there. */
    @Test fun aFailedShareIsTriedAgainOnTheCard() {
        session.demoEnc3Device(base.copy(cards = listOf(card)))
        session.demoShareFails = IllegalStateException("no connection")
        show { Enc3DeviceCards() }
        compose.onNodeWithTag("enc3-share").performClick()
        waitForText(EncDeviceText.SHARE_FAILED)
        waitForText(EncDeviceText.TRY_AGAIN)
        session.demoShareFails = null
        compose.onNodeWithTag("enc3-share").performClick()
        compose.waitUntil(10_000) { compose.mainClock.advanceTimeBy(100); compose.onAllNodesWithTag("enc3-card").fetchSemanticsNodes().isEmpty() }
        assertEquals(2, session.demoShares)
    }

    @Test fun removeAsksFirst() {
        session.demoEnc3Device(base.copy(cards = listOf(card)))
        show { Enc3DeviceCards() }
        compose.onNodeWithTag("enc3-remove").performClick()
        waitForText(EncDeviceText.removeTitle("Chrome on Android"))
        compose.onNodeWithText(EncDeviceText.REMOVE_TEXT).assertIsDisplayed()
        assertEquals("nothing removed before the person confirms", 0, session.demoRemovals)
        compose.onNodeWithTag("enc3-remove-confirm").performClick()
        waitForText(EncDeviceText.removed("Chrome on Android"))
        assertEquals(1, session.demoRemovals)
    }

    @Test fun askGoesOncePerTap() {
        session.demoEnc3Device(base.copy(demoMissing = 2))
        show { Enc3EarlierLine(EarlierWhere.LIST) }
        compose.onNodeWithText(EncDeviceText.EARLIER_TITLE).assertIsDisplayed()
        compose.onNodeWithText("Safari on iPhone can share them with this one.").assertIsDisplayed()
        compose.onNodeWithTag("enc3-ask").performClick()
        // a second tap: on the busy button, or on nothing once the line says Asked
        compose.onAllNodesWithTag("enc3-ask").fetchSemanticsNodes().takeIf { it.isNotEmpty() }?.let { compose.onNodeWithTag("enc3-ask").performClick() }
        compose.waitUntil(10_000) { session.enc3Device.value.askedAt != null }
        assertEquals(1, session.demoAsks)
    }

    @Test fun askedThenWaiting() {
        session.demoEnc3Device(base.copy(demoMissing = 2, askedAt = DemoShots.NOW - 60))
        show { Enc3EarlierLine(EarlierWhere.LIST) }
        compose.onNodeWithText(EncDeviceText.ASKED_TITLE).assertIsDisplayed()
        compose.onNodeWithText(EncDeviceText.askedText(listOf("Safari on iPhone"))).assertIsDisplayed()
        assertTrue(compose.onAllNodesWithTag("enc3-ask").fetchSemanticsNodes().isEmpty())
    }

    @Test fun nothingOnAFormatOneBelfry() {
        session.demoEnc3Device(base.copy(on = false, demoMissing = 2, cards = listOf(card), fork = true))
        show { androidx.compose.foundation.layout.Column { Enc3DeviceCards(); Enc3EarlierLine(EarlierWhere.LIST) } }
        assertTrue(compose.onAllNodesWithTag("enc3-card").fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithTag("enc3-fork").fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithTag("enc3-earlier").fetchSemanticsNodes().isEmpty())
    }
}
