package sh.belfry.core.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** docs/imap.md §4: the status read field by field; belfry.json's `imap` turns the row on; a password never in toString. */
class MailClientsTest {
    private fun obj(s: String) = Json.parseToJsonElement(s).jsonObject

    @Test fun theStatusIsReadFieldByField() {
        val st = MailStatus.parse(obj("""{"available":true,"on":true,"address":"ana@belfry.sh","username":"",
            "server":{"host":"mail.belfry.sh","imap":{"port":993,"security":"tls"},"smtp":[{"port":465,"security":"tls"},{"port":587,"security":"starttls"}]},
            "passwords":[{"id":"p1","name":"iPhone Mail","created":1765843200,"last_used":null,"ready":true},{"name":"no id"},{"id":"p2","name":"","created":"2025-12-17T10:00:00Z"}],
            "folders":["garden@belfry.sh","not a folder",3]}"""))
        assertTrue(st.on)
        assertEquals("ana@belfry.sh", st.username, "an empty user name is the address")
        assertEquals("mail.belfry.sh", st.server?.host)
        assertEquals(listOf(465 to "tls", 587 to "starttls"), st.server?.smtp)
        assertEquals(listOf("p1", "p2"), st.passwords.map { it.id }, "a password without an id is dropped")
        assertEquals("Mail client", st.passwords[1].name)
        assertNull(st.passwords[0].lastUsed)
        assertEquals(1765843200L, st.since)
        assertEquals(listOf("garden@belfry.sh"), st.folders)
        assertEquals("SSL/TLS", MailServer.security("tls"))
        assertEquals("STARTTLS", MailServer.security("starttls"))
    }

    @Test fun offAndEmpty() {
        val st = MailStatus.parse(obj("""{"on":false,"address":"ana@belfry.sh"}"""))
        assertFalse(st.on)
        assertTrue(st.available)
        assertTrue(st.passwords.isEmpty())
        assertNull(st.server)
    }

    @Test fun belfryJsonImapTurnsItOn() {
        assertTrue(Community.parse("belfry.sh", obj("""{"imap":{"host":"mail.belfry.sh"}}""")).mailClients)
        assertFalse(Community.parse("belfry.sh", obj("""{"name":"x"}""")).mailClients)
        assertFalse(Community.parse("belfry.sh", obj("""{"imap":true}""")).mailClients)
        val c = Community.parse("belfry.sh", obj("""{"imap":{}}"""))
        assertTrue(Community.fromJsonString(c.toJsonString())!!.mailClients, "kept with the community")
    }

    @Test fun aNewPasswordNeverPrintsItsSecret() {
        val made = MailNewPassword("lark-moss-fern-tide", "p1", "Thunderbird", null)
        assertFalse(made.toString().contains("lark"))
    }

    @Test fun wordsAndNames() {
        assertEquals("That password doesn’t open your mailbox. Type one your mail clients already use.", MailClientsApi.WORDS["wrong_unlock"])
        assertEquals(60, MailClientsApi.clean("  " + "a".repeat(80)).length)
        assertTrue(MailClientText.fromMailClient(listOf(listOf("via", "mail-client"))))
        assertFalse(MailClientText.fromMailClient(listOf(listOf("via", "web"))))
        assertEquals("Sent from a mail client · as garden@belfry.sh", MailClientText.via("garden@belfry.sh"))
        assertEquals("Remove “iPhone Mail”?", MailClientText.removeTitle("iPhone Mail"))
    }
}
