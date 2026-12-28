package com.scrcpy.remote.watch

import java.text.Normalizer
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale

/** What a ticket says about its journey; empty or null for what it does not. */
data class TicketFacts(
    val from: String = "",
    val to: String = "",
    val train: String = "",
    val travelClass: String = "",
    val product: String = "",
    val traveller: String = "",
    val coach: String = "",
    val seat: String = "",
    val day: LocalDate? = null,
    val time: LocalTime? = null,
)

/**
 * Reads what SNCF writes in the code of its tickets, and next to it in their PDF. A code it does
 * not know is shown just as well: the user then writes what the ticket is for.
 */
object TicketReader {
    /** Tickets are sold months ahead, and may be added after the journey for a claim. */
    private const val PAST_DAYS = 60L
    private const val FUTURE_DAYS = 300L

    private const val E_TICKET_LENGTH = 131
    private const val REGIONAL_LENGTH = 686

    /** Where the signature ends. */
    private const val REGIONAL_TEXT = 260

    private val eTicketStart = Regex("i[0-9A-Z]CV")
    private val dayMonth = Regex("(\\d{2})/(\\d{2})")
    private val dayMonthYear = Regex("(\\d{2})(\\d{2})(\\d{4})")
    private val place = Regex(
        "\\b(?:voiture|coach)\\s*(\\d{1,3})\\b\\s*(?:haut|bas|upper deck|lower deck)?[\\s,-]*(?:place|seat)\\s*(\\d{1,3})\\b",
    )
    private val hours = listOf(
        Regex("(?<!\\d)([01]\\d|2[0-3])h([0-5]\\d)(?!\\d)"),
        Regex("(?<![\\d:])([01]\\d|2[0-3]):([0-5]\\d)(?![\\d:])"),
    )
    private val months = listOf(
        "janvier", "fevrier", "mars", "avril", "mai", "juin",
        "juillet", "aout", "septembre", "octobre", "novembre", "decembre",
    )
    private val writtenDay = Regex("(?<!\\d)(\\d{1,2})(?:er)?\\s+(${months.joinToString("|")})\\b(?:\\s+(\\d{4}))?")

    /** [code] holds one character per byte. [stationName] knows the names behind SNCF's codes. */
    fun readCode(code: String, today: LocalDate, stationName: (String) -> String?): TicketFacts? {
        fun text(start: Int, end: Int) = code.substring(start, end).trim()
        fun station(start: Int) = text(start, start + 5).let { stationName(it) ?: it }
        return when {
            code.length == E_TICKET_LENGTH && eTicketStart.matchesAt(code, 0) -> TicketFacts(
                from = station(33),
                to = station(38),
                train = text(43, 48).trimStart('0'),
                day = dayMonth.matchEntire(code.substring(48, 53))?.destructured
                    ?.let { (day, month) -> nearest(day.toInt(), month.toInt(), today) },
                traveller = name(text(91, 110)),
                travelClass = text(110, 111).filter { it in "12" },
            )
            code.length == REGIONAL_LENGTH && code.startsWith("2200") && code.startsWith("00T", REGIONAL_TEXT) -> TicketFacts(
                from = station(277),
                to = station(282),
                day = dayMonthYear.matchEntire(code.substring(343, 351))?.destructured
                    ?.let { (day, month, year) -> date(year.toInt(), month.toInt(), day.toInt()) },
                travelClass = text(351, 352).filter { it in "12" },
                product = text(356, 376),
                traveller = name(text(395, 414)),
            )
            else -> null
        }
    }

    /** What is printed around the code, with the hour and the seat that the code does not have. */
    fun readText(text: String, today: LocalDate): TicketFacts {
        val plain = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
        val seat = place.find(plain)?.destructured
        val hour = hours.firstNotNullOfOrNull { it.find(plain) }?.destructured
        val day = writtenDay.findAll(plain).firstNotNullOfOrNull { match ->
            val (number, name, year) = match.destructured
            val month = months.indexOf(name) + 1
            if (year.isEmpty()) {
                nearest(number.toInt(), month, today)
            } else {
                date(year.toInt(), month, number.toInt())?.takeIf { it.isPlausible(today) }
            }
        }
        return TicketFacts(
            coach = seat?.component1().orEmpty(),
            seat = seat?.component2().orEmpty(),
            day = day,
            time = hour?.let { (hours, minutes) -> LocalTime.of(hours.toInt(), minutes.toInt()) },
        )
    }

    /** The year that puts this day closest to [today]: tickets do not say it. */
    private fun nearest(day: Int, month: Int, today: LocalDate): LocalDate? =
        (today.year - 1..today.year + 1).mapNotNull { date(it, month, day) }.firstOrNull { it.isPlausible(today) }

    private fun LocalDate.isPlausible(today: LocalDate) =
        this in today.minusDays(PAST_DAYS)..today.plusDays(FUTURE_DAYS)

    private fun date(year: Int, month: Int, day: Int): LocalDate? = try {
        LocalDate.of(year, month, day)
    } catch (_: DateTimeException) {
        null
    }

    /** Written in capitals in the code. */
    private fun name(capitals: String): String = capitals.lowercase(Locale.FRENCH)
        .replace(Regex("(^|[ -])\\p{L}")) { it.value.uppercase(Locale.FRENCH) }
}
