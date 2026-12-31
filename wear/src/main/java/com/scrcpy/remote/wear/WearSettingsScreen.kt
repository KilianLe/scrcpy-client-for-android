package com.scrcpy.remote.wear

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.Switch
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.ToggleChip
import com.scrcpy.remote.watch.ClaudePage
import com.scrcpy.remote.watch.PhoneSetting

/** The pages of the settings. */
internal enum class SettingsSection(@param:StringRes val label: Int) {
    PLAYER(R.string.remote_media),
    SCREEN(R.string.remote_screen),
    MESSAGES(R.string.remote_messages),
    ALERTS(R.string.remote_settings_alerts),
    FACE(R.string.remote_settings_face),
}

/** What the phone was told to do by itself. [known] is null until it has said it. */
internal data class PhoneChoices(val known: Map<PhoneSetting, Boolean>? = null, val isOutOfReach: Boolean = false)

internal class SettingsActions(
    val onSection: (SettingsSection) -> Unit,
    val onChange: ((WatchChoices) -> WatchChoices) -> Unit,
    val onPhone: (PhoneSetting, Boolean) -> Unit,
    val onScreen: ((WearStreamConfig) -> WearStreamConfig) -> Unit,
    val onSaveHotspot: () -> Unit,
    val onAnswers: () -> Unit,
    val onApp: (String) -> Unit,
    val onHome: () -> Unit,
)

/** [section] is null for the list of them. */
@Composable
internal fun WearSettingsScreen(
    section: SettingsSection?,
    choices: WatchChoices,
    phone: PhoneChoices,
    screen: WearStreamConfig,
    /** Those that have sent a message. */
    apps: List<String>,
    actions: SettingsActions,
) = key(section) {
    RemoteList(actions.onHome) {
        item { ListTitle(stringResource(section?.label ?: R.string.remote_settings)) }
        when (section) {
            null -> SettingsSection.entries.forEach { one ->
                item { ClaudeChip(stringResource(one.label), pictureOf(one)) { actions.onSection(one) } }
            }
            SettingsSection.PLAYER -> playerSettings(choices, phone, actions)
            SettingsSection.SCREEN -> screenSettings(screen, actions)
            SettingsSection.MESSAGES -> messageSettings(choices, actions)
            SettingsSection.ALERTS -> alertSettings(choices, apps, actions)
            SettingsSection.FACE -> faceSettings(choices, actions)
        }
    }
}

private fun pictureOf(section: SettingsSection): ImageVector = when (section) {
    SettingsSection.PLAYER -> Icons.Default.PlayArrow
    SettingsSection.SCREEN -> WearIcons.PhoneAndroid
    SettingsSection.MESSAGES -> WearIcons.Chat
    SettingsSection.ALERTS -> Icons.Default.Notifications
    SettingsSection.FACE -> WearIcons.Clock
}

private fun ScalingLazyListScope.playerSettings(choices: WatchChoices, phone: PhoneChoices, actions: SettingsActions) {
    if (phone.isOutOfReach) item { PromptText(stringResource(R.string.remote_settings_phone_gone)) }
    for (setting in PhoneSetting.entries) {
        item {
            val isAds = setting == PhoneSetting.SKIP_ADS
            OnOff(
                if (isAds) R.string.remote_set_ads else R.string.remote_set_resume,
                note = if (isAds) R.string.remote_set_ads_note else R.string.remote_set_resume_note,
                isOn = phone.known?.get(setting) ?: true,
                // What it is now is only known by the phone.
                enabled = phone.known != null,
            ) { actions.onPhone(setting, it) }
        }
    }
    item {
        OnOff(R.string.remote_set_lyrics, choices.lyricsFirst, R.string.remote_set_lyrics_note) { on ->
            actions.onChange { it.copy(lyricsFirst = on) }
        }
    }
    item {
        OnOff(R.string.remote_set_titles, choices.movesTitles) { on -> actions.onChange { it.copy(movesTitles = on) } }
    }
    item {
        Choice(R.string.remote_set_crown, stringResource(choices.crown.label)) {
            actions.onChange { it.copy(crown = it.crown.following()) }
        }
    }
}

private fun ScalingLazyListScope.screenSettings(screen: WearStreamConfig, actions: SettingsActions) {
    item {
        val way = when (screen.transportMode) {
            WearTransportMode.AUTO -> R.string.remote_automatic
            WearTransportMode.WIFI_ONLY -> R.string.remote_by_wifi
            WearTransportMode.HOTSPOT -> R.string.remote_by_hotspot
            WearTransportMode.BT_ONLY -> R.string.remote_by_bluetooth
        }
        Choice(R.string.remote_set_way, stringResource(way)) { actions.onScreen { it.nextTransportMode() } }
    }
    item {
        Choice(R.string.remote_set_quality, stringResource(screen.quality?.label ?: R.string.remote_quality_own)) {
            actions.onScreen { it.withQuality(it.quality?.following() ?: PictureQuality.NORMAL) }
        }
    }
    item {
        OnOff(
            R.string.remote_set_hotspot,
            screen.hotspotByItself,
            R.string.remote_set_hotspot_note,
            enabled = screen.transportMode == WearTransportMode.AUTO,
        ) { on -> actions.onScreen { it.copy(hotspotByItself = on) } }
    }
    item {
        OnOff(R.string.remote_set_dark, screen.turnScreenOff) { on -> actions.onScreen { it.copy(turnScreenOff = on) } }
    }
    item { ListTitle(stringResource(R.string.remote_save_hotspot_title)) }
    item { PromptText(stringResource(R.string.remote_save_hotspot_how)) }
    item { ClaudeChip(stringResource(R.string.remote_save_hotspot), WearIcons.Wifi, onClick = actions.onSaveHotspot) }
}

private fun ScalingLazyListScope.messageSettings(choices: WatchChoices, actions: SettingsActions) {
    item {
        OnOff(R.string.remote_set_whole, choices.opensChats, R.string.remote_set_whole_note) { on ->
            actions.onChange { it.copy(opensChats = on) }
        }
    }
    item {
        OnOff(R.string.remote_set_pictures, choices.loadsPictures) { on -> actions.onChange { it.copy(loadsPictures = on) } }
    }
    item {
        OnOff(R.string.remote_set_read, choices.tellsRead, R.string.remote_set_read_note) { on ->
            actions.onChange { it.copy(tellsRead = on) }
        }
    }
    item { ClaudeChip(stringResource(R.string.remote_answers), Icons.Default.Edit, onClick = actions.onAnswers) }
}

private fun ScalingLazyListScope.alertSettings(choices: WatchChoices, apps: List<String>, actions: SettingsActions) {
    if (apps.isEmpty()) item { PromptText(stringResource(R.string.remote_alerts_none)) }
    for (app in apps) {
        item {
            Chip(
                modifier = Modifier.fillMaxWidth(),
                onClick = { actions.onApp(app) },
                label = { Text(app, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                secondaryLabel = { Text(stringResource(choices.alertsOf(app).buzz.label), maxLines = 1) },
                colors = ChipDefaults.secondaryChipColors(),
            )
        }
    }
}

/** The buttons and the vibration of the notifications of [app]. */
@Composable
internal fun WearAppAlertsScreen(app: String, alerts: AppAlerts, onChange: (AppAlerts) -> Unit, onHome: () -> Unit) {
    RemoteList(onHome) {
        item { ListTitle(app) }
        item {
            Choice(R.string.remote_buzz, stringResource(alerts.buzz.label)) { onChange(alerts.copy(buzz = alerts.buzz.following())) }
        }
        item { ListTitle(stringResource(R.string.remote_buttons)) }
        for (button in ChatButton.entries) {
            item { OnOff(button.label, button in alerts.buttons) { onChange(alerts.with(button, it)) } }
        }
        item { PromptText(stringResource(R.string.remote_buttons_note)) }
    }
}

/** A first tap on an answer asks whether to take it away, and a second one does. */
@Composable
internal fun WearAnswersScreen(
    answers: List<String>,
    canReset: Boolean,
    onDictate: () -> Unit,
    onWrite: () -> Unit,
    onRemove: (String) -> Unit,
    onReset: () -> Unit,
    onHome: () -> Unit,
) {
    var chosen by remember { mutableStateOf<String?>(null) }
    RemoteList(onHome) {
        item { ListTitle(stringResource(R.string.remote_answers)) }
        for (answer in answers) {
            item(key = answer) {
                val isChosen = chosen == answer
                ClaudeChip(
                    if (isChosen) stringResource(R.string.remote_answer_remove, answer) else answer,
                    picture = null,
                    primary = isChosen,
                ) {
                    chosen = answer.takeIf { !isChosen }
                    if (isChosen) onRemove(answer)
                }
            }
        }
        if (answers.size < MAX_ANSWERS) {
            item { ListTitle(stringResource(R.string.remote_answer_add)) }
            item { ClaudeChip(stringResource(R.string.remote_dictate), WearIcons.Mic, onClick = onDictate) }
            item { ClaudeChip(stringResource(R.string.remote_write), Icons.Default.Edit, onClick = onWrite) }
        }
        if (canReset) item { SmallChip(stringResource(R.string.remote_answers_reset), onReset) }
    }
}

/** More of them would be long to go through. */
internal const val MAX_ANSWERS = 12

private fun ScalingLazyListScope.faceSettings(choices: WatchChoices, actions: SettingsActions) {
    item {
        Choice(R.string.remote_set_face, stringResource(choices.faceFirst.label)) {
            actions.onChange { it.copy(faceFirst = it.faceFirst.following()) }
        }
    }
    item {
        val page = if (choices.claudeFirst == ClaudePage.CODE) R.string.remote_claude_code else R.string.remote_claude_chat
        Choice(R.string.remote_set_claude, stringResource(page)) {
            actions.onChange { it.copy(claudeFirst = it.claudeFirst.following()) }
        }
    }
}

@Composable
internal fun OnOff(
    @StringRes label: Int,
    isOn: Boolean,
    @StringRes note: Int? = null,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    ToggleChip(
        checked = isOn,
        onCheckedChange = onChange,
        label = { Text(stringResource(label), maxLines = 2, overflow = TextOverflow.Ellipsis) },
        toggleControl = { Switch(checked = isOn, enabled = enabled) },
        modifier = Modifier.fillMaxWidth(),
        secondaryLabel = note?.let { { Text(stringResource(it), maxLines = 3, overflow = TextOverflow.Ellipsis) } },
        enabled = enabled,
    )
}

/** A tap goes on to the next choice. */
@Composable
internal fun Choice(@StringRes label: Int, value: String, onClick: () -> Unit) {
    Chip(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        label = { Text(stringResource(label), maxLines = 2, overflow = TextOverflow.Ellipsis) },
        secondaryLabel = { Text(value, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        colors = ChipDefaults.secondaryChipColors(),
    )
}
