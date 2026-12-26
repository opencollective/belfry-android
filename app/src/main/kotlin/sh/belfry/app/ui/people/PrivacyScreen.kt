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

/** The test app only (the lead, 2026-12-26): may what I read here count as read on my other devices? This phone's, for all accounts. */
object ShareReads {
    private const val PREFS = "share-reads"
    private const val K_ON = "on"
    const val LABEL = "Share what I've read with my other devices"
    const val FOOT = "When this is off, what you read in this test app stays unread on your other devices. What you read meanwhile isn't sent later."

    fun on(c: Context): Boolean = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(K_ON, true)
    fun set(c: Context, on: Boolean) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(K_ON, on).apply()
        sh.belfry.core.receipts.ReceiptGates.readMarks = on
    }
}

/** canvas v110 messages/typing-setting: Me → Privacy. */
@Composable
fun PrivacyScreen(testApp: Boolean = sh.belfry.app.BuildConfig.TEST_APP) {
    val context = LocalContext.current
    val session = LocalSession.current
    var on by remember { mutableStateOf(TypingSetting.on(context)) }
    val receipts by session.readReceipts.collectAsState()
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    Page("Privacy") {
        // receipts.md §5 (canvas messages/ticks-setting): the account's, on all my devices; off works both ways
        ActionGroup {
            SwitchRow(
                sh.belfry.core.receipts.ReceiptsText.LABEL, receipts,
                { v -> saving = true; scope.launch { try { session.setReadReceipts(v) } catch (e: Exception) { } finally { saving = false } } },
                sub = sh.belfry.core.receipts.ReceiptsText.SUB, busy = saving,
                modifier = Modifier.testTag("privacy-receipts"),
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
        if (testApp) {
            androidx.compose.foundation.layout.Spacer(Modifier.padding(top = 16.dp))
            var share by remember { mutableStateOf(ShareReads.on(context)) }
            ActionGroup { SwitchRow(ShareReads.LABEL, share, { v -> share = v; ShareReads.set(context, v) }, modifier = Modifier.testTag("privacy-share-reads")) }
            Hint(ShareReads.FOOT, Modifier.padding(top = 8.dp, bottom = 12.dp, start = 4.dp, end = 4.dp))
        }
        // messages/outside-privacy: only where the belfry has outside messages on
        OutsidePrivacy()
    }
}
