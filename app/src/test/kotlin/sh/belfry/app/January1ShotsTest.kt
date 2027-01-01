package sh.belfry.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test
import sh.belfry.app.ui.cards.EventTabs
import sh.belfry.app.ui.chat.ChannelScreen
import sh.belfry.app.ui.panes.PanesScreen
import sh.belfry.app.ui.panes.PlaceChoices
import sh.belfry.app.ui.people.ProfileScreen
import sh.belfry.app.ui.shell.ShellState
import sh.belfry.app.ui.shell.ShellState.Place
import sh.belfry.core.enc.DeviceCard
import sh.belfry.core.enc.DeviceName
import sh.belfry.core.enc.Enc3DeviceState
import sh.belfry.core.engine.Demo
import sh.belfry.core.model.EventPage

/** What Xavier asked on 1 Jan 2027 (MSG-118, ENC-120, UI-137, UI-138, EV-128, EV-129). By hand: -f shots='*January1ShotsTest*'. */
class January1ShotsTest : TwoCommunities() {
    private fun screen(p: Place): @Composable () -> Unit { val shell = ShellState().also { it.place = p }; val c = PlaceChoices(null); return { InBoth { PanesScreen(shell, c) } } }
    private fun tap(tag: String) { compose.onNodeWithTag(tag).performClick(); compose.waitForIdle() }
    private fun type(tag: String, text: String) { compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(tag))).performTextInput(text); compose.waitForIdle() }

    @Test fun messages() = shot("jan1-messages") { screen(Place.MESSAGES)() }
    @Test fun profile() = shot("jan1-profile", act = {
        assertEquals(2, compose.onAllNodesWithTag("profile-community", useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.onAllNodesWithTag("profile-community", useUnmergedTree = true)[1].performScrollTo()
    }) { InBoth { ProfileScreen(Demo.lena.pubkey) } }
    @Test fun shareFailed() {
        session.demoEnc3Device(Enc3DeviceState(on = true, listed = true, older = listOf(DeviceName("1".repeat(64), "Safari on iPhone")), cards = listOf(DeviceCard("3".repeat(64), NOW - 600, name = "Chrome on Android"))))
        session.demoShareFails = IllegalStateException()
        demoShot("jan1-share-failed", act = { tap("enc3-share"); compose.waitUntil(10_000) { compose.onAllNodesWithTag("enc3-card-error", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() } }) { sh.belfry.app.ui.people.MessagesScreen() }
    }
    @Test fun fieldEmpty() = demoShot("jan1-field-empty") { ChannelScreen(Demo.GARDEN, onBack = {}) }
    @Test fun fieldWritten() = demoShot("jan1-field-written", act = { compose.onNodeWithTag("composer-field").performTextInput("The hose is back"); compose.waitForIdle() }) { ChannelScreen(Demo.GARDEN, onBack = {}) }
    @Test fun fieldLong() = demoShot("jan1-field-long", act = { compose.onNodeWithTag("composer-field").performTextInput("The hose is back in the shed, behind the door. Could whoever takes it next time write it here first? We looked for it for an hour."); compose.waitForIdle() }) { ChannelScreen(Demo.GARDEN, onBack = {}) }
    @Test fun plusMessage() = screenShot("jan1-plus-message", act = { tap("plus") }) { screen(Place.MESSAGES)() }
    @Test fun plusMessageWritten() = screenShot("jan1-plus-message-written", act = { tap("plus"); compose.onAllNodesWithTag("plus-pick")[0].performScrollTo().performClick(); compose.waitForIdle(); type("plus-text", "Are you there tonight?") }) { screen(Place.MESSAGES)() }
    @Test fun plusTodo() = screenShot("jan1-plus-todo", act = { tap("plus"); type("plus-text", "Order the seed potatoes") }) { screen(Place.HOME)() }
    @Test fun plusSpread() = screenShot("jan1-plus-spread", act = { tap("plus"); tap("plus-kind") }) { screen(Place.HOME)() }
    @Test fun eventAdd() = screenShot("jan1-event-add", act = { tap("plus") }) { screen(Place.CALENDAR)() }
    @Test fun eventByHand() = screenShot("jan1-event-new", act = { tap("plus"); tap("plus-by-hand"); type("plus-text", "Garden day") }) { screen(Place.CALENDAR)() }
    @Test fun eventTabs() = demoShot("jan1-event-tabs") {
        val e = world.calendar.first { it.d == Demo.REPAIR_D }
        val d = LocalDensity.current
        Column(Modifier.padding(vertical = 40.dp), verticalArrangement = Arrangement.spacedBy(30.dp)) {
            for ((going, asking, font) in listOf(Triple(0, 0, 1f), Triple(24, 0, 1f), Triple(1234, 12, 1f), Triple(24, 3, 1.3f), Triple(1234, 12, 2f)))
                CompositionLocalProvider(LocalDensity provides Density(d.density, font)) { EventTabs(e, going, asking, EventPage.Tab.PEOPLE) {} }
        }
    }
    @Test fun event() = demoShot("jan1-event") { sh.belfry.app.ui.cards.EventScreen(world.calendar.first { it.d == Demo.REPAIR_D }.coord) }
}
