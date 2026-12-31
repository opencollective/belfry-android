package sh.belfry.app.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.rememberUpdatedState
import sh.belfry.app.ui.nav.LocalSession

/**
 * "Add…" in the menu under a chat's bar (Xavier, 31 Dec 2026: no ＋ in the field any more): the chat on screen says here how its
 * sheet is opened, as long as something can be written in it. By account and place: two communities can have a channel of one id.
 */
object AddHere {
    private val open = mutableStateMapOf<String, () -> Unit>()
    private fun key(account: String, place: String) = "$account $place"

    /** The menu's row for PLACE; null: nothing can be added there now. */
    @Composable
    fun of(place: String): (() -> Unit)? = open[key(LocalSession.current.accountId, place)]

    @Composable
    fun Offer(place: String, onAdd: () -> Unit) {
        val go by rememberUpdatedState(onAdd)
        val k = key(LocalSession.current.accountId, place)
        DisposableEffect(k) {
            val mine: () -> Unit = { go() }
            open[k] = mine
            onDispose { if (open[k] === mine) open.remove(k) }
        }
    }
}
