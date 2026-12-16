package sh.belfry.app.ui.people

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.BelfryIcons
import sh.belfry.app.ui.kit.BelfryTextField
import sh.belfry.app.ui.kit.BusyButton
import sh.belfry.app.ui.kit.rememberBusy
import sh.belfry.app.ui.kit.ConfirmSheet
import sh.belfry.app.ui.nav.LocalNav
import sh.belfry.app.ui.nav.LocalSession
import sh.belfry.app.ui.nav.LocalWorld
import sh.belfry.app.ui.nav.Routes
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.net.AgentPromptState
import sh.belfry.core.net.AgentPromptText as T

/*
 * My agent's profile, "Only you see this" (boards home/agent-prompt, -empty, -edit, -empty-edit, -saving, -error, -long,
 * -discard; server docs/belfry-agents.md §12; the web's src/ui/AgentPrompt.tsx): its Name (Rename) and, for an agent this belfry
 * runs, its Prompt. On a phone the Prompt row (its first 4 lines) pushes the Prompt screen. Only the owner sees any of it.
 */

/** What the profile knows of the prompt. */
sealed interface AgentPromptView {
    data object Loading : AgentPromptView
    /** Not run here (or not mine as the belfry sees it): no Prompt part. */
    data object None : AgentPromptView
    data object Offline : AgentPromptView
    data class Ready(val st: AgentPromptState) : AgentPromptView
}

/** Asked once per view; what this session already had shows at once. */
@Composable
fun rememberAgentPrompt(pk: String): State<AgentPromptView> {
    val session = LocalSession.current
    val st = remember(pk) { mutableStateOf<AgentPromptView>(session.agentPrompt.known(pk)?.let { AgentPromptView.Ready(it) } ?: AgentPromptView.Loading) }
    LaunchedEffect(pk) {
        st.value = try { session.agentPrompt.read(pk)?.let { AgentPromptView.Ready(it) } ?: AgentPromptView.None } catch (e: Exception) {
            if (st.value is AgentPromptView.Ready) st.value else AgentPromptView.Offline
        }
    }
    return st
}

@Composable
private fun agentName(pk: String): String {
    val world = LocalWorld.current
    return world.realName(pk).ifEmpty { world.displayName(pk) }
}

/** "Only you see this": Name (Rename) and Prompt, on my agent's profile. */
@Composable
fun AgentOwnerCard(pk: String, view: AgentPromptView, onRename: () -> Unit) {
    val c = Belfry.colors
    val nav = LocalNav.current
    val name = agentName(pk)
    Spacer(Modifier.height(16.dp))
    Text(T.ONLY_YOU, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = c.muted, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp).semantics { heading() })
    ActionGroup(Modifier.testTag("agent-owner-card")) {
        OwnerRow(T.NAME, onClick = onRename, tag = "agent-rename") { Text(name, fontSize = 16.sp, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        if (view is AgentPromptView.Ready) {
            val p = view.st.prompt.trim()
            if (p.isEmpty()) OwnerRow(null, onClick = { nav.go(Routes.agentPrompt(pk)) }, tag = "agent-prompt") {
                Text(T.WRITE, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = c.text)
                Text(T.writeSub(name), fontSize = 13.sp, color = c.muted)
            } else OwnerRow(T.PROMPT, onClick = { nav.go(Routes.agentPrompt(pk)) }, tag = "agent-prompt") {
                Text(p, fontSize = 15.sp, lineHeight = 20.sp, color = c.text, maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun OwnerRow(label: String?, onClick: () -> Unit, tag: String, content: @Composable () -> Unit) {
    val c = Belfry.colors
    Row(
        Modifier.fillMaxWidth().background(c.surface).heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            if (label != null) Text(label, fontSize = 13.sp, color = c.muted)
            content()
        }
        Spacer(Modifier.width(8.dp))
        Icon(BelfryIcons.Chevron, contentDescription = null, tint = c.muted, modifier = Modifier.size(16.dp))
    }
}

/** `Routes.agentPrompt(pk)`: the whole prompt in one big field, Save top right once changed; Back with changes asks first. */
@Composable
fun AgentPromptScreen(pk: String) {
    val c = Belfry.colors
    val session = LocalSession.current
    val nav = LocalNav.current
    val name = agentName(pk)
    val view by rememberAgentPrompt(pk)
    var text by rememberSaveable(pk) { mutableStateOf<String?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf(false) }
    val saved = (view as? AgentPromptView.Ready)?.st
    LaunchedEffect(saved) { if (saved != null && text == null) text = saved.prompt }
    val cur = text.orEmpty()
    val changed = saved != null && cur.trim() != saved.prompt.trim()
    val leave: () -> Unit = { if (changed) { asking = true } else { nav.back() } }
    // home/agent-prompt-saving: Save says Saving… and the text can't change until the belfry answers
    val saving = rememberBusy()
    BackHandler(enabled = changed) { asking = true }
    Page(
        T.PROMPT, onBack = leave,
        actions = {
            if (saved != null) BusyButton(
                if (saving.busy) T.SAVING else T.SAVE, small = true, enabled = T.canSave(cur, saved.prompt, saved.max), busy = saving,
                modifier = Modifier.padding(end = 8.dp).testTag("agent-prompt-save"),
                onClick = { err = null; try { session.agentPrompt.save(pk, cur); nav.back() } catch (e: Exception) { err = (e as? sh.belfry.core.net.ApiException)?.message ?: T.SAVE_FAILED } },
            )
        },
    ) {
        when (val v = view) {
            AgentPromptView.Loading -> Hint("Loading…")
            AgentPromptView.None -> Hint(T.NONE, Modifier.testTag("agent-prompt-none"))
            AgentPromptView.Offline -> Hint(T.OFFLINE)
            is AgentPromptView.Ready -> {
                BelfryTextField(
                    cur, { text = it }, Modifier.fillMaxWidth().testTag("agent-prompt-text"), placeholder = T.placeholder(name),
                    singleLine = false, minLines = 10, maxLines = 30, autoFocus = true, enabled = !saving.busy,
                )
                ErrorLine(err, Modifier.testTag("agent-prompt-error"))
                Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    val over = T.over(cur, v.st.max)
                    Text(over ?: T.follows(name), fontSize = 13.sp, lineHeight = 18.sp, color = if (over != null) c.danger else c.muted, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Text(T.count(cur.trim().length, v.st.max), fontSize = 13.sp, color = if (over != null) c.danger else c.muted, modifier = Modifier.testTag("agent-prompt-count"))
                }
            }
        }
    }
    if (asking) ConfirmSheet(
        T.DISCARD_TITLE, T.DISCARD, onConfirm = { asking = false; nav.back() }, onDismiss = { asking = false },
        message = T.keeps(name), cancelLabel = T.KEEP, confirmTag = "agent-prompt-discard",
    )
}
