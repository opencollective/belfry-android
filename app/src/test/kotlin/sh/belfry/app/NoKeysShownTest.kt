package sh.belfry.app

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithTag
import org.junit.Test
import sh.belfry.app.ui.kit.LinkText
import sh.belfry.app.ui.kit.MarkdownText
import sh.belfry.app.ui.kit.TopBar
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.crypto.Bech32
import sh.belfry.core.engine.Demo

/** UI-120 on screen: a message, a to-do's title and a bar show no key; the cases themselves are core's NoKeysVectorsTest. */
class NoKeysShownTest : DemoShots() {
    @Test
    fun noKeyIsDrawn() {
        val maya = Bech32.npub(Demo.maya.pubkey)
        val nobody = Bech32.npub("22".repeat(32))
        compose.setContent {
            BelfryTheme {
                InDemo {
                    Column {
                        MarkdownText("One $maya and $nobody, `see $nobody`, https://preview.belfry.example/p/$nobody", rich = true)
                        LinkText("Two $maya https://a.example.org/$nobody")
                        TopBar("Three $nobody", subtitle = "Four $maya")
                    }
                }
            }
        }
        compose.waitForIdle()
        val name = world.realName(Demo.maya.pubkey)
        compose.onNodeWithText("One @$name and …, see $nobody, preview.belfry.example/p/…").assertExists()
        compose.onNodeWithText("Two @$name a.example.org/…").assertExists()
        compose.onNodeWithText("Three …").assertExists()
        compose.onNodeWithText("Four @$name").assertExists()
        compose.onAllNodes(hasText(maya, substring = true)).assertCountEquals(0)
    }

    /** A group named after the key of one of its own members (the web's first version looped on it): its name reads, nothing hangs. */
    @Test
    fun aGroupNamedWithAMembersKey() {
        val npub = Bech32.npub(Demo.maya.pubkey)
        val g = world.groups.first { it.isPod && Demo.maya.pubkey in it.members && session.me in it.members }
        val meta = world.all.last { it.kind == 39000 && it.tag("d") == g.id }
        session.demoAddEvents(listOf(Demo.relay.signNow(sh.belfry.core.nostr.EventTemplate(39000, "", meta.tags.filter { it[0] != "name" } + listOf(listOf("name", "Friends of $npub")), meta.createdAt + 1))))
        compose.setContent { BelfryTheme { InDemo { sh.belfry.app.ui.panes.PanesScreen(sh.belfry.app.ui.shell.ShellState().also { it.place = sh.belfry.app.ui.shell.ShellState.Place.MESSAGES }, sh.belfry.app.ui.panes.PlaceChoices(null)) } } }
        compose.waitForIdle()
        compose.onNodeWithTag("place-groups").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Friends of @${world.realName(Demo.maya.pubkey)}").assertExists()
        compose.onAllNodes(hasText(npub, substring = true)).assertCountEquals(0)
    }
}
