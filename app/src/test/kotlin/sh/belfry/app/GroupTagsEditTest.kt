package sh.belfry.app

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.foundation.verticalScroll
import org.junit.Test
import sh.belfry.app.ui.info.ChannelSettingsForm
import sh.belfry.app.ui.theme.BelfryTheme
import sh.belfry.core.engine.Demo

/** CH-123, board groups/settings-tags: a typed tag becomes a chip with ✕ (cleaned as on the wire); ✕ takes it off. */
class GroupTagsEditTest : DemoShots() {
    @Test fun typedTagBecomesAChip() {
        val g = world.group(Demo.POD_PRIVATE)!!
        compose.setContent { BelfryTheme { InDemo { androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) { ChannelSettingsForm(g, onClose = {}) } } } }
        val field = compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("settings-tag-add")))
        field.performScrollTo()
        field.performTextInput("#Kitchen Tools")
        field.performImeAction()
        compose.waitForIdle()
        compose.onNodeWithTag("settings-tag-kitchen-tools").assertExists().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("settings-tag-kitchen-tools").assertDoesNotExist()
    }
}
