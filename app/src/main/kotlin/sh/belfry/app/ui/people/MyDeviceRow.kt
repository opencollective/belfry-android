package sh.belfry.app.ui.people

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.IconAction
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.engine.MyDeviceText
import sh.belfry.core.engine.WhoText
import sh.belfry.core.net.SessionInfo

/**
 * UI-67: the one row of every list of my devices (Me › Devices, Who can read this in a conversation and in a private
 * group), so a fix lands everywhere at once. The device's icon and name ([MyDeviceText.name]; a placeholder bar while
 * /me/sessions hasn't answered), "This device" in a frame (words, never a colour alone: e-ink), one line under it
 * ([MyDeviceText.line]: last seen / active only), and a red trash icon on every device but this one ([onRemove] opens
 * the existing confirmation). A row opens nothing: no chevron, no tap (Encrypted v42; One device is superseded).
 */
@Composable
internal fun MyDeviceRow(
    session: SessionInfo?, known: Boolean, here: Boolean, tag: String, onRemove: (() -> Unit)? = null,
) {
    val name = MyDeviceText.name(session, known)
    val line = MyDeviceText.line(session, known, LocalSession.current.now(), LocalWorld.current.ctx.zone, rememberH24())
    val icon = if (known && session == null) BelfryIcons.Phone else deviceIcon(session?.device ?: session?.applicationName)
    DeviceRowLayout(
        icon = icon, title = name, marks = listOfNotNull(WhoText.THIS_DEVICE.takeIf { here }), sub = line,
        tag = tag, onRemove = onRemove.takeIf { !here }, removeLabel = "Remove ${name ?: "this device"}",
    )
}

/** My agent among my devices: its own line ("Your agent · access given …"), the same layout and red trash icon. */
@Composable
internal fun MyAgentRow(name: String, sub: String, tag: String, onRemove: (() -> Unit)?, removeLabel: String) {
    DeviceRowLayout(icon = BelfryIcons.User, title = name, marks = emptyList(), sub = sub, tag = tag, onRemove = onRemove, removeLabel = removeLabel)
}

/** TITLE null: the placeholder bar (the name isn't known yet). The trash's test tag is "$tag-trash". */
@Composable
private fun DeviceRowLayout(
    icon: ImageVector, title: String?, marks: List<String>, sub: String?, tag: String,
    onRemove: (() -> Unit)?, removeLabel: String,
) {
    val c = Belfry.colors
    Row(
        Modifier.fillMaxWidth().background(c.surface)
            .padding(start = 14.dp, end = if (onRemove != null) 2.dp else 14.dp, top = 10.dp, bottom = 10.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = c.text, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (title != null) {
                    Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                } else {
                    Box(Modifier.padding(vertical = 3.dp).width(120.dp).height(14.dp).clip(RoundedCornerShape(4.dp)).background(c.surface2).testTag("$tag-placeholder"))
                }
                for (m in marks) DeviceMark(m)
            }
            if (!sub.isNullOrEmpty()) Text(sub, fontSize = 13.sp, lineHeight = 18.sp, color = c.muted)
        }
        if (onRemove != null) IconAction(BelfryIcons.Trash, removeLabel, onRemove, tint = c.danger, modifier = Modifier.testTag("$tag-trash"))
    }
}

/** "This device": words in a frame, never a colour alone (e-ink). */
@Composable
private fun DeviceMark(text: String) {
    val c = Belfry.colors
    Text(
        text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.text,
        modifier = Modifier.padding(start = 8.dp).clip(RoundedCornerShape(6.dp)).background(c.surface2).padding(horizontal = 6.dp, vertical = 1.dp),
    )
}
