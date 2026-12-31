package sh.belfry.app.ui.cards

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfrySheet
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.ButtonKind
import sh.belfry.app.ui.kit.Spinner
import sh.belfry.app.ui.kit.copyText
import sh.belfry.app.ui.kit.shareText
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalStatus
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.CalEvent
import sh.belfry.core.model.GiftLink
import sh.belfry.core.model.GiftText

/** How often the links are asked for again while they are on show. */
private const val AGAIN_MS = 30_000L

/**
 * "Tickets for others" (EV-120; board events/ev120-paid): one row for each link I bought, with Copy and Share, or "Used on …". The
 * link itself never stands on the screen (the recent apps show screens). Asked for when it opens, every half minute, and before one is
 * copied or shared: a link used meanwhile isn't handed out.
 */
@Composable
internal fun GiftLinksSheet(e: CalEvent, onMore: () -> Unit, onDismiss: () -> Unit) {
    val c = Belfry.colors
    val session = LocalSession.current
    val zone = LocalWorld.current.ctx.zone
    val online = LocalStatus.current.online
    val context = LocalContext.current
    var links by remember(e.d) { mutableStateOf<List<GiftLink>?>(null) }
    var asked by remember(e.d) { mutableStateOf(false) }
    var copied by remember(e.d) { mutableStateOf<String?>(null) }
    suspend fun ask() { links = session.events.giftLinks(e.link); asked = true }
    LaunchedEffect(e.d, online) { while (true) { ask(); delay(AGAIN_MS) } }
    /** G as the belfry says now, null: used meanwhile, or no answer. */
    suspend fun still(g: GiftLink): GiftLink? { ask(); return links?.firstOrNull { it.code == g.code && !it.used } }
    BelfrySheet(onDismiss = onDismiss, title = GiftText.TITLE) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp).testTag("gift-links")) {
            val l = links
            when {
                !asked -> Spinner(size = 18.dp)
                l == null -> Text(if (online) GiftText.FAILED else GiftText.OFFLINE, fontSize = 15.sp, lineHeight = 21.sp, color = c.text, modifier = Modifier.testTag("gift-links-none"))
                else -> {
                    if (l.isNotEmpty()) Text(GiftText.left(l), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text)
                    l.forEachIndexed { i, g ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("gift-${i + 1}"), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Link ${i + 1} · ${g.title}", fontSize = 16.sp, color = if (g.used) c.muted else c.text)
                                if (g.used) Text(GiftText.used(g, zone), fontSize = 14.sp, color = c.muted)
                                else if (copied == g.code) Text("Copied", fontSize = 14.sp, color = c.muted)
                            }
                            if (!g.used) {
                                BusyButton("Copy", onClick = { still(g)?.let { copyText(context, it.secret, "Belfry", sensitive = true); copied = it.code } }, small = true, kind = ButtonKind.Ghost, modifier = Modifier.testTag("gift-copy-${i + 1}"))
                                GapW(8)
                                BusyButton("Share", onClick = { still(g)?.let { shareText(context, it.secret) } }, small = true, modifier = Modifier.testTag("gift-share-${i + 1}"))
                            }
                        }
                    }
                    Gap(8)
                    Text(GiftText.ABOUT, fontSize = 13.sp, lineHeight = 18.sp, color = c.muted)
                }
            }
            Gap(12)
            BusyButton(GiftText.MORE, onClick = { onMore() }, kind = ButtonKind.Ghost, icon = BelfryIcons.Globe, modifier = Modifier.fillMaxWidth().testTag("gift-more"))
        }
    }
}
