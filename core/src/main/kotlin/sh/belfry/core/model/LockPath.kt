package sh.belfry.core.model

/**
 * The lock sheets' path sketch (APPROVED 14 Dec, still; Messages v78 messages/outside-lock-sheet, e2e-lock-sheet; Inbound
 * e-mail v31 email/thread-lock-sheet, messages/email-lock-sheet; notes n-lockpath): one title, the path from them to you,
 * at most two short lines. Each stop says who can read it; a small lock on each stretch. The same drawing for every kind,
 * so they compare at a glance. Every word is here.
 */
object LockPath {
    enum class Kind { OUTSIDE, E2E, MAIL_TEAM, MAIL_CHANNEL, MAIL_OWN, AGENT }
    enum class Glyph { PHONE, RELAYS, BELFRY, DEVICES, MAIL, AGENT }
    /** Who can read it, at a stop: green "Can't read it", orange "Can read it" / "Reads it as it passes". */
    enum class Pill(val words: String, val reads: Boolean) {
        CANT_READ("Can't read it", false), CAN_READ("Can read it", true), READS_PASSING("Reads it as it passes", true),
        READS_TO_ANSWER("Reads it to answer", true)
    }

    /** One stop. KEY: "Holds your Nostr key." before SUB (the belfry of an outside conversation). HOT: highlighted (it reads). */
    data class Stop(val glyph: Glyph, val title: String, val sub: String? = null, val key: String? = null, val pill: Pill? = null) {
        val hot: Boolean get() = glyph == Glyph.BELFRY && pill?.reads == true
    }

    /** STOPS with a stretch between each two (EDGES.size == STOPS.size - 1), then LINE and a quieter LINE2. */
    data class Sheet(val kind: Kind, val title: String, val stops: List<Stop>, val edges: List<String>, val line: String, val line2: String?)

    const val THROUGH = "Through your belfry"
    const val E2E = "End-to-end encrypted"
    const val HOLDS_KEY = "Holds your Nostr key."
    /** The end-to-end sheet's last row (v79): opens the who-can-read screen. */
    const val SEE_WHO = "See who can read it"

    /** The belfry stop's title: "<community> Belfry"; a name that already ends in "Belfry" alone (never "… Belfry Belfry"). */
    fun belfryName(community: String): String {
        val n = community.trim().ifEmpty { return "Your belfry" }
        return if (n.split(Regex("\\s+")).last().equals("belfry", ignoreCase = true)) n else "$n Belfry"
    }

    /**
     * MSG-110: agents the belfry runs are among the people (the web's `agent` path): the readers are the people, the belfry and
     * each agent by its NAME, its model and provider under it, never readers of their own. MANY: a group, not me and it alone.
     */
    fun agents(community: String, agents: List<Pair<String, AgentModel?>>, many: Boolean): Sheet {
        val names = Reads.names(agents.map { it.first })
        val several = agents.size > 1
        return Sheet(
            Kind.AGENT, THROUGH,
            listOf(
                Stop(Glyph.DEVICES, if (many) "The devices of the people here" else "Your devices"),
                Stop(Glyph.BELFRY, belfryName(community), "and passes ${if (many) "the" else "your"} messages to ${if (several) "them" else "it"}.", key = "Runs $names", pill = Pill.READS_PASSING),
            ) + agents.map { (n, m) -> Stop(Glyph.AGENT, n, m?.words, pill = if (many) Pill.CAN_READ else Pill.READS_TO_ANSWER) },
            listOf("Encrypted") + agents.indices.map { i -> if (i == 0) "Encrypted on the way (HTTPS)" else "" },
            if (many) "Not end-to-end encrypted: $names ${if (several) "are" else "is"} here too." else "Not end-to-end encrypted: $names has to read it to answer.",
            if (many) "Only the people here see this conversation." else "No other member sees this conversation.",
        )
    }

    /** CHANNEL: the channel whose inbox keeps a team e-mail ("contact" → "#contact"). */
    fun of(kind: Kind, community: String, channel: String? = null): Sheet {
        val belfry = belfryName(community)
        return when (kind) {
            Kind.OUTSIDE -> Sheet(
                kind, THROUGH,
                listOf(
                    Stop(Glyph.PHONE, "Their Nostr app", "Damus, Primal or another"),
                    Stop(Glyph.RELAYS, "Public Nostr relays", "Keep it, encrypted", pill = Pill.CANT_READ),
                    Stop(Glyph.BELFRY, belfry, "Opens it, encrypts it again for your devices, keeps no copy.", key = HOLDS_KEY, pill = Pill.READS_PASSING),
                    Stop(Glyph.DEVICES, "Your devices"),
                ),
                listOf("Encrypted", "Encrypted", "Encrypted"),
                "Like e-mail, it's not end-to-end encrypted.", "Messages between members are.",
            )
            Kind.E2E -> Sheet(
                kind, E2E,
                listOf(
                    Stop(Glyph.DEVICES, "Their devices"),
                    Stop(Glyph.BELFRY, belfry, "Stores it and delivers it.", pill = Pill.CANT_READ),
                    Stop(Glyph.DEVICES, "Your devices"),
                ),
                listOf("Encrypted on their device", "Still encrypted"),
                "Only the devices in this conversation can read it.", "Each device has its own key. The belfry holds none.",
            )
            Kind.MAIL_TEAM -> Sheet(
                kind, THROUGH,
                listOf(
                    Stop(Glyph.MAIL, "Their mail server", pill = Pill.CAN_READ),
                    Stop(Glyph.BELFRY, belfry, keeps(channel), pill = Pill.CAN_READ),
                    Stop(Glyph.DEVICES, "Your team's devices"),
                ),
                listOf("Usually encrypted", "Encrypted"),
                "Like any e-mail, it's not end-to-end encrypted.", "Comments for the team never leave the belfry.",
            )
            // PRIV-55: a channel's inbox is read by every member of the belfry; only a private group's by its team alone
            Kind.MAIL_CHANNEL -> of(Kind.MAIL_TEAM, community, channel).let { s ->
                s.copy(kind = kind, stops = s.stops.dropLast(1) + Stop(Glyph.DEVICES, "Every member's devices"), line2 = "Comments never leave the belfry; every member can read them.")
            }
            Kind.AGENT -> agents(community, emptyList(), true) // (made by [agents], which knows them)
            Kind.MAIL_OWN -> Sheet(
                kind, THROUGH,
                listOf(
                    Stop(Glyph.MAIL, "Their mail server", pill = Pill.CAN_READ),
                    Stop(Glyph.BELFRY, belfry, "Encrypts it for your devices at once, keeps no copy.", pill = Pill.READS_PASSING),
                    Stop(Glyph.DEVICES, "Your devices"),
                ),
                listOf("Usually encrypted", "Encrypted"),
                "Like any e-mail, it's not end-to-end encrypted.", "Messages between members are.",
            )
        }
    }

    private fun keeps(channel: String?): String {
        val c = channel?.trim()?.removePrefix("#")?.takeIf { it.isNotEmpty() }
        return if (c != null) "Keeps it in #$c, like any channel message." else "Keeps it in the channel, like any channel message."
    }

    /** What the sheet says to TalkBack, in reading order. */
    fun spoken(s: Sheet): String = buildString {
        append(s.title).append(". ")
        s.stops.forEachIndexed { i, st ->
            append(st.title).append(". ")
            st.key?.let { append(it).append(' ') }
            st.sub?.let { append(it).append(". ") }
            st.pill?.let { append(it.words).append(". ") }
            s.edges.getOrNull(i)?.takeIf { it.isNotEmpty() }?.let { append(it).append(". ") }
        }
        append(s.line)
        s.line2?.let { append(' ').append(it) }
    }
}
