package sh.belfry.core.model

import java.text.Normalizer
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** An event's attendees as a file for its hosts (EV-119; the web's core/attendeescsv.ts, the same columns). It has e-mail addresses: made on tap, written only where the host saves it. */
object AttendeesCsv {
    private val STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    private val FORMULA = Regex("^(\\s*[=+\\-@]|[\\t\\r\\n])")
    private val RSVP = mapOf("accepted" to "Going", "tentative" to "Maybe", "declined" to "Can’t go")

    /** One cell. People write their names themselves: one a spreadsheet would run as a formula gets an apostrophe in front (OWASP). */
    fun cell(v: String): String {
        val s = if (FORMULA.containsMatchIn(v)) "'$v" else v
        return if (s.any { it in "\",;\r\n" }) "\"" + s.replace("\"", "\"\"") + "\"" else s
    }

    fun text(people: List<Attendee>, zone: ZoneId, nameOf: (String) -> String): String {
        val mail = people.any { it.email != null }
        val rows = listOf(listOfNotNull("Name", "E-mail".takeIf { mail }, "Ticket", "Answer", "Checked in")) + people.map { p ->
            listOfNotNull(
                p.name.ifEmpty { nameOf(p.pubkey) }, p.email.orEmpty().takeIf { mail }, p.ticketTitle, p.rsvp?.let { RSVP[it] ?: it }.orEmpty(),
                p.checkedIn?.let { STAMP.format(Instant.ofEpochSecond(it).atZone(zone)) }.orEmpty(),
            )
        }
        // the mark: Excel reads it as UTF-8
        return "﻿" + rows.joinToString("\r\n") { r -> r.joinToString(",") { cell(it) } } + "\r\n"
    }

    fun name(title: String): String = Normalizer.normalize(title.split(Regex("\\s+[·|–—]\\s+"))[0], Normalizer.Form.NFKD).replace(Regex("[^A-Za-z0-9_\\s-]"), "").trim()
        .replace(Regex("[\\s_]+"), "-").lowercase().take(60).ifEmpty { "event" } + "-attendees.csv"
}
