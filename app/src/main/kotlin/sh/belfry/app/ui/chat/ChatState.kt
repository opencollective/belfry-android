package sh.belfry.app.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import sh.belfry.core.model.Message

/**
 * Who posted a picture, when, and where that is ([route]; null: the screen under the viewer, so closing it is going there).
 * [what] names it: "the message", "the to-do", "the event".
 */
data class Posted(val who: String, val at: Long, val route: String? = null, val what: String = MESSAGE) {
    companion object { const val MESSAGE = "the message"; const val TODO = "the to-do"; const val EVENT = "the event" }
}

/** What the pictures under it belong to: a message row, a to-do, a comment say it once for every picture they draw. */
val LocalPosted = androidx.compose.runtime.compositionLocalOf<Posted?> { null }

/** One picture of the viewer: a remote address, or one decoded on this device; [original]: its full file (null: [url]'s). */
class ViewerPicture(
    val url: String?, val bitmap: ImageBitmap?, val name: String?, val original: (suspend () -> ByteArray?)? = null, val posted: Posted? = null,
)

/** What the one full-screen viewer shows (UI-103): PICTURES in their order, the one that was tapped at INDEX. */
class ViewerImage(val pictures: List<ViewerPicture>, val index: Int = 0) {
    constructor(url: String?, bitmap: ImageBitmap?, name: String?, original: (suspend () -> ByteArray?)? = null, posted: Posted? = null) :
        this(listOf(ViewerPicture(url, bitmap, name, original, posted)))
}

/** What is open in one channel (or one thread screen): unfolded threads, sheets, the edit in progress. */
@Stable
class ChatState(val groupId: String) {
    /** Unfolded inline threads by feed key (a message id, or "act:<root id>" for a resurfaced line) → focus its reply box. */
    val openThreads = mutableStateMapOf<String, Boolean>()
    /** The topic the channel is filtered by (null: everything). */
    var topic by mutableStateOf<String?>(null)
    /** The message whose menu is open. */
    var acting by mutableStateOf<Message?>(null)
    /** The menu shows only the emoji picker ("Add a reaction"). */
    var emojiOnly by mutableStateOf(false)
    var editing by mutableStateOf<Message?>(null)
    var deleting by mutableStateOf<Message?>(null)
    /** Someone else's message a steward is about to delete for everyone (`/message-delete`). */
    var deletingOthers by mutableStateOf<Message?>(null)
    var viewer by mutableStateOf<ViewerImage?>(null)
    var plusOpen by mutableStateOf(false)
    /** ＋ → Audio recording: the recorder's sheet. */
    var recorderOpen by mutableStateOf(false)
    /** An expense is being recorded where a message is written: its kind. */
    var expense by mutableStateOf<sh.belfry.core.model.Expenses.Type?>(null)
    /** What was typed as a message goes along as its title. */
    var expenseTitle = ""
    /** Puts what was typed as a message back in the field, or the words given instead; null: nothing was taken from it. */
    var giveBack: ((String?) -> Unit)? = null
    fun handBack(words: String? = null) { giveBack?.invoke(words); giveBack = null }
    /** The "New to-do" sheet. */
    var newTodo by mutableStateOf(false)
    /** What the "New to-do" sheet starts from: a message too long to become a to-do as it is. */
    var todoText by mutableStateOf("")
    var todoFrom by mutableStateOf<String?>(null)
    /** The summary line under the channel's name is pulled down. */
    var lineOpen by mutableStateOf(false)

    fun closeLine() { lineOpen = false }
    fun pullLine() { lineOpen = true }
    fun pushLine() { lineOpen = false }
    /** A message to scroll to and highlight ("Show in the channel"). */
    var focus by mutableStateOf<String?>(null)


    fun menu(m: Message, emojiOnly: Boolean = false) {
        this.emojiOnly = emojiOnly
        acting = m
    }
}

/**
 * A topic another screen (the Topics page) asked a channel to open: (channel id, topic or null
 * for everything). The channel's state takes it when it is next shown.
 */
object TopicRequest {
    var pending by mutableStateOf<Pair<String, String?>?>(null)
}

@Composable
fun rememberChatState(groupId: String): ChatState = remember(groupId) { ChatState(groupId) }.also { state ->
    val asked = TopicRequest.pending
    if (asked != null && asked.first == groupId) {
        androidx.compose.runtime.SideEffect {
            state.topic = asked.second
            TopicRequest.pending = null
        }
    }
}

/** A message to edit in its own channel, asked for from Town's feed; taken once by the channel that opens. */
object EditRequest {
    @Volatile var pending: Pair<String, Message>? = null
}
