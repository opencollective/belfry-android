package sh.belfry.app

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import org.junit.Test
import sh.belfry.app.ui.people.ConversationScreen
import sh.belfry.app.ui.people.MessageRequestsScreen
import sh.belfry.app.ui.people.MessagesScreen
import sh.belfry.app.ui.people.PrivacyScreen
import sh.belfry.core.dm.Outside
import sh.belfry.core.engine.OutsideService

/** Pictures of outside messages (Messages canvas v75 messages/outside-*), by hand: `-f shots='*OutsideShotsTest*'`. */
class OutsideShotsTest : DemoShots() {
    private val noor = OutsideService.NOOR
    private val kai = OutsideService.KAI

    private fun requests() {
        session.demoOutsideOn()
        session.demoOutside(noor, "Hi! I found your talk about the community fridge. Could I join the next workshop?", at = session.now() - 3_600)
        session.demoOutside(kai, "hello, is this the right address for the tool library?", at = session.now() - 7_200, nip04 = true)
    }

    private fun accepted() {
        requests()
        kotlinx.coroutines.runBlocking { session.outside.decide(noor, Outside.State.ACCEPTED) }
        kotlinx.coroutines.runBlocking { session.sendDm("x:$noor", "Of course! It's on Saturday at 10.") }
    }

    @Test fun requestsRow() { requests(); demoShot("outside-requests-row") { MessagesScreen() } }
    @Test fun requestsList() { requests(); demoShot("outside-requests") { MessageRequestsScreen() } }
    @Test fun requestOpen() { requests(); demoShot("outside-request-open") { ConversationScreen("x:$noor") } }
    @Test fun thread() { accepted(); demoShot("outside-thread") { ConversationScreen("x:$noor") } }
    @Test fun lockSheet() {
        accepted()
        demoScreenShot("outside-lock-sheet", act = { compose.onNodeWithTag("belfry-lock").performClick(); compose.waitForIdle() }) { ConversationScreen("x:$noor") }
    }
    @Test fun blockConfirm() {
        requests()
        demoScreenShot("outside-block-confirm", act = { compose.onNodeWithTag("outside-block").performClick(); compose.waitForIdle() }) { ConversationScreen("x:$noor") }
    }
    /** email/thread-lock-sheet: a channel's e-mail thread (Inbound e-mail v31). */
    @Test fun teamMailLockSheet() {
        val t = world.mailThreads(sh.belfry.core.engine.Demo.HELLO).list.first { it.subject == "Park cleaning on Saturday" }
        demoScreenShot("email-thread-lock-sheet", act = { compose.onNodeWithTag("belfry-lock").performClick(); compose.waitForIdle() }) {
            sh.belfry.app.ui.cards.MailThreadScreen(sh.belfry.core.engine.Demo.HELLO, t)
        }
    }
    /** messages/email-lock-sheet: a member's own e-mail thread in Messages. */
    @Test fun ownMailLockSheet() {
        val mail = sh.belfry.core.mail.MailThreads.mailThreadOf("permits@cityhall.example", "Street party permit")
        demoScreenShot("email-lock-sheet", act = { compose.onNodeWithTag("belfry-lock").performClick(); compose.waitForIdle() }) { ConversationScreen(mail) }
    }
    @Test fun privacy() { session.demoOutsideOn(); demoShot("outside-privacy") { PrivacyScreen() } }
}
