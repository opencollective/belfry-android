package sh.belfry.app

import sh.belfry.core.engine.Demo
import sh.belfry.core.engine.Session
import sh.belfry.core.outbox.OutboxItem
import sh.belfry.core.outbox.OutboxStatus
import sh.belfry.core.outbox.Target

/** A message of mine in the demo's general channel that did not go (UI-66): refused twice, held by the demo so it stays. */
object SendFailuresFixture {
    const val TEXT = "And I'll bring the extension cord too."
    const val ID = "local-not-sent"

    fun notSent(session: Session, error: String = "rate-limited: slow down") {
        // the demo's own refused message in general would be a second "Not sent" line: only ours here
        session.store.dropOutbox("local-demo-refused")
        session.store.putOutbox(
            OutboxItem(ID, Target.GROUPS, 9, TEXT, listOf(listOf("h", Demo.GENERAL), listOf("demo", "hold")), DemoShots.NOW - 120,
                status = OutboxStatus.FAILED, error = error, tries = 2),
        )
        session.demoAddEvents(emptyList())
    }
}
