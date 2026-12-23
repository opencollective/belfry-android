package sh.belfry.app

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import kotlinx.coroutines.runBlocking
import org.junit.Test
import sh.belfry.app.ui.cards.CreateMeetingScreen
import sh.belfry.app.ui.info.ChannelPlaceScreen
import sh.belfry.app.ui.info.FilesScreen
import sh.belfry.app.ui.nav.ChannelPlaceKey
import sh.belfry.app.ui.people.MessagesScreen
import sh.belfry.app.ui.places.GroupsPlace
import sh.belfry.core.engine.Demo
import sh.belfry.core.engine.NewAttachment
import sh.belfry.core.model.AppGroup

/** The pictures of Xavier's answers of 22 December 2026: UI-104, EV-98, CH-127, CH-128, CH-129. */
class Answers22ListsShotsTest : DemoShots() {
    private fun until(ok: () -> Boolean) { repeat(400) { settle(); if (ok()) return; Thread.sleep(25) }; error("timed out") }
    private fun png(color: Int): ByteArray = java.io.ByteArrayOutputStream().also {
        android.graphics.Bitmap.createBitmap(90, 120, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(color) }.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
    }.toByteArray()

    @Test fun messages() { demoShot("answers-messages") { MessagesScreen() } }
    @Test fun groups() { demoShot("answers-groups") { GroupsPlace(onMenu = {}) } }

    @Test fun meetingWithACall() {
        demoShot("answers-meeting-call", act = {
            compose.onNodeWithTag("meet-video").performScrollTo().performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("create-submit").performScrollTo()
        }) { CreateMeetingScreen(Demo.GARDEN) }
    }

    @Test fun files() {
        started()
        runBlocking { session.postMessage(Demo.GARDEN, "The beds this morning", files = listOf(0xFF6B8F71, 0xFFC98B3A, 0xFF3B5BA5, 0xFFA35A2A).mapIndexed { i, c -> NewAttachment("bed$i.png", "image/png", png(c.toInt())) }) }
        until { world.files(Demo.GARDEN).size >= 4 }
        demoShot("answers-files") { FilesScreen(Demo.GARDEN) }
    }

    @Test fun mailOn() {
        demoShot("answers-mail-on", act = { compose.onNodeWithTag("settings-reachable").performScrollTo() }) { ChannelPlaceScreen(Demo.GARDEN, ChannelPlaceKey.SETTINGS) }
    }

    @Test fun mailOff() {
        demoShot("answers-mail-off", act = {
            compose.onNodeWithTag("settings-reachable").performScrollTo().performClick()
            compose.waitForIdle()
        }) { ChannelPlaceScreen(Demo.GARDEN, ChannelPlaceKey.SETTINGS) }
    }

    @Test fun applicationGroup() {
        val id = "pod-apply-abcd1234"
        session.demoAppGroups(mapOf(id to AppGroup(AppGroup.Kind.THREAD, "solstice", "solstice-dinner", "Solstice dinner", applicant = Demo.lena.pubkey, person = "Lena")))
        settle()
        demoShot("answers-appgroup") { sh.belfry.app.ui.cards.ChannelBars(id) }
    }

    /** Where the message box would be in an application's group: this app only reads there for now. */
    @Test fun applicationGroupFoot() = demoShot("apply-answer-on-web") { sh.belfry.app.ui.cards.AnswerOnWebBar("pod-apply-abcd1234") }
}
