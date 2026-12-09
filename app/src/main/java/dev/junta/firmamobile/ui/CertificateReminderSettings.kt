package dev.junta.firmamobile.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.CertificateExpiryReminders
import dev.junta.firmamobile.certificate.ReminderReadiness
import dev.junta.firmamobile.certificate.ReminderSettingsSnapshot
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Composable
internal fun certificateReminderSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings = remember(context) { ReminderSettingsState(context) }
    var visible by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        scope.launch { settings.save(granted, denied = !granted) }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(settings, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { settings.refresh() }
    }
    JuntaToolTile(
        iconRes = R.drawable.ic_ui_bell,
        title = stringResource(R.string.certificate_reminder_settings),
        caption = stringResource(R.string.home_key_reminders),
        subtitle = stringResource(settings.state.statusLabel()),
        onClick = { visible = true },
        modifier = Modifier.testTag("open-certificate-reminder-settings"),
    )
    if (visible) certificateReminderSettingsDialog(
        state = settings.state,
        onToggle = { enabled ->
            // The only permission-launch path is this explicit switch action, never composition/startup.
            if (enabled && settings.state.needsPermission) {
                settings.waitingForPermission()
                scope.launch {
                    if (settings.preparePermissionRequest()) {
                        permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        settings.save(true)
                    }
                }
            } else {
                scope.launch { settings.save(enabled) }
            }
        },
        onOpenSettings = {
            context.startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        },
        onDismiss = { visible = false },
    )
}

internal data class CertificateReminderSettingsUiState(
    val enabled: Boolean = false,
    val busy: Boolean = false,
    val blocked: Boolean = false,
    val failed: Boolean = false,
    val isLoaded: Boolean = false,
    val needsPermission: Boolean = false,
    val readiness: ReminderReadiness = ReminderReadiness.UnreadableMetadata,
)

@Composable
internal fun certificateReminderSettingsDialog(
    state: CertificateReminderSettingsUiState,
    onToggle: (Boolean) -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { JuntaIconBubble(iconRes = R.drawable.ic_ui_bell, tone = JuntaTone.SAFFRON) },
        title = { Text(stringResource(R.string.certificate_reminder_settings), textAlign = TextAlign.Center) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ReminderStatusCard(state, onToggle)
                if (state.blocked) {
                    Text(stringResource(R.string.certificate_reminder_blocked))
                    TextButton(onClick = onOpenSettings) {
                        Text(stringResource(R.string.certificate_reminder_system_settings))
                    }
                }
                if (state.failed) Text(
                    stringResource(R.string.certificate_reminder_save_failed),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.certificate_reminder_done)) }
        },
    )
}

@Composable
private fun ReminderStatusCard(state: CertificateReminderSettingsUiState, onToggle: (Boolean) -> Unit) {
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .toggleable(value = state.enabled, enabled = state.isLoaded && !state.busy,
                    role = Role.Switch, onValueChange = onToggle)
                .testTag("certificate-reminder-toggle")
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.certificate_reminder_toggle), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(state.statusLabel()), style = MaterialTheme.typography.labelLarge)
            }
            Switch(checked = state.enabled, onCheckedChange = null, enabled = state.isLoaded && !state.busy)
        }
        if (!state.blocked && !state.failed) Text(
            if (state.enabled && state.isLoaded && !state.busy) readinessHint(state.readiness)
            else stringResource(R.string.wave12_cert_life_reminder_schedule),
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp)
                .testTag("certificate-reminder-readiness"),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun readinessHint(readiness: ReminderReadiness): String = when (readiness) {
    ReminderReadiness.NoCertificateMetadata -> stringResource(R.string.wave18_reminder_no_metadata)
    ReminderReadiness.UnreadableMetadata -> stringResource(R.string.wave18_reminder_unreadable)
    ReminderReadiness.DuePending -> stringResource(R.string.wave18_reminder_due_pending)
    ReminderReadiness.NoUpcomingWindow -> stringResource(R.string.wave18_reminder_no_window)
    is ReminderReadiness.NextScheduled -> {
        val locale = LocalConfiguration.current.locales[0]
        val date = remember(locale, readiness) {
            readiness.localDate.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
        }
        stringResource(R.string.wave18_reminder_next_date, date)
    }
}

private fun CertificateReminderSettingsUiState.statusLabel(): Int = when {
    !isLoaded -> R.string.wave16_reminder_loading
    blocked -> R.string.wave12_cert_life_reminder_blocked
    enabled -> R.string.wave12_cert_life_reminder_on
    else -> R.string.wave12_cert_life_reminder_off
}

internal class ReminderSettingsState(
    private val load: suspend () -> ReminderSettingsSnapshot,
    private val persist: suspend (Boolean) -> ReminderSettingsSnapshot,
    val preparePermissionRequest: suspend () -> Boolean = { true },
) {
    constructor(context: Context) : this(CertificateExpiryReminders(context.applicationContext))

    private constructor(reminders: CertificateExpiryReminders) : this(
        reminders::refreshSettings, reminders::saveSettings, reminders::preparePermissionRequest,
    )

    private val operations = Mutex()
    private var permissionDenied = false
    var state by mutableStateOf(CertificateReminderSettingsUiState())
        private set

    fun waitingForPermission() {
        state = state.copy(busy = true)
    }

    suspend fun save(enabled: Boolean, denied: Boolean = false) = operations.withLock {
        state = state.copy(busy = true)
        permissionDenied = denied
        try {
            publish(persist(enabled))
        } finally {
            state = state.copy(busy = false)
        }
    }

    suspend fun loadIfNeeded() = operations.withLock {
        if (!state.isLoaded) publish(load())
    }

    suspend fun refresh() = operations.withLock {
        publish(load(), busy = state.busy, failed = state.failed)
    }

    private fun publish(snapshot: ReminderSettingsSnapshot, busy: Boolean = false, failed: Boolean = false) {
        permissionDenied = permissionDenied && snapshot.needsPermission
        state = CertificateReminderSettingsUiState(
            enabled = snapshot.enabled,
            busy = busy,
            blocked = permissionDenied || snapshot.blocked,
            failed = failed || snapshot.failed,
            isLoaded = true,
            needsPermission = snapshot.needsPermission,
            readiness = snapshot.readiness,
        )
    }
}
