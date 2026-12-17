package sh.belfry.core.model

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import sh.belfry.core.crypto.Hex
import sh.belfry.core.nostr.obj
import sh.belfry.core.nostr.s

/**
 * The community's backdrop (UI-87; open-belfry/server docs/branding.md §2; Branding canvas branding/backdrop-*, approved
 * 16 Dec): what is behind the chat for everyone. The apps read belfry.json `branding.backdrop` = `GET /api/v1/backdrop`;
 * a steward saves it with `POST /api/v1/backdrop` ([BackdropDraft.body]). Phones never run a live page: they draw its
 * four forms (= the fallback picture); a video plays muted and looping, its still under less motion / low power.
 */
enum class BackdropKind(val wire: String, val title: String, val line: String) {
    DRAWING("drawing", "Belfry's drawing", "The pencil belfry and its town · default"),
    NONE("none", "None", "A plain background"),
    PICTURE("picture", "Picture", "JPEG, PNG or WebP"),
    VIDEO("video", "Video", "MP4 or WebM, plays muted, loops"),
    SVG("svg", "Drawing (SVG)", "Sharp at any size, may move"),
    LIVE("live", "Live page", "A web page that reacts to what happens here");

    /** Kinds with files. */
    val files: Boolean get() = this != DRAWING && this != NONE

    companion object {
        fun of(s: String?): BackdropKind? = entries.firstOrNull { it.wire == s }
    }
}

/** One of the four forms: `light.wide`, `light.tall`, `dark.wide`, `dark.tall`. */
enum class BackdropSlot(val wire: String, val dark: Boolean, val tall: Boolean, val label: String) {
    LIGHT_WIDE("light.wide", false, false, "Light · wide"),
    LIGHT_TALL("light.tall", false, true, "Light · tall"),
    DARK_WIDE("dark.wide", true, false, "Dark · wide"),
    DARK_TALL("dark.tall", true, true, "Dark · tall");

    val mode: String get() = if (dark) "dark" else "light"
    val shape: String get() = if (tall) "tall" else "wide"

    companion object {
        fun of(dark: Boolean, tall: Boolean): BackdropSlot = entries.first { it.dark == dark && it.tall == tall }
        fun of(s: String?): BackdropSlot? = entries.firstOrNull { it.wire == s }

        /**
         * Where a missing form comes from (§2.2): the same form, the same mode's other form, the other mode's same form,
         * the other mode's other form.
         */
        fun order(want: BackdropSlot): List<BackdropSlot> = listOf(
            want, of(want.dark, !want.tall), of(!want.dark, want.tall), of(!want.dark, !want.tall),
        )
    }
}

/** A file on the belfry's Blossom. AUTO: made from FROM; VEIL: the black layer's opacity to draw over it. */
data class BackdropFile(
    val url: String,
    val sha256: String,
    val type: String = "",
    val size: Long = 0,
    val w: Int = 0,
    val h: Int = 0,
    val auto: Boolean = false,
    val from: BackdropSlot? = null,
    val veil: Double = 0.0,
    val name: String = "",
) {
    val video: Boolean get() = type.startsWith("video/")

    fun toJson(): JsonObject = buildJsonObject {
        put("url", JsonPrimitive(url)); put("sha256", JsonPrimitive(sha256))
        if (type.isNotEmpty()) put("type", JsonPrimitive(type))
        if (size > 0) put("size", JsonPrimitive(size))
        if (w > 0) put("w", JsonPrimitive(w))
        if (h > 0) put("h", JsonPrimitive(h))
        if (auto) put("auto", JsonPrimitive(true))
        if (from != null) put("from", JsonPrimitive(from.wire))
        if (veil > 0) put("veil", JsonPrimitive(veil))
        if (name.isNotEmpty()) put("name", JsonPrimitive(name))
    }

    companion object {
        private val URL = Regex("^https://[^\\s\"<>]+$")

        /** Field by field: an https address and a 64-hex sha256, or nothing. */
        fun parse(o: JsonObject?): BackdropFile? {
            if (o == null) return null
            val url = o.s("url")?.trim()?.takeIf { it.length <= 2000 && URL.matches(it) } ?: return null
            val sha = o.s("sha256")?.trim()?.lowercase()?.takeIf(Hex::isKey) ?: return null
            fun num(k: String): Long? = (o[k] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
            return BackdropFile(
                url = url, sha256 = sha,
                type = o.s("type")?.trim()?.lowercase()?.take(60).orEmpty(),
                size = num("size")?.coerceAtLeast(0) ?: 0,
                w = num("w")?.toInt()?.coerceIn(0, 100_000) ?: 0,
                h = num("h")?.toInt()?.coerceIn(0, 100_000) ?: 0,
                auto = (o["auto"] as? JsonPrimitive)?.content == "true",
                from = BackdropSlot.of(o.s("from")),
                veil = ((o["veil"] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull ?: 0.0).coerceIn(0.0, 1.0),
                name = o.s("name")?.trim()?.take(120).orEmpty(),
            )
        }
    }
}

data class Backdrop(
    val kind: BackdropKind = BackdropKind.DRAWING,
    /** The steward who set it (a key: show the name, never the key) and when. */
    val by: String? = null,
    val at: Long? = null,
    /** Every form, filled (the answer fills them; [filled] does the same for what this device made). */
    val forms: Map<BackdropSlot, BackdropFile> = emptyMap(),
    /** Video and live: the still / the picture phones show. */
    val fallback: BackdropFile? = null,
    /** Live: the page (never run on a phone). */
    val page: BackdropFile? = null,
) {
    /** Belfry's own drawing (no pencil town on Android anyway: nothing of Belfry's is drawn with an own backdrop, §2.7). */
    val own: Boolean get() = kind != BackdropKind.DRAWING

    /** What a phone draws for this mode and shape; null = nothing (drawing, none). */
    fun form(dark: Boolean, tall: Boolean): BackdropFile? = if (!kind.files) null else forms[BackdropSlot.of(dark, tall)]

    /** The still for a video (less motion, low power), else the form itself. */
    fun still(dark: Boolean, tall: Boolean): BackdropFile? {
        val f = form(dark, tall) ?: return null
        if (!f.video) return f
        val s = fallback ?: return null
        return s.copy(veil = f.veil)
    }

    /** The Backdrop row's value on Branding (board branding/backdrop-row). */
    val summary: String get() = when (kind) {
        BackdropKind.PICTURE, BackdropKind.SVG -> kind.title + " · light and dark"
        else -> kind.title
    }

    fun toJson(): JsonObject = buildJsonObject {
        put("kind", JsonPrimitive(kind.wire))
        if (by != null) put("by", JsonPrimitive(by))
        if (at != null) put("at", JsonPrimitive(at))
        if (kind.files) {
            for (mode in listOf("light", "dark")) put(mode, buildJsonObject {
                for (s in BackdropSlot.entries.filter { it.mode == mode }) forms[s]?.let { put(s.shape, it.toJson()) }
            })
            put("fallback", fallback?.toJson() ?: JsonNull)
            put("page", page?.toJson() ?: JsonNull)
        }
    }

    companion object {
        val DRAWING = Backdrop()

        /** The veil over a light file drawn in dark mode (§2.2). */
        const val DARK_VEIL = 0.45

        /**
         * The answer's shape (§2.3). A backdrop missing a required part reads as Belfry's drawing (never half of one):
         * a kind with files needs a form; video and live a fallback; live a page. Forms the answer leaves out are
         * made here by the server's own rule ([filled]).
         */
        fun parse(e: JsonElement?): Backdrop {
            val o = e.obj() ?: return DRAWING
            val kind = BackdropKind.of(o.s("kind")) ?: return DRAWING
            val by = o.s("by")?.trim()?.lowercase()?.takeIf(Hex::isKey)
            val at = (o["at"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull?.takeIf { it > 0 }
            if (!kind.files) return Backdrop(kind, by, at)
            val forms = HashMap<BackdropSlot, BackdropFile>()
            for (s in BackdropSlot.entries) BackdropFile.parse(o[s.mode].obj()?.get(s.shape).obj())?.let { forms[s] = it }
            val fallback = BackdropFile.parse(o["fallback"].obj())
            val page = BackdropFile.parse(o["page"].obj())
            if (forms.isEmpty()) return DRAWING
            if ((kind == BackdropKind.VIDEO || kind == BackdropKind.LIVE) && fallback == null) return DRAWING
            if (kind == BackdropKind.LIVE && page == null) return DRAWING
            return Backdrop(kind, by, at, filled(forms), fallback, page)
        }

        /** Every form from those given (own ones kept), each missing one marked auto, `from`, and its veil (§2.2). */
        fun filled(own: Map<BackdropSlot, BackdropFile>): Map<BackdropSlot, BackdropFile> {
            val mine = own.filterValues { !it.auto }.ifEmpty { own }
            if (mine.isEmpty()) return emptyMap()
            return BackdropSlot.entries.associateWith { want ->
                mine[want]?.takeIf { !it.auto }?.copy(auto = false, from = null, veil = 0.0)
                    ?: run {
                        val src = BackdropSlot.order(want).first { mine[it] != null }
                        val f = own[want]?.takeIf { it.auto } ?: mine.getValue(src)
                        f.copy(auto = true, from = src, veil = if (want.dark && !src.dark) DARK_VEIL else 0.0)
                    }
            }
        }
    }
}

/**
 * What the steward is putting together on the kind's screen: the files they added (each `null` = auto). Uploading is
 * the app's; [body] is `POST /api/v1/backdrop`'s JSON, the whole state each time (§2.4).
 */
data class BackdropDraft(
    val kind: BackdropKind,
    val own: Map<BackdropSlot, BackdropFile> = emptyMap(),
    val fallback: BackdropFile? = null,
    val page: BackdropFile? = null,
) {
    /** The first file the steward adds (the big tile): light · wide when there, else the first own one. */
    val main: BackdropSlot? get() = BackdropSlot.LIGHT_WIDE.takeIf { own[it] != null } ?: BackdropSlot.entries.firstOrNull { own[it] != null }

    /** The four as everyone will see them. */
    val preview: Map<BackdropSlot, BackdropFile> get() = Backdrop.filled(own)

    /** Save is offered once the kind has what it needs (§2.4's `missing`). */
    val ready: Boolean get() = when (kind) {
        BackdropKind.DRAWING, BackdropKind.NONE -> true
        BackdropKind.PICTURE, BackdropKind.SVG -> own.isNotEmpty()
        BackdropKind.VIDEO -> own.isNotEmpty() && fallback != null
        BackdropKind.LIVE -> page != null && fallback != null
    }

    fun body(clientId: String?): JsonObject = buildJsonObject {
        put("kind", JsonPrimitive(kind.wire))
        if (kind.files) {
            // live: its four forms are the fallback picture; only the fallback and the page are sent
            val forms = if (kind == BackdropKind.LIVE) emptyMap() else own
            for (mode in listOf("light", "dark")) put(mode, buildJsonObject {
                for (s in BackdropSlot.entries.filter { it.mode == mode }) put(s.shape, forms[s]?.let { sha(it) } ?: JsonNull)
            })
            put("fallback", fallback?.let { sha(it) } ?: JsonNull)
            put("page", page?.let { buildJsonObject { put("sha256", JsonPrimitive(it.sha256)); if (it.name.isNotEmpty()) put("name", JsonPrimitive(it.name)) } } ?: JsonNull)
        }
        if (clientId != null) put("client_id", JsonPrimitive(clientId))
    }

    private fun sha(f: BackdropFile) = buildJsonObject { put("sha256", JsonPrimitive(f.sha256)) }

    /** What the demo's belfry answers (and what this device shows until the belfry's answer comes). */
    fun saved(by: String?, at: Long): Backdrop = when (kind) {
        BackdropKind.DRAWING, BackdropKind.NONE -> Backdrop(kind, by, at)
        BackdropKind.LIVE -> Backdrop(kind, by, at, Backdrop.filled(mapOf(BackdropSlot.LIGHT_WIDE to fallback!!)), fallback, page)
        else -> Backdrop(kind, by, at, Backdrop.filled(own), fallback, null)
    }

    companion object {
        /** The draft that edits what is set now (only the files the steward added themselves). */
        fun of(b: Backdrop, kind: BackdropKind = b.kind): BackdropDraft =
            if (kind != b.kind) BackdropDraft(kind)
            else BackdropDraft(kind, b.forms.filterValues { !it.auto }.takeIf { kind != BackdropKind.LIVE } ?: emptyMap(), b.fallback, b.page)
    }
}

/** Every word of the backdrop's screens (boards branding/backdrop-kind, -picture, -video, -live, -preview, -saving). */
object BackdropText {
    const val TITLE = "Backdrop"
    const val KIND_LEAD = "Behind the town on a laptop and behind empty screens on phones. Everyone here sees it, on the web, iPhone and Android."
    const val KIND_FOOT = "Pick one, then add the file on the next screen."
    const val PICTURE_LEAD = "Add one picture. Belfry makes the other three from it; change any of them if you like."
    const val SVG_LEAD = "Add one drawing. Belfry makes the other three from it; change any of them if you like."
    const val VIDEO_LEAD = "It plays muted and loops. Where people asked for less motion, or the battery is low, the still shows instead."
    const val LIVE_LEAD = "A web page behind the chat that reacts to what happens in open channels: a bird for each new message, a lantern when someone joins."
    const val YOURS = "Yours"
    const val MADE = "Made from it"
    const val AUTO = "Auto"
    const val CUSTOMIZE = "Customize"
    const val BACK_TO_AUTO = "Back to auto"
    const val REPLACE = "Replace"
    const val REMOVE = "Remove"
    const val CHANGE = "Change"
    const val ADD_PICTURE = "Add a picture"
    const val ADD_DRAWING = "Add a drawing"
    const val ADD_VIDEO = "Add a video"
    const val ADD_PAGE = "Add the page"
    const val PICTURE_FOOT = "Tall ones keep the bottom and the middle; dark ones are dimmed. 1600 × 1000 or more, 5 MB at most."
    const val SVG_FOOT = "Tall ones keep the bottom and the middle; dark ones are dimmed. 1 MB at most, no scripts or links."
    const val PREVIEW = "Preview"
    const val PREVIEW_LINE = "Phone and laptop, light and dark"
    const val PREVIEW_LEAD = "What everyone will see. The bottom of each picture stays; the top and sides are cut to fit."
    const val PHONE = "Phone"
    const val LAPTOP = "Laptop"
    const val SAVE = "Save"
    const val SAVING = "Saving…"
    const val SAVED = "Saved. Everyone sees the new backdrop the next time their app checks in."
    const val STILL = "Still"
    const val STILL_LINE = "From the first second"
    const val DARK_MODE = "Dark mode"
    const val DARK_SAME = "Same video, dimmed"
    const val DARK_OWN = "Its own video"
    const val PAGE = "Page"
    const val PHONES = "Phones, and if it fails"
    const val SHOW_PICTURE = "Show this picture"
    const val SHOW_PICTURE_LINE = "Also for less motion and low power"
    val LIVE_GETS = listOf(
        "Open channels only: what happened, where, who and when",
        "Light or dark, and the screen size",
        "Never message text, direct messages or private groups",
        "No internet; can't post or act as anyone; no clicks reach it",
    )
    const val UPLOADING = "Uploading…"

    /** "Yours · light, wide". */
    fun yours(s: BackdropSlot): String = "$YOURS · ${s.mode}, ${s.shape}"

    /** "16 Dec · Sam Rivera". */
    fun setLine(at: Long?, name: String?): String? {
        if (at == null) return null
        val day = java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.ENGLISH)
            .format(java.time.Instant.ofEpochSecond(at).atZone(java.time.ZoneOffset.UTC))
        return if (name.isNullOrBlank()) day else "$day · $name"
    }

    /** "0:24". */
    fun duration(ms: Long): String { val s = (ms + 500) / 1000; return "${s / 60}:${(s % 60).toString().padStart(2, '0')}" }

    // limits the app checks before uploading (§2.1; the server checks again)
    const val PICTURE_MAX = 5L * 1024 * 1024
    const val VIDEO_MAX = 20L * 1024 * 1024
    const val VIDEO_MAX_MS = 30_000L
    const val SVG_MAX = 1L * 1024 * 1024
    const val PAGE_MAX = 1L * 1024 * 1024
    const val TOO_BIG = "This file is too large."
    const val TOO_LONG = "This video is longer than 30 seconds."
    const val WRONG_TYPE = "This kind of file can't be used here."

    /** The belfry's refusals (§2.4) in our words. */
    val ERRORS = mapOf(
        "not_admin" to "Only the belfry's stewards change its backdrop.",
        "not_uploaded" to "A file did not reach the belfry. Add it again.",
        "in_progress" to "Still saving. Try again in a moment.",
        "missing" to "Something is missing: add the file first.",
        "too_large" to TOO_BIG,
        "wrong_type" to WRONG_TYPE,
        "unsafe_svg" to "This drawing has scripts or links, so it can't be used.",
        "unsafe_page" to "This page loads things from elsewhere, so it can't be used.",
        "blossom" to "The belfry's file store is not answering. Try again later.",
        "no_key" to "The belfry can't save its profile just now. Try again later.",
        "invalid" to "The belfry did not take this. Try again.",
        "invalid_json" to "The belfry did not take this. Try again.",
    )

    /** First bytes → the type the server will accept (§2.1: by first bytes, never the name). Null = not one of ours. */
    fun sniff(b: ByteArray): String? {
        fun at(i: Int, vararg v: Int) = b.size >= i + v.size && v.indices.all { (b[i + it].toInt() and 0xff) == v[it] }
        return when {
            at(0, 0xff, 0xd8, 0xff) -> "image/jpeg"
            at(0, 0x89, 0x50, 0x4e, 0x47) -> "image/png"
            at(0, 0x52, 0x49, 0x46, 0x46) && at(8, 0x57, 0x45, 0x42, 0x50) -> "image/webp"
            at(4, 0x66, 0x74, 0x79, 0x70) -> "video/mp4"
            at(0, 0x1a, 0x45, 0xdf, 0xa3) -> "video/webm"
            else -> {
                val head = String(b, 0, minOf(b.size, 1024), Charsets.UTF_8).trimStart('﻿').trimStart().lowercase()
                when {
                    head.startsWith("<svg") || (head.startsWith("<?xml") && "<svg" in head) -> "image/svg+xml"
                    head.startsWith("<!doctype html") || head.startsWith("<html") -> "text/html"
                    else -> null
                }
            }
        }
    }
}
