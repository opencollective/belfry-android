package sh.belfry.app.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.PublicPlace

/** PRIV-54: "🌐 Public on <address> ⓘ" above the box while it has the focus; a long address is cut, the ⓘ always stays. */
@Composable
internal fun PublicLine(address: String, onInfo: () -> Unit) {
    val c = Belfry.colors
    Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 12.dp).testTag("public-line"), verticalAlignment = Alignment.CenterVertically) {
        Icon(BelfryIcons.Globe, contentDescription = null, tint = c.muted, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(6.dp))
        Text(PublicPlace.line(address), fontSize = 13.sp, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        InfoDot("What public means here", onInfo, Modifier.testTag("public-info"))
    }
}

/** A small ⓘ after a grey line, with room to tap. */
@Composable
internal fun InfoDot(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.size(width = 36.dp, height = 32.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = label, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(BelfryIcons.Info, contentDescription = label, tint = Belfry.colors.text, modifier = Modifier.size(16.dp))
    }
}

/** channels/public-line-sheet: who reads it, what not to post, what the website hides. */
@Composable
internal fun PublicSheet(groupId: String, address: String, onClose: () -> Unit) {
    val c = Belfry.colors
    val g = LocalWorld.current.group(groupId)
    val place = g?.let { if (it.isPod) it.name else "#" + it.name } ?: "this channel"
    BelfrySheet(onDismiss = onClose) {
        Column(Modifier.fillMaxWidth().padding(bottom = 16.dp).testTag("public-sheet")) {
            Row(Modifier.padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(BelfryIcons.Globe, contentDescription = null, tint = c.text, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Text(PublicPlace.TITLE, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = c.text, modifier = Modifier.semantics { heading() })
            }
            Text(PublicPlace.who(place, address), fontSize = 16.sp, lineHeight = 22.sp, color = c.text)
            Spacer(Modifier.height(12.dp))
            Text(PublicPlace.WARNING, fontSize = 16.sp, lineHeight = 22.sp, color = c.text)
            Spacer(Modifier.height(12.dp))
            Text(PublicPlace.HIDDEN, fontSize = 15.sp, lineHeight = 21.sp, color = c.muted)
            Spacer(Modifier.height(16.dp))
            BusyButton("OK", onClick = { onClose() }, modifier = Modifier.fillMaxWidth().testTag("public-ok"))
        }
    }
}
