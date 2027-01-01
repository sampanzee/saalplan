package de.sampanzee.saalplan

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/** Alle Namen sind erfunden. */
class PlanTest {
    private val d = LocalDate.of(2027, 1, 4)
    private fun day(notes: List<String>, saal: String = "Saal 1", dkf: List<String> = listOf("Fuchs")) = DayPlan(d, notes, listOf(
        Section("DKH Dienste", listOf(Cell("Hintergrund 2333", listOf("Adler")), Cell("Geb 3983/3984", listOf("Dachs", "Wolf")))),
        Section("DKH Haus A", listOf(Cell("OP Koord", listOf("Biber")), Cell(saal, listOf("Muster")), Cell("Saal 9", listOf("Muster L")))),
        Section("DKF Dienste", listOf(Cell("Hintergrund", listOf("Igel")))),
        Section("DKF Haus B", listOf(Cell("OP Koord", listOf("Hase")), Cell("Saal 3", dkf))),
        Section("NEF/ITW", listOf(Cell("NEF3", listOf("Luchs")))),
        Section("Sekretariat", listOf(Cell("DKH", listOf("Reh A"))))))
    private val open = "Tagesplan wurde noch nicht verschickt!"
    private val both = "Tagesplan wurde um 14:49 (DKH) und 13:27 (DKF) verschickt."
    private val onlyF = "Tagesplan DKF wurde um 13:27 verschickt. DKH fehlt noch!"

    @Test fun datum() {
        assertEquals(d, Plan.parseDate("Montag, 4. Januar 2027"))
        assertEquals(LocalDate.of(2027, 3, 1), Plan.parseDate("1. März 2027"))
    }
    @Test fun verschickt() {
        assertEquals(setOf("DKH", "DKF"), Plan.sentHouses(listOf(both)))
        assertEquals(setOf("DKF"), Plan.sentHouses(listOf(onlyF)))
        assertEquals(setOf("DKH"), Plan.sentHouses(listOf("Tagesplan DKH wurde um 14:49 verschickt. DKF fehlt noch!")))
        assertEquals(emptySet<String>(), Plan.sentHouses(listOf(open)))
        assertEquals(setOf("DKF"), Plan.sentHouses(listOf("Fortbildung", onlyF)))
    }
    @Test fun meldung() {
        val e = Plan.entryFor(day(listOf(both, "Wolf erst DKF, dann Henrike; Fortbildung 15 Uhr")), "Muster")
        assertEquals("04.01. Saal 1 ✓", Plan.title(e))
        assertEquals("Haus: DKH\nKoordinator: Biber\nHintergrund: Adler\nFortbildung 15 Uhr", Plan.body(e, Kind.FIRST, null))
    }
    @Test fun namen() {
        assertNull(Plan.matchName("Muster L", "Muster"))
        assertNull(Plan.matchName("Mustermann", "Muster"))
        assertNull(Plan.matchName("Muster-Hase", "Muster"))
        assertEquals("", Plan.matchName("muster", "Muster"))
        assertEquals("ab 10", Plan.matchName("Muster ab 10", "Muster"))
        assertEquals("", Plan.matchName("Muster L", "Muster L"))
    }
    @Test fun vorlaeufigDannBestaetigt() {
        val a = Plan.entryFor(day(listOf(open)), "Muster")
        assertEquals("04.01. Saal 1 (vorläufig)", Plan.title(a))
        assertEquals(Kind.FIRST, Plan.decide(null, a, true))
        assertEquals(Kind.NONE, Plan.decide(null, a, false))
        val al = Plan.alertedFrom(a)
        // Nur das andere Haus verschickt: keine zweite Meldung
        assertEquals(Kind.SILENT, Plan.decide(al, Plan.entryFor(day(listOf(onlyF)), "Muster"), true))
        assertEquals(Kind.CONFIRMED, Plan.decide(al, Plan.entryFor(day(listOf(both)), "Muster"), true))
        val c = Plan.entryFor(day(listOf(both), "Saal 5"), "Muster")
        assertEquals(Kind.CHANGED, Plan.decide(al, c, true))
        assertTrue(Plan.body(c, Kind.CHANGED, al.label).startsWith("GEÄNDERT, vorher: Saal 1"))
        // Danach ruhig, spaetere Aenderung wieder laut
        assertEquals(Kind.SILENT, Plan.decide(Plan.alertedFrom(c), c, true))
        assertEquals(Kind.CHANGED, Plan.decide(Plan.alertedFrom(c), Plan.entryFor(day(listOf(both), "Saal 6"), "Muster"), true))
        // Vorlaeufig geaendert: leise
        assertEquals(Kind.SILENT, Plan.decide(al, Plan.entryFor(day(listOf(open), "Saal 5"), "Muster"), true))
        // Aus dem Plan genommen
        assertEquals(Kind.CHANGED, Plan.decide(al, Plan.entryFor(day(listOf(both)), "Muster").copy(items = emptyList()), true))
    }
    @Test fun hauswechsel() {
        val e = Plan.entryFor(day(listOf(onlyF, "Muster erst DKF, dann DKH"), dkf = listOf("Muster")), "Muster")
        assertEquals("04.01. Saal 1 (vorläufig) + Saal 3 ✓", Plan.title(e))
        val b = Plan.body(e, Kind.FIRST, null)
        assertTrue(b, b.contains("Hintergrund: Igel") && b.contains("Muster erst DKF"))
        val f = Plan.entryFor(day(listOf(both, "Muster erst DKF, dann DKH"), dkf = listOf("Muster")), "Muster")
        assertEquals(Kind.CONFIRMED, Plan.decide(Plan.alertedFrom(e), f, true))
    }
    @Test fun wochenende() {
        val sa = LocalDate.of(2027, 1, 9)
        val a = Plan.entryFor(day(listOf(open)).copy(date = sa), "Wolf")
        assertEquals("Sa 09.01. Dienst Geb", Plan.title(a))
        assertEquals("laut Plan", a.state)
        assertEquals(Kind.FIRST, Plan.decide(null, a, true))
        val al = Plan.alertedFrom(a)
        assertEquals(Kind.SILENT, Plan.decide(al, a, true))
        // Ohne Versand muss eine Aenderung trotzdem laut sein
        assertEquals(Kind.CHANGED, Plan.decide(al, a.copy(items = listOf(Item("Dienst OP", "DKH", false))), true))
        assertEquals(Kind.CHANGED, Plan.decide(al, a.copy(items = emptyList()), true))
        assertEquals("vorläufig", Plan.entryFor(day(listOf(open)), "Wolf").state)
    }
    @Test fun intensiv() {
        val t = DayPlan(LocalDate.of(2027, 1, 9), listOf(open), listOf(
            Section("DKH Dienste", listOf(Cell("ITS 2737", listOf("Dachs")))),
            Section("DKH Haus A", listOf(Cell("ITS", listOf("Muster"))))))
        val e = Plan.entryFor(t, "Muster")
        assertEquals("Sa 09.01. Intensiv früh", Plan.title(e))
        assertEquals("Laut Plan\nHaus: DKH", Plan.body(e, Kind.FIRST, null))
        assertEquals("Dienst ITS", Plan.entryFor(t, "Dachs").label)
    }
    @Test fun widget() {
        val mon = Plan.entryFor(day(listOf(both)), "Muster") // 04.01., hat Dienst
        val next = mon.copy(date = LocalDate.of(2027, 1, 5))
        fun at(h: Int) = LocalDateTime.of(2027, 1, 4, h, 0)
        // Frei heute, Dienst morgen: sofort der naechste Dienst
        assertEquals(next, Plan.forWidget(listOf(mon.copy(items = emptyList()), next), at(10)))
        // Dienst heute: bleibt bis 22 Uhr, dann der naechste
        assertEquals(mon, Plan.forWidget(listOf(mon, next), at(15)))
        assertEquals(next, Plan.forWidget(listOf(mon, next), at(22)))
    }
    @Test fun dienst() {
        val e = Plan.entryFor(day(listOf(both)), "Wolf")
        assertEquals("Dienst Geb", e.label)
        assertTrue(Plan.entryFor(day(listOf(both)), "Luchs").allFinal)
    }
    @Test fun zeiten() {
        assertEquals(d, Plan.nextWorkday(LocalDate.of(2026, 12, 31)))
        assertEquals(LocalDate.of(2027, 3, 30), Plan.nextWorkday(LocalDate.of(2027, 3, 25)))
        fun t(h: Int, m: Int) = LocalDateTime.of(2027, 1, 4, h, m)
        assertEquals(t(14, 0), Plan.nextCheck(t(9, 0), true))
        assertEquals(t(14, 15), Plan.nextCheck(t(14, 0), false))
        assertEquals(t(15, 0), Plan.nextCheck(t(14, 0), true))
        assertEquals(t(14, 0).plusDays(1), Plan.nextCheck(t(19, 50), false))
        val e = Plan.entryFor(day(listOf(both)), "Muster")
        assertEquals(e, Plan.forWidget(listOf(e), t(13, 0)))
        assertEquals(e, Plan.forWidget(listOf(e), t(15, 0)))
        assertEquals(e, Plan.forWidget(listOf(e), t(21, 59)))
        assertNull(Plan.forWidget(listOf(e), t(22, 0)))
    }
}
