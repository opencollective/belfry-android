package sh.belfry.app

import android.provider.Settings
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import sh.belfry.app.ui.chat.ChannelScreen
import sh.belfry.app.ui.people.ConversationScreen
import sh.belfry.app.ui.people.MessagesScreen
import sh.belfry.core.engine.Demo
import sh.belfry.core.typing.TypingPlace

/** boards messages/filter-* and messages/writing-* (Messages v32). Pictures only: run with -Pshots. */
class MessagesFilterShotsTest : DemoShots() {
    @Before fun stillDots() {
        val c = ApplicationProvider.getApplicationContext<android.content.Context>()
        Settings.Global.putFloat(c.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    /** messages/filter-all: the chips on top, a conversation with an agent carries the Agent chip. */
    @Test fun all() {
        runBlocking { session.sendDm("n:" + Demo.wren.pubkey, "Can you check the pantry list?") }
        demoShot("messages-filter-all") { MessagesScreen(place = true) }
    }

    /** messages/filter-agents: only conversations with agents, Add an agent at the end. */
    @Test fun agents() {
        runBlocking { session.sendDm("n:" + Demo.wren.pubkey, "Can you check the pantry list?") }
        demoShot("messages-filter-agents", act = { compose.onNodeWithTag("messages-filter-agents").performClick() }) { MessagesScreen(place = true) }
    }

    /** messages/filter-agents-empty: No agents yet. */
    @Test fun agentsEmpty() {
        demoShot("messages-filter-agents-empty", act = { compose.onNodeWithTag("messages-filter-agents").performClick() }) { MessagesScreen(place = true) }
    }

    /** messages/writing-list: "writing…" in blue in place of the last message. */
    @Test fun writingList() {
        session.showTyping(TypingPlace.dm("n:" + Demo.maya.pubkey), Demo.maya.pubkey)
        demoShot("messages-writing-list") { MessagesScreen(place = true) }
    }

    /** messages/writing-dm: "writing…" under the name, the dots in a bubble above the composer. */
    @Test fun writingDm() {
        session.showTyping(TypingPlace.dm("n:" + Demo.lena.pubkey), Demo.lena.pubkey)
        demoShot("messages-writing-dm") { ConversationScreen("n:" + Demo.lena.pubkey) }
    }

    /** messages/writing-channel: who in the header, their pictures and the dots above the composer. */
    @Test fun writingChannel() {
        session.showTyping(TypingPlace.channel(Demo.GENERAL), Demo.lena.pubkey)
        session.showTyping(TypingPlace.channel(Demo.GENERAL), Demo.maya.pubkey)
        demoShot("messages-writing-channel") { ChannelScreen(Demo.GENERAL, onMenu = {}) }
    }
}
