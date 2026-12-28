package com.scrcpy.remote.watch

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.Base64

/**
 * The squares of a two-dimensional code, [size] a side. Kept as they are drawn, so that the watch
 * shows what the phone has checked without having to know which kind of code it is.
 */
class TicketCode private constructor(val size: Int, private val bits: ByteArray) {
    fun isDark(x: Int, y: Int): Boolean {
        val index = y * size + x
        return bits[index / 8].toInt() shr (7 - index % 8) and 1 == 1
    }

    fun encode(): String = Base64.getEncoder().encodeToString(bits)

    override fun equals(other: Any?): Boolean =
        other is TicketCode && other.size == size && other.bits.contentEquals(bits)

    override fun hashCode(): Int = 31 * size + bits.contentHashCode()

    companion object {
        /** From the smallest Data Matrix to the largest QR code. */
        val SIZES = 10..177

        fun of(size: Int, isDark: (x: Int, y: Int) -> Boolean): TicketCode? {
            if (size !in SIZES) return null
            val bits = ByteArray(bytesFor(size))
            for (index in 0 until size * size) {
                if (isDark(index % size, index / size)) {
                    bits[index / 8] = (bits[index / 8].toInt() or (0x80 shr index % 8)).toByte()
                }
            }
            return TicketCode(size, bits)
        }

        fun decode(size: Int, text: String): TicketCode? {
            if (size !in SIZES) return null
            val bits = try {
                Base64.getDecoder().decode(text)
            } catch (_: IllegalArgumentException) {
                return null
            }
            return if (bits.size == bytesFor(size)) TicketCode(size, bits) else null
        }

        private fun bytesFor(size: Int) = (size * size + 7) / 8
    }
}

/** A ticket to show at a control. The title and the [detail] are the user's to change. */
data class Ticket(
    val id: String,
    val title: String,
    val detail: String,
    val day: LocalDate,
    /** Null when it is not known, or for a ticket good all day. */
    val time: LocalTime?,
    val code: TicketCode,
)

object Tickets {
    const val MAX_TICKETS = 8

    /** A night train is still the ticket of the evening before. */
    private const val NIGHT_HOURS = 6L
    private const val KEPT_DAYS = 7L
    private val idPattern = Regex("[0-9a-f]{16}")

    /** The same ticket added again takes the place of the first one. */
    fun idOf(code: TicketCode, day: LocalDate): String =
        MessageDigest.getInstance("SHA-256").digest("$day ${code.size} ${code.encode()}".toByteArray())
            .take(8).joinToString("") { "%02x".format(it) }

    /** [ticket] added to [tickets], without the oldest ones when there are too many. */
    fun add(tickets: List<Ticket>, ticket: Ticket): List<Ticket> =
        sorted(tickets.filter { it.id != ticket.id } + ticket).takeLast(MAX_TICKETS)

    fun isToday(ticket: Ticket, now: LocalDateTime): Boolean =
        ticket.day in now.minusHours(NIGHT_HOURS).toLocalDate()..now.toLocalDate()

    /** Today's and the next ones, in the order they are needed. */
    fun toCome(tickets: List<Ticket>, now: LocalDateTime): List<Ticket> =
        sorted(tickets.filter { it.day >= now.minusHours(NIGHT_HOURS).toLocalDate() })

    /** Past ones are only kept for a while, for a control on the platform or a claim. */
    fun kept(tickets: List<Ticket>, today: LocalDate): List<Ticket> =
        sorted(tickets.filter { it.day >= today.minusDays(KEPT_DAYS) })

    private fun sorted(tickets: List<Ticket>): List<Ticket> =
        tickets.sortedWith(compareBy({ it.day }, { it.time ?: LocalTime.MAX }))

    internal fun formatRow(ticket: Ticket): String = listOf(
        ticket.id,
        ticket.day.toString(),
        ticket.time?.let { "%02d:%02d".format(java.util.Locale.ROOT, it.hour, it.minute) }.orEmpty(),
        WatchRemoteProtocol.cleanMediaText(ticket.title),
        WatchRemoteProtocol.cleanMediaText(ticket.detail),
        ticket.code.size.toString(),
        ticket.code.encode(),
    ).joinToString("\t")

    internal fun parseRow(row: String): Ticket? {
        val fields = row.split('\t')
        if (fields.size != 7 || !idPattern.matches(fields[0])) return null
        val (title, detail) = fields.subList(3, 5)
        if (title.isEmpty() || listOf(title, detail).any { WatchRemoteProtocol.cleanMediaText(it) != it }) return null
        return try {
            Ticket(
                id = fields[0],
                title = title,
                detail = detail,
                day = LocalDate.parse(fields[1]),
                time = fields[2].takeIf { it.isNotEmpty() }?.let { LocalTime.parse(it) },
                code = TicketCode.decode(fields[5].toIntOrNull() ?: return null, fields[6]) ?: return null,
            )
        } catch (_: DateTimeException) {
            null
        }
    }
}

/**
 * The tickets on this device, the phone or the watch. In a file of their own: it stays out of
 * every backup, as whoever has the code has the ticket.
 */
class TicketStore(context: Context) {
    private val folder = File(context.filesDir, "tickets")
    private val file = File(folder, "list.txt")

    @Synchronized
    fun load(): List<Ticket> = try {
        val lines = if (file.isFile) file.readLines() else emptyList()
        Tickets.kept(lines.mapNotNull(Tickets::parseRow), LocalDate.now())
    } catch (e: IOException) {
        Log.w(TAG, "The tickets could not be read", e)
        emptyList()
    }

    @Synchronized
    fun save(tickets: List<Ticket>): Boolean = try {
        folder.mkdirs()
        val partial = File(folder, "list.part")
        partial.writeText(tickets.joinToString("\n", transform = Tickets::formatRow))
        partial.renameTo(file)
    } catch (e: IOException) {
        Log.w(TAG, "The tickets could not be saved", e)
        false
    }

    private companion object {
        const val TAG = "TicketStore"
    }
}
