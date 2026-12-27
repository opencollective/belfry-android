package sh.belfry.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import org.junit.Test
import sh.belfry.app.ui.info.ChannelSettingsForm
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo

/** ENC-114: a private group's settings offer no way back to open or closed; the other groups keep the three choices. */
class PrivateStaysPrivateTest : DemoShots() {
    private fun settings(id: String) = compose.setContent {
        BelfryTheme { InDemo { Column(Modifier.verticalScroll(rememberScrollState())) { ChannelSettingsForm(world.group(id)!!, onClose = {}) } } }
    }

    @Test fun aPrivateGroupOffersOnlyPrivate() {
        settings(Demo.POD_PRIVATE)
        compose.onNodeWithTag("join-private").assertExists()
        compose.onNodeWithTag("stays-private").assertExists()
        for (t in listOf("join-open", "join-closed", "access-public")) compose.onAllNodesWithTag(t).assertCountEquals(0)
    }

    @Test fun aClosedGroupKeepsItsChoices() {
        settings(Demo.POD_CLOSED)
        for (t in listOf("join-open", "join-closed", "join-private")) compose.onNodeWithTag(t).assertExists()
        compose.onAllNodesWithTag("stays-private").assertCountEquals(0)
    }
}
