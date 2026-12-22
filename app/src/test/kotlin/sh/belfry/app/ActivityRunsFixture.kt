package sh.belfry.app

import sh.belfry.core.engine.Demo
import sh.belfry.core.engine.Session
import sh.belfry.core.model.Actions
import sh.belfry.core.model.Draft
import sh.belfry.core.nostr.Event
import sh.belfry.core.nostr.EventTemplate
import sh.belfry.core.nostr.LocalSigner

/**
 * The boards channels/activity-folded … -react-folded in the demo's #garden (CH-85 / CH-86), the last half hour:
 * Maya makes four to-dos (a run), Sam answers, Tomás marks the four done (a run, with reactions on two of its lines),
 * then Aroha makes one more (a plain line, with a reaction).
 */
object ActivityRunsFixture {
    const val G = Demo.GARDEN
    val TITLES = listOf("Plant the garlic", "Sharpen the shears", "Weed the herb bed", "Fill the rain barrel")
    private val AT = DemoShots.NOW - 50 * 60

    lateinit var todos: List<Event>
    lateinit var done: List<Event>
    lateinit var shears: Event

    private fun post(by: LocalSigner, at: Long, d: Draft): Event = by.signNow(EventTemplate(d.kind, d.content, d.tags, at))

    fun add(session: Session) {
        val me = Demo.me()
        todos = TITLES.mapIndexed { i, t -> post(Demo.maya, AT + i * 20, Actions.addTask(G, t)) }
        val thanks = post(Demo.sam, AT + 5 * 60, Actions.postMessage(G, "Thanks Maya! I'll take the twine."))
        done = todos.mapIndexed { i, t -> post(Demo.tomas, AT + 15 * 60 + i * 60, Actions.taskAction(G, t.id, "done")) }
        shears = post(Demo.aroha, AT + 30 * 60, Actions.addTask(G, "Sharpen the big shears"))
        val reactions = listOf(
            post(Demo.aroha, AT + 40 * 60, Actions.react(G, done[0].id, Demo.tomas.pubkey, "🎉", kind = 2101)),
            post(me, AT + 40 * 60 + 5, Actions.react(G, done[0].id, Demo.tomas.pubkey, "🎉", kind = 2101)),
            post(Demo.maya, AT + 40 * 60 + 10, Actions.react(G, done[0].id, Demo.tomas.pubkey, "👏", kind = 2101)),
            post(me, AT + 41 * 60, Actions.react(G, done[2].id, Demo.tomas.pubkey, "👍", kind = 2101)),
            post(Demo.sam, AT + 42 * 60, Actions.react(G, shears.id, Demo.aroha.pubkey, "🎉", kind = 2100)),
        )
        session.demoAddEvents(todos + thanks + done + shears + reactions)
    }

    /** Two to-dos of Maya's: one given to everybody (Maya's line about it), one to Sam. */
    fun gave(session: Session) {
        val rules = post(Demo.maya, AT, Actions.addTask(G, "Read the new house rules"))
        val latch = post(Demo.maya, AT + 60, Actions.addTask(G, "Fix the gate latch"))
        session.demoAddEvents(listOf(rules, latch,
            post(Demo.maya, AT + 120, Actions.assignEverybody(G, rules.id)),
            post(Demo.maya, AT + 180, Actions.assignTask(G, latch.id, Demo.sam.pubkey, Demo.maya.pubkey)),
        ))
    }

    /** Five people let into #garden one after the other, as the belfry writes it. */
    val JOINED = listOf("Noor", "Emil", "Hana", "Luca", "Wren")
    fun joined(session: Session) = session.demoAddEvents(JOINED.mapIndexed { i, name ->
        val guest = LocalSigner((i + 1).toString().repeat(64))
        post(Demo.groups, AT + i * 60, Draft(sh.belfry.core.outbox.Target.GROUPS, 9000, tags = listOf(
            listOf("h", G), listOf("p", guest.pubkey, "member"), listOf("name", name), listOf("guest", "2099-12-31"), listOf("invited-by", Demo.maya.pubkey))))
    })
}
