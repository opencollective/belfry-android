package sh.belfry.app

import android.content.Intent
import android.os.SystemClock
import android.util.Log
import sh.belfry.app.ui.shell.ShellState
import sh.belfry.core.engine.Demo
import sh.belfry.core.engine.Session
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.EventTemplate

/**
 * How fast Town is with a belfry's real amount (tools/town-speed; UI-108). Only in a build made for it (BuildConfig.MEASURE, off
 * everywhere else, checked by ci.yml): demo accounts filled with made-up messages, the place to start on, and times in the log.
 */
object Measure {
    val on: Boolean get() = BuildConfig.MEASURE
    private const val TAG = "measure"
    /** The place the app starts on. */
    @Volatile var place: ShellState.Place? = null
        private set

    fun take(intent: Intent?, state: AppState, launch: (suspend () -> Unit) -> Unit) {
        if (!on || intent == null) return
        place = intent.getStringExtra("place")?.let { p -> ShellState.Place.entries.firstOrNull { it.name == p } }
        val seed = intent.getStringExtra("seed") ?: return
        val sizes = seed.split(",").mapNotNull { it.toIntOrNull() }
        launch {
            state.demoAccounts(sizes.indices.map { "Person ${it + 1}" }) { s, i -> fill(s, sizes[i]) }
            Log.i(TAG, "SEEDED ${sizes.joinToString("+")}")
        }
    }

    @Volatile private var tapped: Pair<ShellState.Place, Long>? = null
    fun tapped(p: ShellState.Place) { if (on) tapped = p to SystemClock.uptimeMillis() }
    /** The first frame of a place is on its way to the screen. */
    fun shown(p: ShellState.Place) {
        val (q, t) = tapped ?: return
        if (on && p == q) { tapped = null; Log.i(TAG, "TAP ${p.name} ms=${SystemClock.uptimeMillis() - t}") }
    }
    fun townShown(rows: Int, accounts: Int) {
        if (on) Log.i(TAG, "TOWN rows=$rows accounts=$accounts since_start_ms=${SystemClock.uptimeMillis() - android.os.Process.getStartUptimeMillis()}")
    }

    /** COUNT events over 90 days in the demo's own channels: six in ten messages, the rest replies and reactions, as a busy town. */
    private fun fill(s: Session, count: Int) {
        val w = s.world.value
        val channels = w.groups.filter { it.type == sh.belfry.core.model.ChannelType.CHANNEL }.map { it.id }.filter { w.maySee(it) }
        val who = listOf(Demo.maya, Demo.joris, Demo.aroha, Demo.sam, Demo.ines, Demo.kofi)
        val rnd = java.util.Random(7)
        val now = s.now()
        val said = ArrayList<Event>()
        val out = ArrayList<Event>()
        for (k in 0 until count) {
            val h = channels[rnd.nextInt(channels.size)]
            val at = now - 90 * 86_400L + k * (90 * 86_400L / count)
            val by = who[rnd.nextInt(who.size)]
            val on = said.lastOrNull { it.tag("h") == h }
            val r = rnd.nextInt(100)
            val e = if (r < 60 || on == null) EventTemplate(9, "Message $k: " + WORDS.take(4 + rnd.nextInt(WORDS.size - 4)).joinToString(" "), listOf(listOf("h", h)), at)
                else if (r < 80) EventTemplate(7, "👍", listOf(listOf("h", h), listOf("e", on.id), listOf("p", on.pubkey), listOf("k", "9")), at)
                else EventTemplate(1111, "Reply $k", listOf(listOf("h", h), listOf("E", on.id), listOf("K", "9"), listOf("e", on.id), listOf("k", "9")), at)
            val x = by.signNow(e)
            if (x.kind == 9) said.add(x)
            out.add(x)
            if (out.size == 500) { s.store.addEvents(out); out.clear() }
        }
        s.store.addEvents(out)
    }

    private val WORDS = ("the beds by the fence need water this week and somebody has to bring the long hose back from the hall before Friday because the " +
        "workshop wants it too and we still have to find out who has the key for the shed").split(" ")
}
