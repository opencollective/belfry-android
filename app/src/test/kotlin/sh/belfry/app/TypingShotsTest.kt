package sh.belfry.app

import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import sh.belfry.app.ui.chat.ChannelScreen
import sh.belfry.app.ui.chat.TypingRow
import sh.belfry.app.ui.kit.Face
import sh.belfry.app.ui.people.ConversationScreen
import sh.belfry.app.ui.people.MessagesScreen
import sh.belfry.app.ui.people.PrivacyScreen
import sh.belfry.app.ui.people.TypingSetting
import sh.belfry.core.engine.Demo
import sh.belfry.core.typing.TypingPlace

/** boards messages/writing-* (was canvas v110 messages/typing-*; docs/typing.md). Dots still: the system's animations are off here. */
class TypingShotsTest : DemoShots() {
    private val conv get() = "n:" + Demo.lena.pubkey

    @Before fun stillDots() {
        val c = ApplicationProvider.getApplicationContext<android.content.Context>()
        Settings.Global.putFloat(c.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    private fun face(n: Int, name: String) = Face(n.toString().repeat(64).take(64), name)

    /** One, two, several, somebody: the pictures and the dots; the words are spoken. A person's conversation: the dots alone. */
    @Test fun texts() {
        shot("typing-texts") {
            Column(Modifier.fillMaxSize()) {
                TypingRow(listOf(face(1, "Lina Moreau"))); Spacer(Modifier.height(12.dp))
                TypingRow(listOf(face(1, "Lina Moreau"), face(2, "Ben Okafor"))); Spacer(Modifier.height(12.dp))
                TypingRow(listOf(face(1, "Lina Moreau"), face(2, "Ben Okafor"), face(3, "Ana Silva"))); Spacer(Modifier.height(12.dp))
                TypingRow(listOf(face(4, "Somebody"))); Spacer(Modifier.height(12.dp))
                TypingRow(listOf(face(1, "Lina Moreau")), faces = false)
            }
        }
        compose.onNodeWithContentDescription("Lina and Ben are writing…").assertExists()
        compose.onNodeWithContentDescription("3 people are writing…").assertExists()
        compose.onNodeWithContentDescription("Somebody is writing…").assertExists()
    }

    /** messages/typing-channel: over the feed's bottom, above the composer. */
    @Test fun channel() {
        session.showTyping(TypingPlace.channel(Demo.GENERAL), Demo.lena.pubkey)
        demoShot("typing-channel") { ChannelScreen(Demo.GENERAL, onMenu = {}) }
        compose.onNodeWithTag("typing-line").assertExists()
        // the header says who, in place of its counts (board messages/writing-channel)
        compose.onNode(hasTestTag("row-item-lead") and hasContentDescription("Lena Fischer is writing…"), useUnmergedTree = true).assertExists()
    }

    /** messages/typing-dm. */
    @Test fun dm() {
        session.showTyping(TypingPlace.dm(conv), Demo.lena.pubkey)
        demoShot("typing-dm") { ConversationScreen(conv) }
        // "writing…" under the name; above the composer the dots without a picture (board messages/writing-dm)
        compose.onNode(hasTestTag("row-item-lead") and hasContentDescription("writing…"), useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("typing-bubble", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("typing-faces", useUnmergedTree = true).assertDoesNotExist()
    }

    /** messages/writing-list: a one-to-one row says "writing…" in place of its preview. */
    @Test fun list() {
        // Maya's conversation: the demo has none with Lena alone
        session.showTyping(TypingPlace.dm("n:" + Demo.maya.pubkey), Demo.maya.pubkey)
        demoShot("typing-list") { MessagesScreen() }
        compose.onNodeWithTag("dm-row-typing", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("writing…", useUnmergedTree = true).assertExists()
    }

    /** Someone typing in another place shows nothing here. */
    @Test fun otherPlacesStayQuiet() {
        session.showTyping(TypingPlace.thread(Demo.GENERAL, "someroot"), Demo.lena.pubkey)
        demoShot("typing-channel-none") { ChannelScreen(Demo.GENERAL, onMenu = {}) }
        compose.onNodeWithTag("typing-line").assertDoesNotExist()
    }

    /** messages/typing-setting: Me → Privacy, on by default, per device. */
    @Test fun setting() {
        val c = ApplicationProvider.getApplicationContext<android.content.Context>()
        TypingSetting.set(c, true)
        demoShot("typing-setting") { PrivacyScreen() }
        compose.onNodeWithText(TypingSetting.FOOT).assertExists()
        compose.onNodeWithTag("privacy-typing").performClick()
        compose.waitForIdle()
        assertFalse(TypingSetting.on(c))
        assertFalse(session.sendTyping)
        TypingSetting.set(c, true)
    }
}
