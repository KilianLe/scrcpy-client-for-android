package com.scrcpy.remote.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** Every ticket here is made up. */
class TicketsTest {
    private val today = LocalDate.of(2026, 12, 28)
    private val names = mapOf("FRPLY" to "Paris Gare de Lyon", "FRLPD" to "Lyon Part-Dieu")

    private fun code(size: Int = 21, step: Int = 3) = TicketCode.of(size) { x, y -> (x + y * 5) % step == 0 }!!

    private fun ticket(day: LocalDate, time: LocalTime? = null, title: String = "Paris", step: Int = 3): Ticket {
        val code = code(step = step)
        return Ticket(Tickets.idOf(code, day), title, "", day, time, code)
    }

    @Test fun theSquaresOfACodeSurviveTheTrip() {
        for (size in listOf(10, 21, 59, 177)) {
            val code = code(size)
            val read = TicketCode.decode(size, code.encode())!!
            assertEquals(code, read)
            assertTrue(read.isDark(0, 0))
            for (y in 0 until size) for (x in 0 until size) assertEquals((x + y * 5) % 3 == 0, read.isDark(x, y))
        }
        assertNull(TicketCode.of(9) { _, _ -> true })
        assertNull(TicketCode.of(178) { _, _ -> true })
        assertNull("another size", TicketCode.decode(22, code(21).encode()))
        assertNull(TicketCode.decode(21, "not base64!"))
    }

    @Test fun aFullListOfTicketsSurvivesTheTrip() {
        val large = TicketCode.of(177) { x, y -> x % 2 == y % 3 }!!
        val tickets = (1..Tickets.MAX_TICKETS).map {
            Ticket("0123456789abcde$it", "\uD83C\uDFB5".repeat(50), "\u00E9".repeat(100), today.plusDays(it.toLong()),
                if (it == 1) null else LocalTime.of(it, 5), large)
        }
        for (list in listOf(tickets, emptyList())) {
            val reply = RemoteReply("0123456789abcdef", RemoteStatus.TICKETS, tickets = list)
            assertEquals(reply, WatchRemoteProtocol.decodeReply(WatchRemoteProtocol.encodeReply(reply)))
        }
    }

    @Test fun brokenTicketsAreRefused() {
        val row = Tickets.formatRow(ticket(today, LocalTime.of(8, 4)))
        assertEquals(ticket(today, LocalTime.of(8, 4)), Tickets.parseRow(row))
        assertNull(Tickets.parseRow(row.replace("2026-12-28", "2026-02-30")))
        assertNull(Tickets.parseRow(row.replace("08:04", "8h04")))
        assertNull(Tickets.parseRow(row.replace("\tParis\t", "\t\t")))
        assertNull(Tickets.parseRow(row.replace("\t21\t", "\t99999\t")))
        assertNull(Tickets.parseRow(row.substringAfter('\t')))
        assertNull(Tickets.parseRow("../../x\t" + row.substringAfter('\t')))
    }

    @Test fun ticketsComeInTheOrderTheyAreNeeded() {
        val noon = LocalDateTime.of(2026, 12, 28, 12, 0)
        val yesterday = ticket(today.minusDays(1), LocalTime.of(22, 0))
        val evening = ticket(today, LocalTime.of(19, 0))
        val morning = ticket(today, LocalTime.of(8, 0), step = 4)
        val allDay = ticket(today, step = 5)
        val tomorrow = ticket(today.plusDays(1))
        val all = listOf(tomorrow, evening, yesterday, allDay, morning)
        assertEquals(listOf(morning, evening, allDay, tomorrow), Tickets.toCome(all, noon))
        assertTrue(Tickets.isToday(evening, noon))
        assertFalse(Tickets.isToday(tomorrow, noon))
        val night = LocalDateTime.of(2026, 12, 28, 2, 0)
        assertTrue("a night train", Tickets.isToday(yesterday, night))
        assertEquals(yesterday, Tickets.toCome(all, night).first())
        assertEquals(emptyList<Ticket>(), Tickets.kept(all, today.plusDays(9)))
    }

    @Test fun addingATicketAgainReplacesIt() {
        val first = ticket(today, title = "Paris")
        val again = first.copy(title = "Lyon")
        assertEquals(listOf(again), Tickets.add(listOf(first), again))
        assertNotEquals(first.id, ticket(today.plusDays(1)).id)
        val many = (0L..8L).fold(emptyList<Ticket>()) { list, day -> Tickets.add(list, ticket(today.plusDays(day))) }
        assertEquals(Tickets.MAX_TICKETS, many.size)
        assertEquals(today.plusDays(8), many.last().day)
    }

    private fun eTicket(day: String) = "i0CV" + "TESTPN" + "123456789" + "1911" + "01/02/1970" + "FRPLY" + "FRZZZ" +
        "06607" + day + "0011122233344455566" + "TESTSURNAME".padEnd(19) + "JEAN-TEST".padEnd(19) + "2" + "XX99" +
        "0".repeat(16)

    @Test fun anSncfCodeTellsItsJourney() {
        val facts = TicketReader.readCode(eTicket("04/01"), today, names::get)!!
        assertEquals("Paris Gare de Lyon", facts.from)
        assertEquals("the code itself when it has no name", "FRZZZ", facts.to)
        assertEquals("6607", facts.train)
        assertEquals("2", facts.travelClass)
        assertEquals("Jean-Test", facts.traveller)
        assertEquals("next year", LocalDate.of(2027, 1, 4), facts.day)
        assertEquals(LocalDate.of(2026, 12, 20), TicketReader.readCode(eTicket("20/12"), today, names::get)!!.day)
        assertNull(TicketReader.readCode(eTicket("30/02"), today, names::get)!!.day)
        assertNull("another code", TicketReader.readCode("i0CV", today, names::get))
        assertNull(TicketReader.readCode("https://example.com/" + "x".repeat(111), today, names::get))
    }

    @Test fun aRegionalCodeTellsItsJourney() {
        val fields = "00T1" + "1187" + "123456789" + "FRPLY" + "FRLPD" + " ".repeat(5) + " ".repeat(50) + "A" + "29122026" + "2" +
            "XX99" + "BILLET JOUR".padEnd(20) + "TESTSURNAME".padEnd(19) + "ANNE".padEnd(19)
        val facts = TicketReader.readCode(("2200".padEnd(260, '\u00E9') + fields).padEnd(686), today, names::get)!!
        assertEquals("Paris Gare de Lyon", facts.from)
        assertEquals("Lyon Part-Dieu", facts.to)
        assertEquals(LocalDate.of(2026, 12, 29), facts.day)
        assertEquals("BILLET JOUR", facts.product)
        assertEquals("Anne", facts.traveller)
    }

    @Test fun thePrintedTextAddsTheHourAndTheSeat() {
        val facts = TicketReader.readText(
            "Votre billet\nLundi 4 janvier 2027\n08h04 Paris Gare de Lyon\nTGV INOUI 6607 - Voiture 12 Haut - Place 34\n10h02 Lyon",
            today,
        )
        assertEquals(LocalTime.of(8, 4), facts.time)
        assertEquals(LocalDate.of(2027, 1, 4), facts.day)
        assertEquals("12", facts.coach)
        assertEquals("34", facts.seat)
        val other = TicketReader.readText("N\u00E9 le 3 ao\u00FBt 1980\n1er f\u00E9vrier \u00E0 14:05\nVOITURE 5 - PLACE 6", today)
        assertEquals("not a date of birth", LocalDate.of(2027, 2, 1), other.day)
        assertEquals(LocalTime.of(14, 5), other.time)
        assertEquals("5" to "6", other.coach to other.seat)
        assertEquals(TicketFacts(), TicketReader.readText("Rien ici", today))
    }
}
