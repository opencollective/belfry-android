package sh.belfry.core.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import sh.belfry.core.crypto.sha256Hex
import sh.belfry.core.dm.Outside
import sh.belfry.core.store.MemoryStore
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** An accepted message request never comes back because something else (a profile, belfry.json) was being read meanwhile. */
class OutsideDecisionTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var session: Session? = null

    @AfterTest fun tearDown() { session?.stop(); scope.cancel() }

    @Test fun anAcceptedRequestStaysAccepted() = runBlocking<Unit> {
        val s = Onboarding(MemoryVault(), MemoryStore(), OkHttpClient(), scope, clock = { 1_800_000_000 }, zone = ZoneOffset.UTC).demo()
        session = s
        s.settle()
        s.demoOutsideOn()
        val back = ArrayList<Int>()
        for (i in 1..150) {
            val key = sha256Hex("outside $i")
            s.demoOutside(key, "Hello $i")
            val others = List(4) { launch(Dispatchers.Default) { repeat(5) { s.outsideChanged() } } }
            s.outside.decide(key, Outside.State.ACCEPTED)
            s.outsideChanged()
            others.joinAll()
            if (s.dms.value.isRequest("x:$key")) back.add(i)
        }
        assertEquals(emptyList<Int>(), back, "accepted, yet asked again")
    }
}
