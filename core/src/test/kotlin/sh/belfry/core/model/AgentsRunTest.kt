package sh.belfry.core.model

import sh.belfry.core.net.Community
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** MSG-110: never a double lock where the belfry holds a key; never a promise while that isn't known. */
class AgentsRunTest {
    private val me = "0".repeat(64)
    private val lou = "a".repeat(64)
    private val pip = "b".repeat(64)
    private val lina = "c".repeat(64)
    private val agent: (String) -> Boolean = { it == lou || it == pip }

    @Test fun whoCanRead() {
        val run = AgentsRun(setOf(lou))
        assertEquals(Reads.Belfry(listOf(lou)), Reads.of(listOf(me, lou), me, run, agent))
        assertEquals(Reads.Belfry(listOf(lou)), Reads.of(listOf(lina, me, lou, pip), me, run, agent), "one of them is enough, a group too")
        assertEquals(Reads.TheyAlone, Reads.of(listOf(me, pip), me, run, agent), "a member's own agent is not run by the belfry")
        assertEquals(Reads.TheyAlone, Reads.of(listOf(me, lina), me, run, agent))
        assertEquals(Reads.Unknown, Reads.of(listOf(me, pip), me, null, agent), "never read here: no promise with any agent")
        assertEquals(Reads.TheyAlone, Reads.of(listOf(me, lina), me, null, agent), "between people nothing changes")
        assertEquals(Reads.TheyAlone, Reads.of(listOf(me), me, null) { true }, "my notes")
    }

    @Test fun belfryJson() {
        val c = Community.parse("example.org", """{"agents_run":["$lou","not a key",5],"agents_run_models":{
            "$lou":{"model":"x","model_name":"Claude Haiku","provider":"OpenRouter"},"$pip":{"model_name":"Not run here"}}}""")
        assertEquals(AgentsRun(setOf(lou), mapOf(lou to AgentModel("Claude Haiku", "OpenRouter"))), c.agentsRun)
        assertEquals("Claude Haiku through OpenRouter", c.agentsRun!!.models[lou]!!.words)
        assertEquals(c.agentsRun, Community.fromJsonString(c.toJson().toString())!!.agentsRun, "kept for the next start")
        assertEquals(AgentsRun(emptySet()), Community.parse("example.org", "{}").agentsRun, "read, and it runs none")
        assertEquals(AgentsRun(emptySet()), Community.fromJsonString(Community.parse("example.org", "{}").toJson().toString())!!.agentsRun)
        // the defaults, and a copy kept by an older build: not known
        assertNull(Community.defaults("example.org").agentsRun)
        assertNull(Community.fromJsonString("""{"domain":"example.org","encrypted":"3"}""")!!.agentsRun)
        // words that would break a line are left out, not cut
        val odd = Community.parse("example.org", """{"agents_run":["$lou"],"agents_run_models":{"$lou":{"model_name":"Haiku","provider":"${"x".repeat(61)}"}}}""")
        assertEquals("Haiku", odd.agentsRun!!.models[lou]!!.words)
        val lines = Community.parse("example.org", """{"agents_run":["$lou"],"agents_run_models":{"$lou":{"model_name":"Hai\nku"}}}""")
        assertNull(lines.agentsRun!!.models[lou])
    }

    @Test fun theSheetAndTheWords() {
        val one = LockPath.agents("Riverside", listOf("Lou" to AgentModel("Claude Haiku", "OpenRouter")), many = false)
        assertEquals("Through your belfry", one.title)
        assertEquals(listOf("Your devices", "Riverside Belfry", "Lou"), one.stops.map { it.title })
        assertEquals("Claude Haiku through OpenRouter", one.stops[2].sub)
        assertEquals(LockPath.Pill.READS_TO_ANSWER, one.stops[2].pill)
        assertEquals("Not end-to-end encrypted: Lou has to read it to answer.", one.line)
        val two = LockPath.agents("Riverside", listOf("Lou" to null, "Ada" to null), many = true)
        assertEquals(two.stops.size - 1, two.edges.size)
        assertEquals("Not end-to-end encrypted: Lou and Ada are here too.", two.line)
        assertFalse("End-to-end encrypted" in LockPath.spoken(two))
        assertNull(Reads.empty(Reads.Unknown, many = false))
        assertEquals("Your belfry can read this group: it runs Lou.", Reads.belfryWords(listOf("Lou"), group = true))
    }
}
