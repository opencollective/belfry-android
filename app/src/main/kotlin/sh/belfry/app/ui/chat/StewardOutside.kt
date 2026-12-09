package sh.belfry.app.ui.chat

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.PersonRemove
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.ButtonKind
import sh.belfry.app.ui.kit.ConfirmSheet
import sh.belfry.app.ui.kit.Hairline
import sh.belfry.app.ui.kit.PeoplePickerSheet
import sh.belfry.app.ui.kit.PickPerson
import sh.belfry.app.ui.nav.ChannelPlaceKey
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.Group
import sh.belfry.core.model.GroupPowers
import sh.belfry.core.model.GroupRole
import sh.belfry.core.model.StewardText
import sh.belfry.core.model.hasContent
import sh.belfry.core.model.isAgent
import sh.belfry.core.model.isGuest
import sh.belfry.core.model.mayArchive
import sh.belfry.core.model.stewardOutside

/**
 * The pull-down of a closed group that a belfry steward does not run (docs/checkin.md "Who runs a closed group"; Home canvas
 * groups/steward-outside, groups/steward-none): no Settings, no requests, no Invite; under Members, "No steward left" with
 * Appoint a steward when the belfry says so, then "As a steward of <community>": Remove someone, Archive, Delete, and who runs it.
 */
@Composable
fun StewardOutsideSection(g: Group, place: (String) -> Unit) {
    val world = LocalWorld.current
    val session = LocalSession.current
    if (!world.stewardOutside(g)) return
    val c = Belfry.colors
    var powers by remember(g.id) { mutableStateOf<GroupPowers?>(null) }
    LaunchedEffect(g.id, g.ownStewards, g.members) { powers = session.members.groupPowers(g.id) }
    var archiving by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var appointing by remember { mutableStateOf(false) }
    // only the belfry knows whether a steward still holds a pass: the card waits for its word
    val appoint = powers?.appoint == true
    val community = session.community.name
    Hairline(Modifier.padding(top = 4.dp))
    if (appoint) {
        Column(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp).fillMaxWidth()
                .border(1.dp, c.danger, RoundedCornerShape(12.dp)).padding(16.dp).testTag("steward-none"),
        ) {
            Text(StewardText.NONE_TITLE, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = c.text)
            Text(StewardText.noneText(g), fontSize = 15.sp, color = c.text, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
            BusyButton(StewardText.APPOINT, onClick = { appointing = true }, kind = ButtonKind.Primary, modifier = Modifier.fillMaxWidth().testTag("steward-appoint"))
        }
    }
    Text(
        StewardText.section(community), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.muted,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp).testTag("steward-section"),
    )
    SafetyRow(Icons.Outlined.PersonRemove, StewardText.REMOVE, "steward-remove", danger = false) { place(ChannelPlaceKey.MEMBERS) }
    if (world.mayArchive(g) && !g.archived) SafetyRow(Icons.Outlined.Archive, StewardText.archive(g), "steward-archive") { archiving = true }
    val empty = !world.hasContent(g.id)
    SafetyRow(Icons.Outlined.DeleteOutline, StewardText.delete(g), "steward-delete", sub = if (empty) null else StewardText.DELETE_EMPTY_ONLY, enabled = empty) { deleting = true }
    val names = (powers?.stewards ?: g.ownStewards.filter { it in g.members }).map { world.displayName(it) }.sorted()
    Text(
        if (appoint) StewardText.AFTER_APPOINT else StewardText.upTo(names), fontSize = 14.sp, color = c.muted,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp).testTag("steward-foot"),
    )
    if (archiving) ArchiveConfirm(g, onDone = { archiving = false }, onDismiss = { archiving = false })
    if (deleting) ConfirmSheet(
        title = StewardText.deleteGroupTitle(g), confirmLabel = StewardText.delete(g),
        onConfirm = { session.members.deleteGroup(g.id); deleting = false }, onDismiss = { deleting = false },
        message = StewardText.DELETE_GROUP_TEXT, confirmTag = "steward-delete-confirm",
    )
    if (appointing) {
        val people = remember(world, g.id) {
            g.members.filter { !world.isAgent(it) && !world.isGuest(it) }.sortedBy { world.displayName(it).lowercase() }
                .map { PickPerson(it, world.displayName(it), world.face(it), sub = world.realName(it).ifEmpty { null }) }
        }
        PeoplePickerSheet(
            title = StewardText.APPOINT, subtitle = g.name, searchHint = "Search ${g.name}'s members",
            people = people,
            search = { list, q -> list.filter { q.isBlank() || it.name.contains(q.trim(), ignoreCase = true) } },
            onPick = { pk -> session.members.setGroupRole(g.id, pk, GroupRole.ADMIN); appointing = false },
            onDismiss = { appointing = false }, busyWord = "Appointing…", tag = "steward-appoint-picker",
        )
    }
}

@Composable
private fun SafetyRow(icon: ImageVector, title: String, tag: String, sub: String? = null, enabled: Boolean = true, danger: Boolean = true, onClick: () -> Unit) {
    val c = Belfry.colors
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(start = 16.dp, end = 12.dp, top = 13.dp, bottom = 13.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = if (!enabled) c.faint else if (danger) c.danger else c.muted, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 17.sp, color = if (!enabled) c.muted else if (danger) c.danger else c.text)
            if (sub != null) Text(sub, fontSize = 14.sp, lineHeight = 19.sp, color = c.muted)
        }
    }
}
