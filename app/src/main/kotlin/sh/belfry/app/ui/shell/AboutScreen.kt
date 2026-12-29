package sh.belfry.app.ui.shell

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.ActionRow
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.theme.Belfry

/**
 * Diagnostics (SPEC 19.50): each socket's state and the last 20 sends' steps and timing, to copy
 * into a bug report. Never any message, name or key: the session writes only kinds, steps, times.
 */
@Composable
internal fun Diagnostics() {
    val c = Belfry.colors
    val session = LocalSession.current
    val context = androidx.compose.ui.platform.LocalContext.current
    var open by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    var copied by remember { mutableStateOf(false) }
    ActionGroup {
        ActionRow(
            "Diagnostics", onClick = { text = listOfNotNull(sh.belfry.app.ui.panes.ScrollFrames.report(sh.belfry.app.ui.panes.screenHz(context)), session.diagnostics()).joinToString("\n\n"); copied = false; open = !open }, icon = BelfryIcons.Clock,
            sub = "Connections and how long the last sends took", chevron = true, modifier = Modifier.testTag("about-diagnostics"),
        )
        if (open) {
            ActionRow(
                if (copied) "Copied" else "Copy", onClick = { sh.belfry.app.ui.kit.copyText(context, text, "Diagnostics"); copied = true },
                icon = BelfryIcons.Copy, modifier = Modifier.testTag("about-diagnostics-copy"),
            )
        }
    }
    if (open) {
        Text(
            text, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = c.text,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("about-diagnostics-text"),
        )
    }
}
