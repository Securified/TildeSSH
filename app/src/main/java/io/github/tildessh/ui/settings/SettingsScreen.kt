package io.github.tildessh.ui.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.tildessh.R
import io.github.tildessh.appContainer
import io.github.tildessh.data.Settings
import io.github.tildessh.data.ThemeMode
import io.github.tildessh.ui.CancelButton
import io.github.tildessh.ui.CardSection
import io.github.tildessh.ui.DialogBody
import io.github.tildessh.ui.LocalSnackbar
import io.github.tildessh.ui.OptionRow
import io.github.tildessh.ui.TildeDialog
import io.github.tildessh.ui.TitleBar
import io.github.tildessh.ui.authenticate
import io.github.tildessh.security.hasScreenLock
import io.github.tildessh.security.screenLockRemoved
import io.github.tildessh.ui.theme.Heights
import io.github.tildessh.ui.theme.Spacing
import io.github.tildessh.ui.theme.terminalTextStyle
import kotlinx.coroutines.launch

private const val MINUTES_PER_HOUR = 60

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onKeys: () -> Unit,
    onSnippets: () -> Unit,
    onKnownHosts: () -> Unit,
    onLicenses: (expandApp: Boolean) -> Unit,
) {
    val context = LocalContext.current
    val activity = LocalActivity.current as FragmentActivity
    val repo = context.appContainer.settings
    // Starting from defaults would make the switches visibly flip.
    val settings = context.appContainer.currentSettings.collectAsStateWithLifecycle().value ?: return
    val secretReset = context.appContainer.secretReset
    val resetAvailable by secretReset.available.collectAsStateWithLifecycle()
    val cleanupPending by secretReset.cleanupPending.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    var choice by rememberSaveable { mutableStateOf<ChoiceDialog?>(null) }
    val needsLock = stringResource(R.string.settings_app_lock_needs_screen_lock)
    val confirmOn = stringResource(R.string.settings_app_lock_confirm)
    val confirmOff = stringResource(R.string.settings_app_lock_confirm_off)
    val confirmLater = stringResource(R.string.settings_app_lock_confirm_later)
    val noBrowser = stringResource(R.string.settings_source_no_browser)
    val changeLock = { title: String, change: suspend () -> Unit ->
        val save: () -> Unit = { scope.launch { change() } }
        if (context.screenLockRemoved()) {
            save() // Nothing is left to ask for, and App lock would only shut the user out.
        } else {
            activity.authenticate(title, onSuccess = save, onError = { message -> scope.launch { snackbar.showSnackbar(message) } })
        }
    }

    Scaffold(
        topBar = { TitleBar(stringResource(R.string.settings_title), onBack) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                // Inside the scroll, so content runs on behind the navigation bar.
                .padding(padding)
                .padding(start = Spacing.ScreenMargin, end = Spacing.ScreenMargin, bottom = Spacing.ScreenMargin),
        ) {
            CardSection(stringResource(R.string.settings_data)) {
                NavRow(stringResource(R.string.keys_title), stringResource(R.string.settings_keys_summary), onClick = onKeys)
                RowDivider()
                NavRow(stringResource(R.string.snippets_title), stringResource(R.string.settings_snippets_summary), onClick = onSnippets)
                RowDivider()
                NavRow(
                    stringResource(R.string.known_hosts_title),
                    stringResource(R.string.settings_known_hosts_summary),
                    onClick = onKnownHosts,
                )
            }

            CardSection(stringResource(R.string.settings_security)) {
                if (resetAvailable) {
                    ActionRow(
                        stringResource(R.string.settings_reset),
                        stringResource(if (cleanupPending) R.string.settings_reset_cleanup_summary else R.string.settings_reset_summary),
                        secretReset::ask,
                    )
                    RowDivider()
                }
                SwitchRow(
                    stringResource(R.string.settings_app_lock),
                    stringResource(R.string.settings_app_lock_summary),
                    settings.appLock,
                ) { on ->
                    if (on && !context.hasScreenLock()) {
                        scope.launch { snackbar.showSnackbar(needsLock) }
                    } else {
                        // Also asked when turning it off, so an unlocked phone isn't enough to remove the lock.
                        changeLock(if (on) confirmOn else confirmOff) { repo.setAppLock(on) }
                    }
                }
                RowDivider()
                if (settings.appLock) {
                    ActionRow(stringResource(R.string.settings_lock_after), minutesLabel(settings.lockAfterMinutes)) {
                        choice = ChoiceDialog.LockAfter
                    }
                    RowDivider()
                }
                SwitchRow(
                    stringResource(R.string.settings_block_screenshots),
                    stringResource(R.string.settings_block_screenshots_summary),
                    settings.blockScreenshots,
                ) { on -> scope.launch { repo.setBlockScreenshots(on) } }
                RowDivider()
                ActionRow(stringResource(R.string.settings_idle), idleLabel(settings.idleDisconnectHours)) { choice = ChoiceDialog.Idle }
            }

            CardSection(stringResource(R.string.settings_appearance)) {
                ActionRow(stringResource(R.string.settings_theme), themeLabel(settings.theme)) { choice = ChoiceDialog.Theme }
                RowDivider()
                SwitchRow(
                    stringResource(R.string.settings_dynamic_color),
                    stringResource(R.string.settings_dynamic_color_summary),
                    settings.dynamicColor,
                ) { on -> scope.launch { repo.setDynamicColor(on) } }
                RowDivider()
                SwitchRow(
                    stringResource(R.string.settings_pure_black),
                    stringResource(R.string.settings_pure_black_summary),
                    settings.pureBlack,
                ) { on -> scope.launch { repo.setPureBlack(on) } }
            }

            CardSection(stringResource(R.string.settings_terminal)) {
                FontSizeRow(settings.fontSizeSp) { sp -> scope.launch { repo.setFontSize(sp) } }
            }

            CardSection(stringResource(R.string.settings_about)) {
                val sourceUrl = stringResource(R.string.repository_url)
                ActionRow(stringResource(R.string.settings_source), sourceUrl) {
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, sourceUrl.toUri()))
                    } catch (_: ActivityNotFoundException) {
                        scope.launch { snackbar.showSnackbar(noBrowser) }
                    }
                }
                RowDivider()
                NavRow(
                    stringResource(R.string.settings_license),
                    stringResource(R.string.app_copyright) + "\n" + stringResource(R.string.settings_license_summary),
                ) { onLicenses(true) }
                RowDivider()
                NavRow(stringResource(R.string.settings_oss_licenses), null) { onLicenses(false) }
            }
        }
    }

    when (choice) {
        ChoiceDialog.LockAfter -> Choice(
            stringResource(R.string.settings_lock_after),
            Settings.LOCK_AFTER_OPTIONS.map { it to minutesLabel(it) },
            settings.lockAfterMinutes,
            onDismiss = { choice = null },
        ) { v ->
            if (v > settings.lockAfterMinutes) {
                changeLock(confirmLater) { repo.setLockAfter(v) }
            } else {
                scope.launch { repo.setLockAfter(v) }
            }
        }
        ChoiceDialog.Idle -> Choice(
            stringResource(R.string.settings_idle),
            Settings.IDLE_OPTIONS.map { it to idleLabel(it) },
            settings.idleDisconnectHours,
            onDismiss = { choice = null },
        ) { v -> scope.launch { repo.setIdleDisconnect(v) } }
        ChoiceDialog.Theme -> Choice(
            stringResource(R.string.settings_theme),
            ThemeMode.entries.map { it to themeLabel(it) },
            settings.theme,
            onDismiss = { choice = null },
        ) { v -> scope.launch { repo.setTheme(v) } }
        null -> Unit
    }
}

private enum class ChoiceDialog { LockAfter, Idle, Theme }

@Composable
private fun SwitchRow(title: String, summary: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    SettingRow(title, summary, Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onChange)) {
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun NavRow(title: String, summary: String?, onClick: () -> Unit) {
    SettingRow(title, summary, Modifier.clickable(onClick = onClick)) {
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ActionRow(title: String, summary: String, onClick: () -> Unit) {
    SettingRow(title, summary, Modifier.clickable(onClick = onClick))
}

/** [modifier] makes the whole row the control. */
@Composable
private fun SettingRow(title: String, summary: String?, modifier: Modifier, trailing: @Composable () -> Unit = {}) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = if (summary != null) Heights.TallRow else Heights.Row)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (summary != null) SummaryText(summary)
        }
        trailing()
    }
}

@Composable
private fun SummaryText(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun RowDivider() {
    HorizontalDivider(Modifier.padding(start = 16.dp))
}

@Composable
private fun FontSizeRow(current: Int, onChange: (Int) -> Unit) {
    val state = remember(current) {
        SliderState(
            current.toFloat(),
            Settings.FONT_SIZES.last - Settings.FONT_SIZES.first - 1,
            Settings.FONT_SIZES.first.toFloat()..Settings.FONT_SIZES.last.toFloat(),
        )
    }
    val size = state.value.toInt()
    val label = stringResource(R.string.settings_font_size)
    val sizeText = stringResource(R.string.settings_font_size_value, size)
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            SummaryText(sizeText)
        }
        Slider(
            state,
            onValueChange = { state.value = it },
            onValueChangeFinished = { onChange(state.value.toInt()) },
            // Without this the slider is read as an unnamed percentage.
            modifier = Modifier.semantics {
                contentDescription = label
                stateDescription = sizeText
            },
        )
        Text(stringResource(R.string.settings_font_size_preview), style = terminalTextStyle(size))
    }
}

@Composable
private fun <T> Choice(title: String, options: List<Pair<T, String>>, selected: T, onDismiss: () -> Unit, onPick: (T) -> Unit) {
    TildeDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            DialogBody {
                Column(Modifier.selectableGroup()) {
                    options.forEach { (value, label) ->
                        val isCurrent = value == selected
                        OptionRow(
                            label,
                            Modifier.selectable(selected = isCurrent, role = Role.RadioButton) {
                                onPick(value)
                                onDismiss()
                            },
                        ) { RadioButton(selected = isCurrent, onClick = null) }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { CancelButton(onDismiss) },
    )
}

@Composable
private fun minutesLabel(minutes: Int) =
    if (minutes % MINUTES_PER_HOUR == 0) {
        pluralStringResource(R.plurals.duration_hours, minutes / MINUTES_PER_HOUR, minutes / MINUTES_PER_HOUR)
    } else {
        pluralStringResource(R.plurals.duration_minutes, minutes, minutes)
    }

@Composable
private fun idleLabel(hours: Int) =
    if (hours == 0) stringResource(R.string.settings_idle_off) else pluralStringResource(R.plurals.duration_hours, hours, hours)

@Composable
private fun themeLabel(mode: ThemeMode) = stringResource(
    when (mode) {
        ThemeMode.SYSTEM -> R.string.settings_theme_system
        ThemeMode.LIGHT -> R.string.settings_theme_light
        ThemeMode.DARK -> R.string.settings_theme_dark
    },
)
