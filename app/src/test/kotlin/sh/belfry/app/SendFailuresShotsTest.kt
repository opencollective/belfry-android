package sh.belfry.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Test
import sh.belfry.app.ui.chat.ChannelScreen
import sh.belfry.app.ui.chat.SendStatusLine
import sh.belfry.app.ui.chat.SendWhyContent
import sh.belfry.app.ui.kit.SheetContent
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.engine.Demo
import sh.belfry.core.outbox.MailConfirm
import sh.belfry.core.outbox.SendFacts
import sh.belfry.core.outbox.SendProgress
import sh.belfry.core.outbox.SendWhat
import sh.belfry.core.outbox.SendWhy
import java.time.ZoneOffset

/**
 * UI-66 / UI-69 (Messages canvas v14: messages/send-*): pictures only. Run by hand:
 * `gh workflow run ci.yml --ref send-failures -f shots='*SendFailuresShotsTest*'`.
 */
class SendFailuresShotsTest : DemoShots() {
    private val wall0 = DemoShots.NOW * 1000

    /** messages/send-not-sent: "Not sent · Try again · Discard" under the message. */
    @Test fun notSent() { SendFailuresFixture.notSent(session); demoShot("send-not-sent") { ChannelScreen(Demo.GENERAL, onMenu = {}) } }

    /** messages/send-why-android: the Why sheet over the channel. */
    @Test fun whyAndroid() {
        SendFailuresFixture.notSent(session)
        demoScreenShot("send-why-android", act = {
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Try again", substring = true).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(hasTestTag("send-line-why") and hasText("Not sent"), useUnmergedTree = true).performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Copy details").fetchSemanticsNodes().isNotEmpty() }
        }) { ChannelScreen(Demo.GENERAL, onMenu = {}) }
    }

    /** messages/send-waiting-why: still sending, try 2, 6 of 30 seconds. */
    @Test fun waitingWhy() {
        val p = SendProgress(0, "waiting for the relay", tryAt = 52_000, trying = true, tries = 1, round = 1,
            firstWall = wall0, tryWall = wall0 + 112_000, firstSaid = "connection closed")
        val why = SendWhy.of(SendFacts(SendWhat.DM, failed = false, progress = p), 58_000, wall0 + 118_000, ZoneOffset.UTC, "x")
        demoShot("send-waiting-why") { SheetBody { SendWhyContent(why, null, {}, {}) } }
    }

    /** messages/send-email-waiting and send-email-failed: the line under an e-mail reply. */
    @Test fun emailLines() = demoShot("send-email-lines") {
        val c = Belfry.colors
        Column(Modifier.background(c.bg).fillMaxWidth().padding(16.dp)) {
            Text("Hi Lou, yes: 12 rakes and a box of gloves. Ana will bring them at 9.", fontSize = 15.sp, color = c.text)
            SendStatusLine(MailConfirm.words(MailConfirm.State.WAITING), false, {}, null, null, Modifier.padding(top = 4.dp, bottom = 16.dp), tag = "a")
            Text("Hi Lou, yes: 12 rakes and a box of gloves. Ana will bring them at 9.", fontSize = 15.sp, color = c.text)
            SendStatusLine(MailConfirm.words(MailConfirm.State.UNCONFIRMED), true, {}, {}, {}, Modifier.padding(top = 4.dp, bottom = 16.dp), tag = "b")
            Text("Hi Lou, yes: 12 rakes and a box of gloves. Ana will bring them at 9.", fontSize = 15.sp, color = c.text)
            SendStatusLine("Not delivered", true, {}, null, {}, Modifier.padding(top = 4.dp), tag = "c")
        }
    }

    /** messages/send-email-why: the belfry did not confirm; Discard warns that it may have gone out. */
    @Test fun emailWhy() {
        val sent = DemoShots.NOW - 180
        val why = SendWhy.email(sent, 1, "Lou", confirmed = false, deliveryFailed = null, nowS = DemoShots.NOW, zone = ZoneOffset.UTC, app = "x")
        demoShot("send-email-why") { SheetBody { SendWhyContent(why, {}, {}, {}) } }
    }

    @androidx.compose.runtime.Composable
    private fun SheetBody(content: @androidx.compose.runtime.Composable () -> Unit) {
        Column(Modifier.background(Belfry.colors.bg).fillMaxWidth().padding(top = 16.dp)) { SheetContent { content() } }
    }
}
