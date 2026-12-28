package com.scrcpy.remote.wear

import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.CompactChip
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.scrcpy.remote.watch.Ticket
import com.scrcpy.remote.watch.TicketCode
import com.scrcpy.remote.watch.Tickets
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** Today's tickets, then the next ones. Kept on the watch, so that they open without the phone. */
@Composable
internal fun WearTicketsScreen(
    tickets: List<Ticket>,
    onPick: (Ticket) -> Unit,
    /** Null when the app that sells the tickets is not among the shortcuts. */
    onOpenApp: (() -> Unit)?,
    onHome: () -> Unit,
) {
    val now = LocalDateTime.now()
    val (today, later) = tickets.partition { Tickets.isToday(it, now) }
    RemoteList(onHome) {
        item { ListTitle(stringResource(if (today.isEmpty()) R.string.remote_tickets else R.string.remote_tickets_today)) }
        if (tickets.isEmpty()) item { Note(stringResource(R.string.remote_tickets_how)) }
        for (ticket in today) item { TicketChip(ticket, today = true) { onPick(ticket) } }
        if (today.isEmpty() && later.isNotEmpty()) item { Note(stringResource(R.string.remote_tickets_none_today)) }
        if (today.isNotEmpty() && later.isNotEmpty()) item { ListTitle(stringResource(R.string.remote_tickets_later)) }
        for (ticket in later) item { TicketChip(ticket, today = false) { onPick(ticket) } }
        if (onOpenApp != null) {
            item {
                CompactChip(
                    onClick = onOpenApp,
                    label = { Text(stringResource(R.string.remote_open_on_phone)) },
                    icon = { Icon(WearIcons.PhoneAndroid, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    colors = ChipDefaults.secondaryChipColors(),
                )
            }
        }
    }
}

@Composable
private fun Note(text: String) {
    Text(
        text,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        style = MaterialTheme.typography.caption2,
        color = MaterialTheme.colors.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun TicketChip(ticket: Ticket, today: Boolean, onClick: () -> Unit) {
    val moment = listOfNotNull(if (today) null else dayText(ticket.day), ticket.time?.let(::timeText)).joinToString(" ")
    Chip(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        label = { Text(ticket.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        secondaryLabel = {
            Text(
                listOf(moment, ticket.detail).filter { it.isNotEmpty() }.joinToString(" \u00B7 "),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        colors = if (today) ChipDefaults.primaryChipColors() else ChipDefaults.secondaryChipColors(),
    )
}

/** The code as large as the round screen allows, on white and as bright as possible, for a scanner to read. */
@Composable
internal fun WearTicketCodeScreen(ticket: Ticket) {
    KeepBright()
    Box(Modifier.fillMaxSize().background(Color.White), contentAlignment = Alignment.Center) {
        Code(ticket.code, ticket.title)
        val now = LocalDateTime.now()
        val day = if (Tickets.isToday(ticket, now)) null else dayText(ticket.day)
        EdgeText(
            listOfNotNull(day, ticket.time?.let(::timeText)).joinToString(" ").ifEmpty { ticket.title },
            Modifier.align(Alignment.TopCenter).padding(top = 7.dp),
            bold = true,
        )
        EdgeText(ticket.detail.ifEmpty { ticket.title }, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp))
    }
}

/** What fits above and below the code, where the round screen is narrow. */
@Composable
private fun EdgeText(text: String, modifier: Modifier, bold: Boolean = false) {
    Text(
        text,
        modifier = modifier.width(if (bold) 84.dp else 92.dp),
        style = MaterialTheme.typography.caption3,
        fontWeight = if (bold) FontWeight.Bold else null,
        color = Color.Black,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Every square takes the same whole number of pixels: a blurred edge is what scanners stumble on. */
@Composable
private fun Code(code: TicketCode, title: String) {
    Canvas(Modifier.fillMaxSize().semantics { contentDescription = title }) {
        val side = squareSide(minOf(size.width, size.height), code.size)
        val left = ((size.width - side * code.size) / 2).toInt()
        val top = ((size.height - side * code.size) / 2).toInt()
        for (y in 0 until code.size) {
            var x = 0
            while (x < code.size) {
                val start = x
                while (x < code.size && code.isDark(x, y)) x++
                if (x > start) {
                    drawRect(
                        Color.Black,
                        Offset((left + start * side).toFloat(), (top + y * side).toFloat()),
                        Size(((x - start) * side).toFloat(), side.toFloat()),
                    )
                } else {
                    x++
                }
            }
        }
    }
}

/** In pixels, for a code of [count] squares a side whose corners stay inside a round screen [diameter] wide. */
internal fun squareSide(diameter: Float, count: Int): Int = (diameter * CODE_SHARE / count).toInt().coerceAtLeast(1)

/** A square inside a circle takes 0.707 of its width; a little white is left around it. */
private const val CODE_SHARE = 0.69f

@Composable
private fun KeepBright() {
    val window = LocalActivity.current?.window
    DisposableEffect(window) {
        fun brighten(level: Float) {
            window?.attributes = window?.attributes?.apply { screenBrightness = level }
        }
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        brighten(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            brighten(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
        }
    }
}

private fun dayText(day: LocalDate): String = day.format(DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()))

private fun timeText(time: LocalTime): String = time.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
