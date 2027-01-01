package de.sampanzee.saalplan

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** Reine Auswertung des Plans, ohne Android. */
data class Cell(val title: String, val names: List<String>)
data class Section(val name: String, val cells: List<Cell>)
data class DayPlan(val date: LocalDate, val notes: List<String>, val sections: List<Section>) {
    val hasNames get() = sections.any { s -> s.cells.any { it.names.isNotEmpty() } }
}

data class Item(val label: String, val house: String?, val final: Boolean) {
    /** NEF/ITW haben kein Haus und gehen mit dem DKH-Plan heraus. */
    val sentWith get() = house ?: "DKH"
    val key get() = label + "@" + (house ?: "")
}
data class Lead(val house: String, val koord: String, val hintergrund: String)
data class Entry(
    val date: LocalDate,
    val items: List<Item>,
    val leads: List<Lead>,
    val ownNotes: List<String>,
    val notes: List<String>,
    val sent: Set<String>,
) {
    val allFinal get() = items.isNotEmpty() && items.all { it.final }
    /** Wochenende und Feiertag: Der Plan gilt, ohne dass er verschickt wird. */
    val noMail get() = sent.isEmpty() && !Plan.isWorkday(date)
    val state get() = when {
        items.isEmpty() -> ""
        allFinal -> "✓"
        noMail -> "laut Plan"
        items.none { it.final } -> "vorläufig"
        else -> "teils vorläufig"
    }
    val label get() = items.joinToString(" + ") { it.label }
    val houses get() = items.mapNotNull { it.house }.distinct().joinToString(" + ")
    val signature get() = (items.map { it.key }.sorted() + ownNotes).joinToString("|")
}

/** Der Stand, der zuletzt hoerbar gemeldet wurde. */
data class Alerted(val signature: String, val label: String, val relevant: Set<String>, val sent: Set<String>)

enum class Kind { NONE, SILENT, FIRST, CONFIRMED, CHANGED }

object Plan {
    const val ITS_EARLY = "Intensiv früh"
    val HOUSES = listOf("DKH", "DKF")
    val START: LocalTime = LocalTime.of(14, 0)
    val END: LocalTime = LocalTime.of(20, 0)
    // Wann das Widget vom heutigen auf den naechsten Dienst wechselt – spaet genug, dass der heutige Dienst sicher laeuft.
    val SWITCH: LocalTime = LocalTime.of(15, 0)
    private val MONTHS = listOf("januar", "februar", "märz", "april", "mai", "juni", "juli", "august", "september", "oktober", "november", "dezember")

    fun parseDate(s: String): LocalDate? {
        val m = Regex("(\\d{1,2})\\.\\s*(\\p{L}+)\\s+(\\d{4})").find(s) ?: return null
        val month = MONTHS.indexOf(m.groupValues[2].lowercase()) + 1
        if (month == 0) return null
        return runCatching { LocalDate.of(m.groupValues[3].toInt(), month, m.groupValues[1].toInt()) }.getOrNull()
    }

    /**
     * Moegliche Texte: "Tagesplan wurde um 14:49 (DKH) und 13:27 (DKF) verschickt.",
     * "Tagesplan DKH wurde um 14:49 verschickt. DKF fehlt noch!", "Tagesplan wurde noch nicht verschickt!"
     */
    fun sentHouses(notes: List<String>): Set<String> {
        val out = mutableSetOf<String>()
        for (n in notes.filter(::isStatus)) {
            Regex("\\d{1,2}:\\d{2}[^()]{0,8}\\((DKH|DKF)\\)").findAll(n).forEach { out += it.groupValues[1] }
            Regex("Tagesplan (DKH|DKF) wurde um \\d{1,2}:\\d{2}").findAll(n).forEach { out += it.groupValues[1] }
        }
        return out
    }
    private fun isStatus(n: String) = n.startsWith("Tagesplan", true) && n.contains("verschickt", true)

    /** Zusatz hinter dem Namen, oder null, wenn es nicht der Name ist. "Meier L" ist nicht "Meier". */
    fun matchName(entry: String, me: String): String? {
        val name = me.trim()
        if (name.isEmpty()) return null
        for (part in entry.split("/", ",", "+", "&", ";").map { it.trim() }) {
            if (!part.startsWith(name, ignoreCase = true)) continue
            val rest = part.substring(name.length)
            if (rest.isEmpty()) return ""
            if (rest[0].isLetterOrDigit() || rest[0] == '-') continue
            if (Regex("\\s+\\p{L}\\.?").matches(rest)) continue
            return rest.trim()
        }
        return null
    }

    private fun houseOf(section: String) = HOUSES.firstOrNull { section.trim().startsWith(it, true) }
    private val PHONE = Regex("\\s+(\\d{3,}(?:\\s*/\\s*\\d{3,})*)$")

    fun entryFor(day: DayPlan, me: String): Entry {
        val sent = sentHouses(day.notes)
        val items = mutableListOf<Item>()
        for (s in day.sections) for (c in s.cells) {
            val extra = c.names.firstNotNullOfOrNull { matchName(it, me) } ?: continue
            val house = houseOf(s.name)
            var label = c.title.replace(PHONE, "")
            if (s.name.contains("Dienste", true) && !label.contains("dienst", true)) label = "Dienst $label"
            // Tagbesetzung der Intensivstation im DKH; der Spaetdienst steht getrennt unter "DKH Dienste".
            else if (house == "DKH" && label == "ITS") label = ITS_EARLY
            if (extra.isNotEmpty()) label += " $extra"
            items += Item(label, house, (house ?: "DKH") in sent)
        }
        val leads = items.mapNotNull { it.house }.distinct().map { h ->
            val cells = day.sections.filter { houseOf(it.name) == h }.flatMap { it.cells }
            val k = cells.firstOrNull { it.title.startsWith("OP Koord", true) }
            val b = cells.firstOrNull { it.title.startsWith("Hintergrund", true) }
            Lead(h, k?.names.orEmpty().joinToString(", "), b?.names.orEmpty().joinToString(", "))
        }
        // Die Seite fasst mehrere Hinweise mit Semikolon zusammen.
        val texts = day.notes.filterNot(::isStatus).flatMap { it.split(";") }.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        fun has(text: String, name: String) = Regex("(?<![\\p{L}-])" + Regex.escape(name) + "(?![\\p{L}-])").containsMatchIn(text)
        val own = texts.filter { t -> me.isNotBlank() && has(t.lowercase(), me.trim().lowercase()) }
        val others = day.sections.flatMap { s -> s.cells.flatMap { it.names } }
            .map { it.replace(Regex("\\s+\\p{L}\\.?$"), "").trim() }.filter { it.length > 1 }.toSet()
        val general = texts.filter { t -> t !in own && others.none { has(t, it) } }
        return Entry(day.date, items, leads, own, general, sent)
    }

    fun decide(prev: Alerted?, e: Entry, preliminaryAllowed: Boolean): Kind {
        if (prev == null) return if (e.items.isNotEmpty() && (preliminaryAllowed || e.items.any { it.final })) Kind.FIRST else Kind.NONE
        val relevant = prev.relevant + e.items.map { it.sentWith }
        val changed = prev.signature != e.signature
        if (relevant.any { it in e.sent && it !in prev.sent }) return if (changed) Kind.CHANGED else Kind.CONFIRMED
        if (changed && (e.noMail || relevant.any { it in e.sent })) return Kind.CHANGED
        return Kind.SILENT
    }

    fun alertedFrom(e: Entry) = Alerted(e.signature, e.label, e.items.map { it.sentWith }.toSet(), e.sent)

    private val WD = listOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So")
    fun short(d: LocalDate) = "%02d.%02d.".format(d.dayOfMonth, d.monthValue)
    fun shortDay(d: LocalDate) = WD[d.dayOfWeek.value - 1] + " " + short(d)

    fun title(e: Entry): String {
        if (e.items.isEmpty()) return "${short(e.date)} nicht mehr im Plan"
        // Am Wochenende den Tag nennen: freitags kommen Samstag, Sonntag und Montag nebeneinander an.
        if (e.noMail) return "${shortDay(e.date)} ${e.label}"
        if (e.allFinal) return "${short(e.date)} ${e.label} ✓"
        if (e.items.none { it.final }) return "${short(e.date)} ${e.label} (vorläufig)"
        return short(e.date) + " " + e.items.joinToString(" + ") { it.label + if (it.final) " ✓" else " (vorläufig)" }
    }

    fun body(e: Entry, kind: Kind, before: String?): String {
        val l = mutableListOf<String>()
        if (kind == Kind.CONFIRMED) l += if (e.allFinal || e.items.isEmpty()) "Bestätigt" else "Teilweise bestätigt"
        if (kind == Kind.CHANGED) l += if (!before.isNullOrEmpty() && before != e.label) "GEÄNDERT, vorher: $before" else "GEÄNDERT"
        if (e.noMail && e.items.isNotEmpty()) l += "Laut Plan"
        l += e.ownNotes
        val many = e.leads.size > 1
        for (x in e.leads) {
            l += if (many) "${x.house}:" else "Haus: ${x.house}"
            if (x.koord.isNotEmpty()) l += "Koordinator: ${x.koord}"
            if (x.hintergrund.isNotEmpty()) l += "Hintergrund: ${x.hintergrund}"
        }
        l += e.notes
        return l.joinToString("\n")
    }

    // --- Tage und Zeiten ---
    fun easter(y: Int): LocalDate {
        val a = y % 19; val b = y / 100; val c = y % 100
        val d = b / 4; val e = b % 4; val f = (b + 8) / 25; val g = (b - f + 1) / 3
        val h = (19 * a + b - d - g + 15) % 30
        val i = c / 4; val k = c % 4
        val l = (32 + 2 * e + 2 * i - h - k) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val n = h + l - 7 * m + 114
        return LocalDate.of(y, n / 31, n % 31 + 1)
    }

    /** Werktag in Niedersachsen; Heiligabend und Silvester zaehlen als frei. */
    fun isWorkday(d: LocalDate): Boolean {
        if (d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY) return false
        if (d.monthValue * 100 + d.dayOfMonth in setOf(101, 501, 1003, 1031, 1224, 1225, 1226, 1231)) return false
        val o = easter(d.year)
        return d !in setOf(o.minusDays(2), o.plusDays(1), o.plusDays(39), o.plusDays(50))
    }

    fun nextWorkday(today: LocalDate): LocalDate {
        var d = today.plusDays(1)
        while (!isWorkday(d)) d = d.plusDays(1)
        return d
    }

    fun nextCheck(now: LocalDateTime, done: Boolean): LocalDateTime {
        val start = now.toLocalDate().atTime(START)
        if (now.isBefore(start)) return start
        val next = now.plusMinutes(if (done) 60 else 15)
        return if (next.isAfter(now.toLocalDate().atTime(END))) start.plusDays(1) else next
    }

    /**
     * Was das Widget zeigt: Ist heute Dienst, bleibt er bis SWITCH (15 Uhr, kurz nach dem spätesten Beginn) stehen, damit er
     * waehrend der Schicht nicht verschwindet. Danach, und an freien Tagen sofort, der naechste Dienst.
     */
    fun forWidget(all: List<Entry>, now: LocalDateTime): Entry? {
        val today = now.toLocalDate()
        val todayShift = all.firstOrNull { it.date == today && it.items.isNotEmpty() }
        if (todayShift != null && now.toLocalTime().isBefore(SWITCH)) return todayShift
        val from = if (todayShift != null || !now.toLocalTime().isBefore(SWITCH)) today.plusDays(1) else today
        return all.filter { it.items.isNotEmpty() && !it.date.isBefore(from) }.minByOrNull { it.date }
    }
}
