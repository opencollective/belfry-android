package sh.belfry.core.engine

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.belfry.core.net.SessionInfo
import java.time.Instant
import java.time.ZoneOffset

/** UI-67: one name and one line for every row of my devices (Me › Devices, Who can read this). */
class MyDeviceTextTest {
    private val zone = ZoneOffset.UTC
    private val now = Instant.parse("2026-11-30T15:00:00Z").epochSecond
    private fun s(app: String = "Belfry", device: String? = null, last: String? = null, key: String? = null, chat: Boolean = true) =
        SessionInfo(app, device, "", "bk", "2026-11-01", last, key, chat)

    @Test fun theNameIsTheDeviceElseTheAppNeverADevice() {
        assertEquals("Pixel 8", MyDeviceText.name(s(device = " Pixel 8 "), true))
        assertEquals("Belfry", MyDeviceText.name(s(device = "  "), true))
        assertEquals(MyDeviceText.CHAT, MyDeviceText.name(s(app = "Chat"), true))
        assertEquals("Chat in a browser", MyDeviceText.name(s(app = "chat"), true))
        assertEquals(MyDeviceText.CHAT, MyDeviceText.name(s(app = ""), true))
        assertEquals(MyDeviceText.UNNAMED, MyDeviceText.name(s(app = "", chat = false), true))
        // a listed device with no session behind it
        assertEquals("A device this app can’t name", MyDeviceText.name(null, true))
        // /me/sessions not answered yet: no name (a placeholder bar)
        assertNull(MyDeviceText.name(s(device = "Pixel 8"), false))
        assertNull(MyDeviceText.name(null, false))
        for (x in listOf(s(), s(app = ""), s(app = "", chat = false), null)) assertFalse(MyDeviceText.name(x, true) == "A device")
    }

    /** ENC-112: "Chrome on Mac, on example.org"; kept for the next start as what it is. */
    @Test fun aWebsiteSignInSaysWhereItIs() {
        val w = SessionInfo("", "Chrome on Mac", "", "", "2026-11-01T00:00:00Z", null, "a".repeat(64), website = "example.org")
        assertEquals("Chrome on Mac, on example.org", MyDeviceText.name(w, true))
        assertEquals("A browser, on example.org", MyDeviceText.name(w.copy(device = ""), true))
        assertEquals(listOf(w), Kept.sessions(Kept.sessionsJson(listOf(w))))
    }

    @Test fun theLineIsLastSeenOrActiveOnly() {
        assertEquals("Active now", MyDeviceText.line(s(last = "2026-11-30T14:56:00Z"), true, now, zone))
        assertEquals("Active now", MyDeviceText.line(s(last = "2026-11-30T14:55:00Z"), true, now, zone)) // exactly 5 minutes
        assertEquals("Active now", MyDeviceText.line(s(last = "2026-11-30T15:02:00Z"), true, now, zone)) // a clock ahead
        assertEquals("Active 5 minutes ago", MyDeviceText.line(s(last = "2026-11-30T14:54:59Z"), true, now, zone))
        assertEquals("Active 12 minutes ago", MyDeviceText.line(s(last = "2026-11-30T14:48:00Z"), true, now, zone))
        assertEquals("Active 59 minutes ago", MyDeviceText.line(s(last = "2026-11-30T14:00:01Z"), true, now, zone))
        assertEquals("Active 1 hour ago", MyDeviceText.line(s(last = "2026-11-30T14:00:00Z"), true, now, zone))
        assertEquals("Active 2 hours ago", MyDeviceText.line(s(last = "2026-11-30T12:10:00Z"), true, now, zone))
        assertEquals("Active 15 hours ago", MyDeviceText.line(s(last = "2026-11-30T00:00:00Z"), true, now, zone))
        assertEquals("Active yesterday at 9:05", MyDeviceText.line(s(last = "2026-11-29T09:05:00Z"), true, now, zone))
        assertEquals("Active yesterday at 11:35 PM", MyDeviceText.line(s(last = "2026-11-29T23:35:00Z"), true, now, zone, h24 = false))
        assertEquals("Active 26 Nov at 23:35", MyDeviceText.line(s(last = "2026-11-26T23:35:00Z"), true, now, zone))
        assertEquals("Active 2 Oct at 18:30", MyDeviceText.line(s(last = "2026-10-02T18:30:00+00:00"), true, now, zone))
        assertEquals("Never used", MyDeviceText.line(s(last = null), true, now, zone))
        assertEquals(null, MyDeviceText.line(null, true, now, zone), "nothing is known of it")
        assertNull(MyDeviceText.line(s(last = "2026-11-30T14:56:00Z"), false, now, zone))
        assertFalse(MyDeviceText.line(s(last = "2026-10-02T18:30:00Z"), true, now, zone)!!.contains("Added"))
    }

    @Test fun whoCanReadCarriesEachDevicesSessionOrSaysNotKnownYet() {
        val here = "a1".repeat(32); val mac = "b2".repeat(32); val gone = "c3".repeat(32); val agent = "d4".repeat(32)
        val mine = MyDevices(listOf(here, mac, gone), listOf(agent), mapOf(here to 1L, mac to 2L, gone to 3L, agent to 4L), here)
        val sessions = listOf(s(device = "Pixel 8", key = here), s(app = "Chat", key = mac))
        val known = runBlocking { WhoCanRead.of(DemoEnc3View(myDevices = mine, mySessions = sessions), false, emptyList(), sessions) { it } }
        assertEquals(listOf("Pixel 8", "Chat in a browser", "A device this app can’t name", null), known.mine.map { it.name })
        assertTrue(known.mine[0].here)
        assertTrue(known.mine.last().agent)
        val notYet = WhoCanRead.of(DemoEnc3View(myDevices = mine, mySessions = null), false, emptyList(), null) { it }
        assertTrue(notYet.mine.none { it.known })
        assertTrue(notYet.mine.all { it.name == null })
        assertNull(runBlocking { DemoEnc3View(myDevices = mine, mySessions = null).sessions() })
    }
}
