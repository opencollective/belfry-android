package sh.belfry.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Test
import sh.belfry.core.nostr.withId
import sh.belfry.app.ui.chat.ChannelScreen
import sh.belfry.app.ui.chat.SendDetailsContent
import sh.belfry.app.ui.chat.SendMarkGlyph
import sh.belfry.app.ui.kit.SheetContent
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.engine.Demo
import sh.belfry.core.outbox.DetailsFacts
import sh.belfry.core.outbox.MarkFacts
import sh.belfry.core.outbox.Recipient
import sh.belfry.core.outbox.SendDetailsBuilder
import sh.belfry.core.outbox.SendMark
import sh.belfry.core.outbox.SendPlace

/**
 * Sending shown with ticks (MSG-80; Messages canvas messages/ticks-*): pictures only. Run by hand:
 * `gh workflow run ci.yml --ref <branch> -f shots='*TicksShotsTest*'`.
 */
class TicksShotsTest : DemoShots() {
    private val t0 = DemoShots.NOW
    private fun time(s: Long) = sh.belfry.core.outbox.SendWhy.clock(s * 1000, java.time.ZoneOffset.UTC)
    private fun secs(ms: Long) = sh.belfry.core.outbox.SendWhy.clock(ms, java.time.ZoneOffset.UTC, seconds = true)
    private val lina = Recipient("Lina Moreau")

    /** Every mark after a time (messages/ticks-android). */
    @Test fun marks() = demoShot("ticks-marks") {
        val c = Belfry.colors
        Column(Modifier.background(c.bg).fillMaxWidth().padding(16.dp)) {
            for (m in SendMark.entries) Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("10:42", fontSize = 11.sp, color = c.muted)
                Spacer(Modifier.width(4.dp))
                SendMarkGlyph(m, c.muted)
                Spacer(Modifier.width(16.dp))
                SendMarkGlyph(m, c.muted, big = true)
                Spacer(Modifier.width(16.dp))
                Text(m.name, fontSize = 13.sp, color = c.text)
            }
        }
    }

    /** A message that did not go: the red ! after its time in the channel. */
    @Test fun notSent() { SendFailuresFixture.notSent(session); demoShot("ticks-channel-not-sent") { ChannelScreen(Demo.GENERAL, onMenu = {}) } }

    /** messages/ticks-sheet-android: the details over the channel. */
    @Test fun sheetOverChannel() {
        SendFailuresFixture.notSent(session)
        demoScreenShot("ticks-sheet-android", act = {
            compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag("send-mark-" + SendFailuresFixture.ID), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(hasTestTag("send-mark-" + SendFailuresFixture.ID), useUnmergedTree = true).performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Copy details").fetchSemanticsNodes().isNotEmpty() }
        }) { ChannelScreen(Demo.GENERAL, onMenu = {}) }
    }

    @Test fun sheetFailed() = sheet("ticks-sheet-failed", DetailsFacts(
        MarkFacts(SendPlace.DM, failed = true, people = listOf(lina)), "Message to Lina Moreau", "Today", t0, error = "rate-limited: slow down",
        tries = 3, byYou = 1, lastTryWall = (t0 + 60) * 1000, connection = "Wi-Fi, good"))

    @Test fun sheetClock() = sheet("ticks-sheet-clock", DetailsFacts(
        MarkFacts(SendPlace.DM, waiting = true, people = listOf(lina)), "Message to Lina Moreau", "Today", t0, tries = 3, byYou = 1,
        online = false, offlineSince = t0, connection = "None since ${time(t0)}"))

    @Test fun sheetOne() = sheet("ticks-sheet-one", DetailsFacts(MarkFacts(SendPlace.DM, people = listOf(lina)), "Message to Lina Moreau", "Today", t0, t0))

    @Test fun sheetGroup() = sheet("ticks-sheet-group", DetailsFacts(
        MarkFacts(SendPlace.GROUP, people = listOf(Recipient("Ben Okafor", t0, t0 + 360), Recipient("Ana Silva", t0), Recipient("Lina Moreau"))),
        "Message to Ladder crew", "Today", t0, t0))

    @Test fun sheetLarge() = sheet("ticks-sheet-large", DetailsFacts(MarkFacts(SendPlace.CHANNEL, large = true), "Message in #town-hall", "Today", t0, t0))

    @Test fun sheetEmailFailed() = sheet("ticks-sheet-email-failed", DetailsFacts(
        MarkFacts(SendPlace.EMAIL, failed = true, people = listOf(Recipient("Lou", failed = true))), "E-mail to Lou (lou@parkfriends.example)", "Today", t0, t0,
        mailStatus = SendDetailsBuilder.REPORT_FAILED, mailWords = "552 mailbox full", mailAt = t0 + 60, tries = 2, byYou = 1, retryable = false))

    @Test fun sheetEmailSeveral() = sheet("ticks-sheet-email-several", DetailsFacts(
        MarkFacts(SendPlace.EMAIL, people = listOf(Recipient("Lou", t0, t0 + 1020), Recipient("office@parkfriends.example", t0))),
        "E-mail to Lou and the park office", "Today", t0, t0, mailStatus = SendDetailsBuilder.REPORT_DELIVERED, mailAt = t0))

    /** messages/ticks-setting: Me › Privacy › Read receipts, next to Typing. */
    @Test fun setting() = demoShot("ticks-setting") { sh.belfry.app.ui.people.PrivacyScreen() }

    /** messages/ticks-sheet-channel-a: "Read by 3 of …" from the members' 38576 in the demo, a row per person. */
    @Test fun channelReadBy() {
        val m = myMessage("Who has the key to the shed?")
        val others = world.group(Demo.GENERAL)!!.members.filter { it != session.me }.take(7)
        val receipts = others.mapIndexed { i, pk ->
            val read = if (i < 3) m.at + 60L * (i + 1) else 0L
            sh.belfry.core.nostr.Event("", pk, m.at + 30 + i, 38576, listOf(listOf("d", Demo.GENERAL), listOf("h", Demo.GENERAL),
                listOf("delivered", if (i < 6) (m.at + i).toString() else "1"), listOf("read", read.toString())), "").withId()
        }
        session.demoAddEvents(receipts)
        demoScreenShot("ticks-sheet-channel-a", act = {
            compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag("send-mark-" + m.id), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(hasTestTag("send-mark-" + m.id), useUnmergedTree = true).performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithText("People", substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        }) { ChannelScreen(Demo.GENERAL, onMenu = {}) }
    }

    /** messages/ticks-sheet-receipts-off: my read receipts off, two grey; the Read step says why. */
    @Test fun sheetReceiptsOff() = sheet("ticks-sheet-receipts-off", DetailsFacts(
        MarkFacts(SendPlace.DM, people = listOf(lina.copy(deliveredAt = t0 + 60, readAt = t0 + 120)), receiptsOn = false), "Message to Lina Moreau", "Today", t0 + 60, t0 + 60))

    /** messages/ticks-setting, off. */
    @Test fun settingOff() {
        kotlinx.coroutines.runBlocking { session.setReadReceipts(false) }
        demoShot("ticks-setting-off") { sh.belfry.app.ui.people.PrivacyScreen() }
    }

    /** messages/ticks-sheet-read: 1:1, both ticks blue, every step with its time. */
    @Test fun sheetRead() = sheet("ticks-sheet-read", DetailsFacts(
        MarkFacts(SendPlace.DM, people = listOf(lina.copy(deliveredAt = t0, readAt = t0 + 240, writes = true))), "Message to Lina Moreau", "Today", t0, t0))

    /** messages/ticks-sheet-email: Opened, with the line about mail programs. */
    @Test fun sheetEmail() = sheet("ticks-sheet-email", DetailsFacts(
        MarkFacts(SendPlace.EMAIL, people = listOf(Recipient("Lou", t0, t0 + 1020))), "E-mail to Lou (lou@parkfriends.example)", "Today", t0, t0,
        mailStatus = SendDetailsBuilder.REPORT_DELIVERED, mailAt = t0))

    /** The belfry has not confirmed yet: one tick, Try again and Discard (receipts.md §4). */
    @Test fun sheetEmailUnconfirmed() = sheet("ticks-sheet-email-unconfirmed", DetailsFacts(
        MarkFacts(SendPlace.EMAIL, people = listOf(Recipient("Lou"))), "E-mail to Lou (lou@parkfriends.example)", "Today", t0, t0,
        unconfirmed = true, tries = 1, connection = "Wi-Fi, good"))

    private fun sheet(name: String, f: DetailsFacts) {
        val d = SendDetailsBuilder.of(f, ::time, ::secs)
        demoShot(name) {
            Column(Modifier.background(Belfry.colors.bg).fillMaxWidth().padding(top = 16.dp)) {
                SheetContent { SendDetailsContent(d, {}, {}, { "details" }, {}) }
            }
        }
    }

}
