package sh.belfry.app.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import sh.belfry.app.ui.theme.Belfry
import sh.belfry.core.model.AuthorFold

/** The messages folded at their author's `---` that were opened (MSG-111): shared by the text and its button, and by every screen. */
object AuthorFolds {
    private val open = mutableStateMapOf<String, Boolean>()
    fun isOpen(id: String): Boolean = open[id] == true
    fun toggle(id: String) { if (isOpen(id)) open.remove(id) else open[id] = true }
}

/**
 * A message's text, folded at its author's `---` line (MSG-111): [part] draws the text before it; open, a thin rule and
 * the rest. A message without such a line is drawn by [whole]. The button is [AuthorFoldButton], after the pictures.
 */
@Composable
fun AuthorFoldText(id: String, text: String, part: @Composable (String) -> Unit, whole: @Composable () -> Unit) {
    val f = remember(text) { AuthorFold.of(text) }
    if (f == null) { whole(); return }
    Column(Modifier.fillMaxWidth().testTag("author-fold")) {
        part(f.before)
        if (AuthorFolds.isOpen(id)) {
            Box(Modifier.fillMaxWidth().padding(vertical = 8.dp).height(1.dp).background(Belfry.colors.line).testTag("author-fold-rule"))
            if (f.after.isNotEmpty()) part(f.after)
        }
    }
}

/** "Show more" / "Show less" of a message folded at its `---` (MSG-111); nothing for a message without one. */
@Composable
fun AuthorFoldButton(id: String, text: String) {
    if (remember(text) { AuthorFold.of(text) } == null) return
    val open = AuthorFolds.isOpen(id)
    Box(
        Modifier.clip(RoundedCornerShape(6.dp)).clickable(role = Role.Button) { AuthorFolds.toggle(id) }
            .heightIn(min = 36.dp).padding(vertical = 6.dp).testTag(if (open) "show-less" else "show-more"),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(if (open) AuthorFold.LESS else AuthorFold.MORE, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Belfry.colors.text)
    }
}
