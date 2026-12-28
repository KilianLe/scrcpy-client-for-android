package com.scrcpy.remote.ui

import android.app.Application
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.format.DateFormat
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.scrcpy.remote.R
import com.scrcpy.remote.companion.FoundCode
import com.scrcpy.remote.companion.TicketScan
import com.scrcpy.remote.companion.WatchTickets
import com.scrcpy.remote.watch.Ticket
import com.scrcpy.remote.watch.TicketCode
import com.scrcpy.remote.watch.TicketFacts
import com.scrcpy.remote.watch.TicketReader
import com.scrcpy.remote.watch.TicketStore
import com.scrcpy.remote.watch.Tickets
import com.scrcpy.remote.watch.WatchRemoteProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Adds tickets to the watch, from a file shared with this app or chosen here. */
class TicketActivity : ComponentActivity() {
    private val viewModel: TicketViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) viewModel.read(sharedFiles(intent))
        setContent {
            ScrcpyRemoteTheme {
                val state by viewModel.state.collectAsState()
                TicketScreen(state, viewModel, onBack = ::finish)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        viewModel.read(sharedFiles(intent))
    }

    private fun sharedFiles(intent: Intent): List<Uri> = when (intent.action) {
        Intent.ACTION_SEND ->
            listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        Intent.ACTION_SEND_MULTIPLE ->
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        else -> emptyList()
    }
}

/** A ticket as it was read, for the user to check and complete. */
internal data class TicketDraft(
    val code: TicketCode,
    val title: String,
    val detail: String,
    val day: LocalDate?,
    val time: LocalTime?,
)

internal data class TicketUiState(
    val reading: Boolean = false,
    val drafts: List<TicketDraft> = emptyList(),
    val tickets: List<Ticket> = emptyList(),
    /** What happened last, for the user to know. */
    @param:StringRes val message: Int? = null,
)

internal class TicketViewModel(application: Application) : AndroidViewModel(application) {
    private val _state = MutableStateFlow(TicketUiState())
    val state: StateFlow<TicketUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) { TicketStore(application).load() }
            _state.update { it.copy(tickets = saved) }
        }
    }

    fun read(files: List<Uri>) {
        if (files.isEmpty()) return
        val context = getApplication<Application>()
        viewModelScope.launch {
            _state.update { it.copy(reading = true, message = null) }
            val read = files.take(MAX_FILES).map { TicketScan.read(context, it) }
            val drafts = withContext(Dispatchers.IO) { draftsOf(context, read.flatMap { it.orEmpty() }) }
            val message = when {
                drafts.isNotEmpty() -> null
                read.all { it == null } -> R.string.ticket_unreadable
                else -> R.string.ticket_no_code
            }
            _state.update { state ->
                state.copy(reading = false, message = message, drafts = (state.drafts + drafts).distinctBy { it.code })
            }
        }
    }

    private fun draftsOf(context: Context, found: List<FoundCode>): List<TicketDraft> {
        if (found.isEmpty()) return emptyList()
        val today = LocalDate.now()
        val names = WatchTickets.stationNames(context)
        return found.map { item ->
            val code = TicketReader.readCode(item.content, today, names::get) ?: TicketFacts()
            val text = TicketReader.readText(item.text, today)
            TicketDraft(
                code = item.code,
                title = listOf(code.from, code.to).filter { it.isNotEmpty() }.joinToString(" \u2192 "),
                // Travelling together, everyone has a ticket that otherwise looks the same.
                detail = detailOf(context, code, text, withName = found.size > 1),
                day = code.day ?: text.day,
                time = text.time,
            )
        }
    }

    private fun detailOf(context: Context, code: TicketFacts, text: TicketFacts, withName: Boolean): String = listOf(
        if (withName) code.traveller else "",
        if (text.coach.isEmpty()) "" else context.getString(R.string.ticket_place, text.coach, text.seat),
        if (code.train.isEmpty()) "" else context.getString(R.string.ticket_train, code.train),
        code.product,
        if (code.travelClass.isEmpty()) "" else context.getString(R.string.ticket_class, code.travelClass),
    ).filter { it.isNotEmpty() }.joinToString(" \u00B7 ")

    fun change(draft: TicketDraft, changed: TicketDraft) = _state.update { state ->
        state.copy(drafts = state.drafts.map { if (it.code == draft.code) changed else it })
    }

    fun drop(draft: TicketDraft) = _state.update { state ->
        state.copy(drafts = state.drafts.filter { it.code != draft.code })
    }

    fun save(draft: TicketDraft) {
        val title = WatchRemoteProtocol.cleanMediaText(draft.title).ifEmpty { return }
        val day = draft.day ?: return
        val ticket = Ticket(
            Tickets.idOf(draft.code, day), title, WatchRemoteProtocol.cleanMediaText(draft.detail), day, draft.time, draft.code,
        )
        drop(draft)
        keep(Tickets.add(_state.value.tickets, ticket), added = true)
    }

    fun remove(ticket: Ticket) = keep(_state.value.tickets.filter { it.id != ticket.id }, added = false)

    private fun keep(tickets: List<Ticket>, added: Boolean) {
        _state.update { it.copy(tickets = tickets, message = null) }
        viewModelScope.launch {
            val sent = WatchTickets.save(getApplication(), tickets)
            val message = when {
                !sent -> R.string.ticket_sent_later
                added -> R.string.ticket_sent
                else -> null
            }
            _state.update { it.copy(message = message) }
        }
    }

    private companion object {
        const val MAX_FILES = 5
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TicketScreen(state: TicketUiState, viewModel: TicketViewModel, onBack: () -> Unit) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        viewModel.read(listOfNotNull(uri))
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.ticket_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.watch_remote_back),
                        )
                    }
                },
            )
        },
    ) { insets ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(insets),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.reading) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator()
                        Text(stringResource(R.string.ticket_reading))
                    }
                }
            }
            if (state.message != null) {
                item {
                    Text(
                        stringResource(state.message),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            items(state.drafts) { draft -> DraftCard(draft, viewModel) }
            items(state.tickets, key = { it.id }) { ticket -> TicketRow(ticket, onRemove = { viewModel.remove(ticket) }) }
            item { Text(stringResource(R.string.ticket_how), style = MaterialTheme.typography.bodyMedium) }
            item {
                Button(
                    onClick = { picker.launch(arrayOf("application/pdf", "image/*")) },
                    enabled = !state.reading,
                ) { Text(stringResource(R.string.ticket_choose)) }
            }
            item {
                Text(
                    stringResource(R.string.ticket_keep_original),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun DraftCard(draft: TicketDraft, viewModel: TicketViewModel) {
    val context = LocalContext.current
    fun change(changed: TicketDraft) = viewModel.change(draft, changed)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            CodePicture(draft.code)
            OutlinedTextField(
                value = draft.title,
                onValueChange = { change(draft.copy(title = it)) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.ticket_name)) },
                singleLine = true,
            )
            OutlinedTextField(
                value = draft.detail,
                onValueChange = { change(draft.copy(detail = it)) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.ticket_detail)) },
                singleLine = true,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { pickDay(context, draft.day) { change(draft.copy(day = it)) } }) {
                    Text(draft.day?.let(::dayText) ?: stringResource(R.string.ticket_day))
                }
                OutlinedButton(onClick = { pickTime(context, draft.time) { change(draft.copy(time = it)) } }) {
                    Text(draft.time?.let(::timeText) ?: stringResource(R.string.ticket_time))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { viewModel.save(draft) },
                    enabled = draft.title.isNotBlank() && draft.day != null,
                ) { Text(stringResource(R.string.ticket_save)) }
                TextButton(onClick = { viewModel.drop(draft) }) { Text(stringResource(R.string.watch_remote_cancel)) }
            }
        }
    }
}

@Composable
private fun TicketRow(ticket: Ticket, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(ticket.title, style = MaterialTheme.typography.titleSmall)
            Text(
                listOfNotNull(dayText(ticket.day), ticket.time?.let(::timeText), ticket.detail.ifEmpty { null })
                    .joinToString(" \u00B7 "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onRemove) {
            Icon(Icons.Default.Close, stringResource(R.string.watch_remote_remove, ticket.title))
        }
    }
}

/** What the watch will show, to be compared with the ticket. */
@Composable
private fun CodePicture(code: TicketCode) {
    Canvas(Modifier.background(Color.White).padding(10.dp).size(120.dp)) {
        val side = size.width / code.size
        for (y in 0 until code.size) {
            for (x in 0 until code.size) {
                // Slightly larger than its place, so that no line shows between two dark squares.
                if (code.isDark(x, y)) drawRect(Color.Black, Offset(x * side, y * side), Size(side + 0.5f, side + 0.5f))
            }
        }
    }
}

private fun dayText(day: LocalDate): String = day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))

private fun timeText(time: LocalTime): String = time.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))

private fun pickDay(context: Context, day: LocalDate?, onPicked: (LocalDate) -> Unit) {
    val shown = day ?: LocalDate.now()
    DatePickerDialog(
        context,
        { _, year, month, dayOfMonth -> onPicked(LocalDate.of(year, month + 1, dayOfMonth)) },
        shown.year,
        shown.monthValue - 1,
        shown.dayOfMonth,
    ).show()
}

private fun pickTime(context: Context, time: LocalTime?, onPicked: (LocalTime) -> Unit) {
    val shown = time ?: LocalTime.now()
    TimePickerDialog(
        context,
        { _, hour, minute -> onPicked(LocalTime.of(hour, minute)) },
        shown.hour,
        shown.minute,
        DateFormat.is24HourFormat(context),
    ).show()
}
