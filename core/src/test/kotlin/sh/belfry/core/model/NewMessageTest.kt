package sh.belfry.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NewMessageTest {
    private fun p(account: String, id: String, name: String, kind: NewMessage.Kind = NewMessage.Kind.MEMBER) = NewMessage.Pick(account, if (account == "r") "Riverside" else "Hilltop", kind, id, name)
    private val ana = p("r", "1", "Ana Silva")
    private val ben = p("r", "2", "Ben Okafor")
    private val benToo = p("h", "3", "Ben Okafor")

    @Test fun whoCanWriteTogether() {
        fun stop(vararg l: NewMessage.Pick, may: Boolean = true) = NewMessage.stop(l.toList(), listOf(ana, ben, benToo)) { may }
        assertNull(stop(ana))
        assertNull(stop(ana, ben))
        assertEquals("You are a guest in Riverside and can’t make a group there.", stop(ana, ben, may = false)?.words)
        val across = stop(ana, benToo)!!
        assertEquals("Ana is in Riverside, Ben is in Hilltop. A group across communities isn’t possible yet.", across.words)
        assertEquals(benToo to ben, across.swap)
        assertEquals("An e-mail address can’t be added to a group yet.", stop(ana, p("r", "x@y.org", "x@y.org", NewMessage.Kind.MAIL))?.words)
    }

    @Test fun eachOpensItsConversation() {
        assertEquals("n:1", ana.conv)
        assertEquals("m:x@y.org", p("r", "x@y.org", "x@y.org", NewMessage.Kind.MAIL).conv)
    }
}
