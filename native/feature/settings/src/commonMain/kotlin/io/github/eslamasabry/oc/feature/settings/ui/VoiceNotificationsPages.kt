package io.github.eslamasabry.oc.feature.settings.ui

import io.github.eslamasabry.oc.ui.words.res.voiceNativePhoneRecognizer
import io.github.eslamasabry.oc.ui.words.res.voiceNoticesWhisper
import io.github.eslamasabry.oc.feature.settings.presentation.SpeechEngine
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import io.github.eslamasabry.oc.feature.settings.presentation.NotificationChange
import io.github.eslamasabry.oc.feature.settings.presentation.NotificationFacts
import io.github.eslamasabry.oc.feature.settings.presentation.QuietHours
import io.github.eslamasabry.oc.feature.settings.presentation.SettingsActions
import io.github.eslamasabry.oc.feature.settings.presentation.SettingsOutside
import io.github.eslamasabry.oc.feature.settings.presentation.SettingsPage
import io.github.eslamasabry.oc.feature.settings.presentation.SpeechModel
import io.github.eslamasabry.oc.feature.settings.presentation.VoiceFacts
import io.github.eslamasabry.oc.ui.design.tokens.Space
import io.github.eslamasabry.oc.ui.kit.KitButton
import io.github.eslamasabry.oc.ui.kit.KitButtonRole
import io.github.eslamasabry.oc.ui.kit.choice.KitChoice
import io.github.eslamasabry.oc.ui.kit.choice.KitChoiceList
import io.github.eslamasabry.oc.ui.kit.foundation.KitEnabled
import io.github.eslamasabry.oc.ui.kit.icon.KitIcons
import io.github.eslamasabry.oc.ui.kit.modal.KitSheet
import io.github.eslamasabry.oc.ui.kit.row.KitActionRow
import io.github.eslamasabry.oc.ui.kit.row.KitGroupNote
import io.github.eslamasabry.oc.ui.kit.row.KitIconSwitchRow
import io.github.eslamasabry.oc.ui.kit.row.KitRow
import io.github.eslamasabry.oc.ui.kit.row.KitRowGroup
import io.github.eslamasabry.oc.ui.kit.row.KitRowLeading
import io.github.eslamasabry.oc.ui.kit.row.KitRowTrailing
import io.github.eslamasabry.oc.ui.kit.row.KitSwitchRow
import io.github.eslamasabry.oc.ui.kit.theme.LocalKitTokens
import io.github.eslamasabry.oc.ui.words.res.*
import io.github.eslamasabry.oc.ui.words.res.Res
import io.github.eslamasabry.oc.ui.words.res.e7SettingsUi25
import io.github.eslamasabry.oc.ui.words.res.kitVoiceReadAloud
import io.github.eslamasabry.oc.ui.words.res.monitorQuiet
import io.github.eslamasabry.oc.ui.words.res.monitorQuietEnd
import io.github.eslamasabry.oc.ui.words.res.monitorQuietStart
import io.github.eslamasabry.oc.ui.words.res.notifyBlockedMessage
import io.github.eslamasabry.oc.ui.words.res.notifyBlockedTitle
import io.github.eslamasabry.oc.ui.words.res.notifyFinishedRuns
import io.github.eslamasabry.oc.ui.words.res.notifyFinishedRunsDetail
import io.github.eslamasabry.oc.ui.words.res.notifyQuietAllDay
import io.github.eslamasabry.oc.ui.words.res.notifyQuietDetail
import io.github.eslamasabry.oc.ui.words.res.notifyQuietEndPicker
import io.github.eslamasabry.oc.ui.words.res.notifyQuietStartPicker
import io.github.eslamasabry.oc.ui.words.res.notifyQuotaAlerts
import io.github.eslamasabry.oc.ui.words.res.notifyQuotaAlertsDetail
import io.github.eslamasabry.oc.ui.words.res.notifyRequests
import io.github.eslamasabry.oc.ui.words.res.notifyRequestsDetail
import io.github.eslamasabry.oc.ui.words.res.notifySectionBackground
import io.github.eslamasabry.oc.ui.words.res.notifySectionWhat
import io.github.eslamasabry.oc.ui.words.res.notifySendTest
import io.github.eslamasabry.oc.ui.words.res.notifySendTestDetail
import io.github.eslamasabry.oc.ui.words.res.notifyTurnOnInAndroid
import io.github.eslamasabry.oc.ui.words.res.notifyWifiOnly
import io.github.eslamasabry.oc.ui.words.res.readAloudConsentHeard
import io.github.eslamasabry.oc.ui.words.res.settingsV3VoiceTyping
import io.github.eslamasabry.oc.ui.words.res.voiceNoticesTitle
import io.github.eslamasabry.oc.ui.words.res.voiceSetupDownloadingPack
import io.github.eslamasabry.oc.ui.words.res.voiceSetupNotDownloaded
import io.github.eslamasabry.oc.ui.words.res.voiceSetupSubtitle
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * I11: voice typing (its speech model opens the setup sheet), read replies aloud where it exists,
 * the licences.
 */
@Composable
internal fun ColumnScope.VoiceBody(voice: VoiceFacts, actions: SettingsActions) {
    KitRowGroup {
        val model = voice.speechModel
        if (model != SpeechModel.Unsupported) {
            KitRow(
                title = stringResource(Res.string.settingsV3VoiceTyping),
                supporting =
                    when (model) {
                        is SpeechModel.Ready ->
                            stringResource(
                                when (model.engine) {
                                    SpeechEngine.Whisper -> Res.string.voiceNoticesWhisper
                                    SpeechEngine.PhoneRecognizer -> Res.string.voiceNativePhoneRecognizer
                                }
                            )
                        is SpeechModel.Downloading ->
                            stringResource(Res.string.voiceSetupDownloadingPack, model.name)
                        is SpeechModel.NotDownloaded ->
                            stringResource(Res.string.voiceSetupNotDownloaded, model.size)
                        SpeechModel.Unsupported -> null
                    },
                trailing = KitRowTrailing.Chevron,
                onClick = { actions.onOutside(SettingsOutside.VoiceSetup) },
            )
        }
        if (voice.readAloudSupported) {
            KitSwitchRow(
                title = stringResource(Res.string.kitVoiceReadAloud),
                checked = voice.readAloudOn,
                supporting = stringResource(Res.string.readAloudConsentHeard),
                onCheckedChange = actions::onReadAloud,
            )
        }
        KitRow(
            title = stringResource(Res.string.voiceNoticesTitle),
            trailing = KitRowTrailing.Chevron,
            onClick = { actions.onOutside(SettingsOutside.VoiceNotices) },
        )
    }
    if (voice.speechModel is SpeechModel.NotDownloaded) {
        KitGroupNote(stringResource(Res.string.voiceSetupSubtitle))
    }
}

/**
 * I05: when Android blocks notifications the page leads with the fix; then what notifies me, quiet
 * hours and Wi-Fi only (defined once for every server), the test, and the background summary row
 * that opens Keep running.
 */
@Composable
internal fun ColumnScope.NotificationsBody(n: NotificationFacts, actions: SettingsActions) {
    // Flutter's KitSwitchRow is a KitRow: 64 dp with two lines (lib/ui/kit/kit_row.dart:502-506). The kit's icon
    // switch row asks for the one-line 56, so the two-line minimum is asked here (kit change reported).
    val twoLine = Modifier.heightIn(min = LocalKitTokens.current.rowHeightTwo.dp)
    var checkInOpen by rememberSaveable { mutableStateOf(false) }
    val defaultCheckIn = 30 // F: lib/domain/profile_monitor.dart:31
    if (checkInOpen)
        KitSheet(
            visible = true,
            onDismissRequest = { checkInOpen = false },
            title = stringResource(Res.string.monitorCheckInAfter),
        ) {
            val minutes = n.checkInMinutes
            if (minutes != null)
                KitChoiceList(
                    choices =
                        (listOf(15, 30, 60, 120) + minutes) // F: lib/domain/profile_monitor.dart:30
                            .distinct()
                            .sorted()
                            .map { // F: lib/domain/profile_monitor.dart:30
                                KitChoice(
                                    it,
                                    pluralStringResource(Res.plurals.monitorMinutes, it, it),
                                )
                            }, // NV: supported minute choices retain the current saved value
                    selected = minutes,
                    semanticsLabel = stringResource(Res.string.monitorCheckInAfter),
                    onSelect = {
                        actions.onNotification(NotificationChange.CheckIn(it))
                        checkInOpen = false
                    },
                )
        }
    if (n.blocked) {
        KitRow(
            title = stringResource(Res.string.notifyBlockedTitle),
            leading = KitRowLeading.Glyph(KitIcons.notificationImportant),
            supporting = stringResource(Res.string.notifyBlockedMessage),
            supportingMaxLines = Int.MAX_VALUE,
        )
        // The gutter sits outside the button: KitButton caps its own box (control cap, 400 dp) and a padding passed
        // in counts against that cap, which left the button 12 dp short of the rows' end edge on a phone. Flutter's
        // button fills the column (lib/ui/screens/settings/notifications_settings_screen.dart:565-576).
        Box(Modifier.fillMaxWidth().padding(horizontal = LocalKitTokens.current.gutter.dp)) {
            KitButton(
                stringResource(Res.string.notifyTurnOnInAndroid),
                { actions.onOutside(SettingsOutside.AndroidNotificationSettings) },
                Modifier.testTag("notifications-open-settings"),
                role = KitButtonRole.Primary,
                fullWidth = true,
            )
        }
        Spacer(Modifier.height(Space.S6.dp))
    }
    KitRowGroup(leadingTiles = true, label = stringResource(Res.string.notifySectionWhat)) {
        val enabled =
            if (n.blocked) KitEnabled.Disabled(stringResource(Res.string.notifyBlockedMessage))
            else KitEnabled.Enabled
        KitIconSwitchRow(
            title = stringResource(Res.string.notifyFinishedRuns),
            icon = KitIcons.checkCircle,
            checked = n.finishedWork,
            supporting = stringResource(Res.string.notifyFinishedRunsDetail),
            enabled = enabled,
            modifier = twoLine,
            onCheckedChange = { actions.onNotification(NotificationChange.FinishedWork(it)) },
        )
        KitIconSwitchRow(
            title = stringResource(Res.string.notifyRequests),
            icon = KitIcons.question,
            checked = n.questions,
            supporting = stringResource(Res.string.notifyRequestsDetail),
            enabled = enabled,
            modifier = twoLine,
            onCheckedChange = { actions.onNotification(NotificationChange.Questions(it)) },
        )
        KitIconSwitchRow(
            title = stringResource(Res.string.monitorCheckIn),
            icon = KitIcons.clock,
            checked = n.checkInMinutes != null,
            supporting = stringResource(Res.string.monitorCheckInDetail),
            modifier = twoLine,
            onCheckedChange = {
                actions.onNotification(
                    NotificationChange.CheckIn(
                        if (it) defaultCheckIn else null
                    ) // F: lib/domain/profile_monitor.dart:31
                ) // F: lib/domain/profile_monitor.dart:31
            }, // NV: the existing native check-in default is 30 minutes
        )
        n.checkInMinutes?.let { minutes ->
            KitRow(
                title = stringResource(Res.string.monitorCheckInAfter),
                leading = KitRowLeading.Glyph(KitIcons.timer),
                trailing =
                    KitRowTrailing.Value(
                        pluralStringResource(Res.plurals.monitorMinutes, minutes, minutes)
                    ),
                onClick = { checkInOpen = true },
            )
        }
        if (n.usageAlertsShown)
            KitRow(
                title = stringResource(Res.string.notifyQuotaAlerts),
                leading = KitRowLeading.Glyph(KitIcons.usage),
                supporting = stringResource(Res.string.notifyQuotaAlertsDetail),
                trailing = KitRowTrailing.Chevron,
                onClick = { actions.onOutside(SettingsOutside.UsageAlerts) },
            )
        KitActionRow(
            title = stringResource(Res.string.notifySendTest),
            supporting =
                stringResource(
                    if (n.blocked) Res.string.notifySendTestBlockedDetail
                    else Res.string.notifySendTestDetail
                ),
            icon = KitIcons.notificationImportant,
            onClick = actions::onSendTestNotification,
        )
        val quiet = n.quietHours
        KitIconSwitchRow(
            title = stringResource(Res.string.monitorQuiet),
            icon = KitIcons.darkMode,
            checked = quiet != null,
            supporting = stringResource(Res.string.notifyQuietDetail),
            enabled = enabled,
            modifier = twoLine,
            onCheckedChange = actions::onQuietHours,
        )
        if (quiet != null) {
            QuietTimeRow(quiet, start = true, blocked = n.blocked, actions)
            QuietTimeRow(quiet, start = false, blocked = n.blocked, actions)
        }
    }
    SectionGap()
    KitRowGroup(leadingTiles = true, label = stringResource(Res.string.notifySectionServers)) {
        n.profiles.forEach { profile ->
            KitIconSwitchRow(
                title = profile.name,
                icon = KitIcons.server,
                checked = profile.enabled,
                supporting = stringResource(Res.string.monitorOptIn),
                enabled =
                    if (profile.supported) KitEnabled.Enabled
                    else
                        KitEnabled.Disabled(stringResource(Res.string.e7ProjectMonitorUnsupported)),
                modifier = twoLine,
                onCheckedChange = {
                    actions.onNotification(NotificationChange.ProfileWatch(profile.id, it))
                },
            )
            if (profile.supported && profile.enabled)
                KitIconSwitchRow(
                    title = stringResource(Res.string.monitorNotifications),
                    icon = KitIcons.notificationImportant,
                    checked = profile.notifications,
                    onCheckedChange = {
                        actions.onNotification(
                            NotificationChange.ProfileNotifications(profile.id, it)
                        )
                    },
                )
        }
        KitIconSwitchRow(
            title = wholeWifi(stringResource(Res.string.notifyWifiOnly)),
            icon = KitIcons.network,
            checked = n.wifiOnly,
            supporting = wholeWifi(stringResource(Res.string.monitorWifiDetail)),
            modifier = twoLine,
            onCheckedChange = { actions.onNotification(NotificationChange.WifiOnly(it)) },
        )
    }
    n.background?.let { bg ->
        SectionGap()
        KitRowGroup(
            leadingTiles = true,
            label = stringResource(Res.string.notifySectionBackground),
        ) {
            KitRow(
                title = stringResource(Res.string.e7SettingsUi25),
                leading = KitRowLeading.Glyph(KitIcons.sync),
                trailing = KitRowTrailing.Value(backgroundWords(bg)),
                onClick = { actions.onOutside(SettingsOutside.KeepRunning) },
            )
        }
    }
}

/**
 * Quiet hours start or end. While Android blocks notifications the row is dimmed, opens nothing and shows only its
 * time: the notice at the top of the page gives the reason once (B-644). A screen reader still hears that
 * notifications are off.
 */
@Composable
private fun QuietTimeRow(quiet: QuietHours, start: Boolean, blocked: Boolean, actions: SettingsActions) {
    val time = clock(if (start) quiet.start else quiet.end)
    val off = stringResource(Res.string.notifyBlockedTitle)
    val blockedState =
        Modifier.semantics {
            disabled()
            stateDescription = off
        }
    KitRow(
        title = stringResource(if (start) Res.string.monitorQuietStart else Res.string.monitorQuietEnd),
        modifier = if (blocked) blockedState else Modifier,
        leading = KitRowLeading.Glyph(KitIcons.clock),
        trailing = if (blocked) KitRowTrailing.None else KitRowTrailing.Value(time),
        supporting = if (!start && quiet.allDay) stringResource(Res.string.notifyQuietAllDay) else null,
        unavailableReason = time.takeIf { blocked },
        onClick = { actions.onOpen(SettingsPage.QuietTime(start)) },
    )
}

/** "Wi-Fi" with a hyphen that never ends a line (B-644). Done here: the words stay as every language wrote them. */
private fun wholeWifi(words: String): String = words.replace("Wi-Fi", "Wi\u2011Fi")

/**
 * Notifications › Quiet hours start or end (Flutter's time picker, as a kit check-mark list): every
 * half hour, plus the saved time when it is between them. One tap saves and returns.
 */
@Composable
internal fun ColumnScope.QuietTimeBody(
    start: Boolean,
    n: NotificationFacts?,
    actions: SettingsActions,
) {
    val quiet = n?.quietHours ?: QuietHours.Default
    val current = if (start) quiet.start else quiet.end
    KitChoiceList(
        choices = QuietHours.choices(current).map { KitChoice(it, clock(it)) },
        selected = current,
        semanticsLabel =
            stringResource(
                if (start) Res.string.notifyQuietStartPicker else Res.string.notifyQuietEndPicker
            ),
        modifier = Modifier.testTag("quiet-time-choices"),
        onSelect = { actions.onQuietTime(start, it) },
    )
}

/**
 * 24-hour "22:00–08:00": numbers, not copy (the platform's time format arrives with the quiet-hours
 * sheet).
 */
internal fun quietText(q: QuietHours): String = "${clock(q.start)}–${clock(q.end)}"

internal fun clock(minutes: Int): String =
    "${(minutes / 60).toString().padStart(2, '0')}:${(minutes % 60).toString().padStart(2, '0')}"

/**
 * The space between two labelled sections: Flutter's `SizedBox(height: tokens.sectionGap)`
 * (lib/ui/screens/settings/notifications_settings_screen.dart:644-646), less the page column's own
 * step that already sits between them.
 */
@Composable
private fun SectionGap() {
    Spacer(Modifier.height((LocalKitTokens.current.sectionGap - Space.S2).dp))
}
