package sh.belfry.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import sh.belfry.core.net.InviteLink
import sh.belfry.core.net.InviteScan

class ScanTest {
    private val token = "AbCdEfGhIjKlMnOpQrStUvWx_-12"

    @Test fun anInvitation() {
        assertEquals(InviteLink("belfry.sh", token), InviteScan.read("https://chat.belfry.sh/join/$token"))
        assertEquals(InviteLink("enspiral.eu", token), InviteScan.read("  https://chat.enspiral.eu/#/join/$token/\n"))
    }

    @Test fun anythingElse() {
        assertNull(InviteScan.read(null))
        assertNull(InviteScan.read(""))
        assertNull(InviteScan.read("hello"))
        assertNull(InviteScan.read("https://example.org/join/$token"))
        assertNull(InviteScan.read("http://chat.belfry.sh/join/$token"))
        assertNull(InviteScan.read("https://chat.belfry.sh/join/short"))
        assertNull(InviteScan.read("https://chat.belfry.sh/join/$token?next=https://evil.example"))
        assertNull(InviteScan.read("https://chat.belfry.sh@evil.example/join/$token"))
        assertNull(InviteScan.read("https://chat.evil.example/x/../join/$token#" + "a".repeat(600)))
        assertNull(InviteScan.read("javascript:alert(1)"))
        assertNull(InviteScan.read("WIFI:S:home;T:WPA;P:secret;;"))
        assertNull(InviteScan.read("https://chat.belfry.sh/events/abc"))
    }

    @Test fun aBelfrysHomepage() {
        // the lead, 2026-12-14: exactly https://chat.<domain>, with or without the slash; only the domain comes out
        assertEquals("belfry.sh", InviteScan.home("https://chat.belfry.sh/start"))
        assertEquals("belfry.sh", InviteScan.home("https://chat.belfry.sh/start/"))
        assertEquals("votc.commonshub.dev", InviteScan.home("https://chat.votc.commonshub.dev/start"))
        assertEquals("belfry.sh", InviteScan.home("https://chat.belfry.sh/"))
        assertEquals("belfry.sh", InviteScan.home("https://chat.belfry.sh"))
        assertEquals("enspiral.eu", InviteScan.home("  HTTPS://Chat.Enspiral.EU/\n"))
        for (t in listOf(null, "", "belfry.sh", "chat.belfry.sh", "http://chat.belfry.sh/", "https://belfry.sh/", "https://www.belfry.sh/",
            "https://chat.belfry.sh//", "https://chat.belfry.sh/#/", "https://chat.belfry.sh/?ref=qr", "https://chat.belfry.sh/#x",
            "https://chat.belfry.sh/join/$token",
            "https://chat.belfry.sh/START", "https://chat.belfry.sh/starts", "https://chat.belfry.sh/start/x", "https://chat.belfry.sh/start?x=1",
            "https://chat.belfry.sh/start//", "https://chat.belfry.sh/#/start", "https://chat.belfry.sh/start#x", "https://chat.belfry.sh@evil.example/", "https://chat.belfry.sh:8443/",
            "https://chat.localhost/", "https://chat." + "a".repeat(600) + ".sh/")) {
            assertNull(t, InviteScan.home(t))
        }
        // an invitation is still an invitation, never a homepage
        assertNull(InviteScan.read("https://chat.belfry.sh/"))
    }
}
