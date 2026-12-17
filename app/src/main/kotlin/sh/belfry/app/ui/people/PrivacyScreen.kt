package sh.belfry.app.ui.people

import android.content.Context
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import sh.belfry.app.ui.kit.ActionGroup
import sh.belfry.app.ui.kit.SectionTitle
import sh.belfry.app.ui.kit.SwitchRow
import sh.belfry.app.ui.nav.LocalSession

/** "Show others when I'm typing" (docs/typing.md §4): this device's, not the account's; on by default. */
object TypingSetting {
    private const val PREFS = "typing"
    private const val K_SEND = "send"
    const val LABEL = "Show others when I'm typing"
    const val FOOT = "When this is off, this phone doesn't tell anyone you're typing. You still see when others are."

    fun on(c: Context): Boolean = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(K_SEND, true)
    fun set(c: Context, on: Boolean) { c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(K_SEND, on).apply() }
}

/** canvas v110 messages/typing-setting: Me → Privacy. */
@Composable
fun PrivacyScreen() {
    val context = LocalContext.current
    val session = LocalSession.current
    var on by remember { mutableStateOf(TypingSetting.on(context)) }
    val receipts by session.readReceipts.collectAsState()
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    val guest = sh.belfry.app.ui.nav.LocalWorld.current.amGuest
    // docs/branding.md §3.2: me in the homepage's "Most active lately" (the account's, on the belfry)
    var mostActive by remember { mutableStateOf(session.keptMostActive()) }
    var savingActive by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(guest) { if (!guest) try { mostActive = session.mostActive() } catch (e: Exception) { } }
    Page("Privacy") {
        // receipts.md §5 (canvas messages/ticks-setting): the account's, on all my devices; off works both ways
        ActionGroup {
            SwitchRow(
                sh.belfry.core.receipts.ReceiptsText.LABEL, receipts,
                { v -> saving = true; scope.launch { try { session.setReadReceipts(v) } catch (e: Exception) { } finally { saving = false } } },
                sub = sh.belfry.core.receipts.ReceiptsText.SUB, busy = saving,
                modifier = Modifier.testTag("privacy-receipts"),
            )
            if (!guest) SwitchRow(
                sh.belfry.core.model.HomeText.PRIVACY_TITLE, mostActive,
                { v ->
                    savingActive = true
                    scope.launch { try { mostActive = session.mostActive(v) } catch (e: Exception) { } finally { savingActive = false } }
                },
                sub = sh.belfry.core.model.HomeText.PRIVACY_LINE, busy = savingActive,
                modifier = Modifier.testTag("privacy-most-active"),
            )
        }
        SectionTitle("This phone")
        ActionGroup {
            SwitchRow(
                TypingSetting.LABEL, on,
                { v -> on = v; TypingSetting.set(context, v); session.sendTyping = v },
                modifier = Modifier.testTag("privacy-typing"),
            )
        }
        Hint(TypingSetting.FOOT, Modifier.padding(top = 8.dp, start = 4.dp, end = 4.dp))
        // messages/outside-privacy: only where the belfry has outside messages on
        OutsidePrivacy()
    }
}
