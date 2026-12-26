package sh.belfry.app

import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import org.junit.Test
import org.robolectric.annotation.Config
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.people.ConversationScreen
import sh.belfry.app.ui.people.Enc3OnlyDeviceDialog
import sh.belfry.app.ui.people.MessagesScreen
import sh.belfry.app.ui.people.RemovedDeviceScreen
import sh.belfry.core.enc.DeviceCard
import sh.belfry.core.enc.DeviceName
import sh.belfry.core.enc.Enc3DeviceState
import sh.belfry.core.enc.RemovedHere
import sh.belfry.core.engine.Demo

/**
 * SPEC 19.85 (format 3, part 5; Encrypted canvas encrypted/new-*, transition, card*, laptop-card, removed-device,
 * signout-only, lost-all*, edge-two-lists, first-screen): pictures only, from a made-up part-5 state
 * (the demo stays format 1). Run by hand: `gh workflow run ci.yml --ref <branch> -f shots='*Enc3DeviceShotsTest*'`.
 */
class Enc3DeviceShotsTest : DemoShots() {
    private val conv get() = "n:" + Demo.maya.pubkey
    private val iphone = DeviceName("1".repeat(64), "Safari on iPhone")
    private val mac = DeviceName("2".repeat(64), "Safari on Mac")
    private val android = DeviceCard("3".repeat(64), DemoShots.NOW - 50 * 60, name = "Chrome on Android")
    private val base = Enc3DeviceState(on = true, listed = true, older = listOf(iphone, mac))

    private fun state(st: Enc3DeviceState) = session.demoEnc3Device(st)

    /** A conversation as format 3 draws it (part 4's view installed: no version-1 lines), scrolled to its top. */
    private fun threadShot(name: String) {
        session.demoEncConvs = setOf(conv)
        Enc3Fixture.install(session, mapOf(conv to DemoShots.NOW - 30 * 86_400))
        demoShot(name, act = { compose.onNode(hasScrollToNodeAction()).performScrollToIndex(0) }) { ConversationScreen(conv) }
    }

    private fun bottomOfMessages(tag: String = "enc3-earlier") {
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag(tag))
    }

    @Test fun newList() {
        state(base.copy(demoMissing = 4))
        demoShot("enc3-new-list", act = { bottomOfMessages() }) { MessagesScreen() }
    }

    @Test fun newThread() {
        state(base.copy(demoMissing = 4))
        threadShot("enc3-new-thread")
    }

    @Test fun newAsked() {
        state(base.copy(demoMissing = 4, askedAt = DemoShots.NOW - 60))
        threadShot("enc3-new-asked")
    }

    @Test fun newArrived() {
        state(base.copy(sharedBy = iphone))
        threadShot("enc3-new-arrived")
    }

    @Test fun transition() {
        state(base.copy(older = listOf(iphone), demoV1Missing = 3, since3 = DemoShots.NOW - 86_400))
        threadShot("enc3-transition")
    }

    @Test fun lostAll() {
        state(base.copy(older = emptyList(), demoMissing = 4)); session.demoEncConvs = setOf(conv)
        demoShot("enc3-lost-all", act = { bottomOfMessages("enc3-lost") }) { MessagesScreen() }
    }

    @Test fun lostAllThread() {
        state(base.copy(older = emptyList(), demoMissing = 4))
        threadShot("enc3-lost-all-thread")
    }

    @Test fun card() {
        state(base.copy(cards = listOf(android)))
        demoShot("enc3-card") { MessagesScreen() }
    }

    /** ENC-112: a key neither my sessions nor my website sign-ins name: Remove only. */
    @Test fun cardUnknown() {
        state(base.copy(cards = listOf(android.copy(name = sh.belfry.core.engine.MyDeviceText.CANT_NAME, known = false))))
        demoShot("enc3-card-unknown") { MessagesScreen() }
    }

    @Test fun cardSharing() {
        state(base.copy(cards = listOf(android)))
        demoShot("enc3-card-sharing", act = { compose.onNodeWithTag("enc3-share").performClick() }) { MessagesScreen() }
    }

    @Test fun cardRemove() {
        state(base.copy(cards = listOf(android)))
        demoScreenShot("enc3-card-remove", act = { compose.onNodeWithTag("enc3-remove").performClick() }) { MessagesScreen() }
    }

    @Test fun cardShared() {
        state(base.copy(notices = listOf("Earlier messages shared with Chrome on Android")))
        demoShot("enc3-card-shared") { MessagesScreen() }
    }

    @Test fun cardRemoved() {
        state(base.copy(notices = listOf("Chrome on Android was removed.")))
        demoShot("enc3-card-removed") { MessagesScreen() }
    }

    @Test fun cardAnswered() {
        state(base.copy(notices = listOf("Safari on Mac shared earlier messages with Chrome on Android")))
        demoShot("enc3-card-answered") { MessagesScreen() }
    }

    @Config(qualifiers = "w1280dp-h800dp-land-240dpi")
    @Test fun laptopCard() {
        state(base.copy(cards = listOf(android)))
        demoShot("enc3-laptop-card") { MessagesScreen() }
    }

    @Test fun twoLists() {
        state(base.copy(fork = true))
        demoShot("enc3-edge-two-lists") { MessagesScreen() }
    }

    @Test fun strangeEntry() {
        state(base.copy(strange = true))
        demoShot("enc3-edge-strange") { MessagesScreen() }
    }

    @Test fun removedDevice() = demoShot("enc3-removed-device") {
        RemovedDeviceScreen(RemovedHere(DemoShots.NOW - 120, "Safari on iPhone"), DemoShots.NOW, LocalWorld.current.ctx.zone) {}
    }

    private val closedAccount = sh.belfry.core.engine.AccountRecord("a@riverside.example", "", "riverside.example", "a", community = "Riverside Commons", address = "ana@riverside.example", closed = "belfry")

    @Test fun closedAccount() = demoShot("closed-account") {
        sh.belfry.app.ui.people.ClosedAccountScreen(closedAccount, emptyList(), { 0 }, { true }, {}, {}, {})
    }

    @Test fun closedAccountAppOffAndAnother() = demoShot("closed-account-app-off") {
        sh.belfry.app.ui.people.ClosedAccountScreen(closedAccount.copy(closed = "app_off"), listOf(closedAccount.copy(id = "b", community = "Hilltop", closed = "")), { 3 }, { true }, {}, {}, {})
    }

    /** Part 4's Who can read this with part 5's trash icon on my other devices and my agent (SPEC 19.85). */
    @Test fun whoCanReadTrash() {
        Enc3Fixture.install(session, mapOf(conv to DemoShots.NOW - 30 * 86_400), agent = Demo.lena.pubkey)
        demoScreenShot("enc3-who-trash") { sh.belfry.app.ui.people.WhoCanReadSheet(conv) {} }
    }

    @Test fun signoutOnly() = demoScreenShot("enc3-signout-only") { Enc3OnlyDeviceDialog(onAdd = {}, onAnyway = {}, onDismiss = {}) }
}
