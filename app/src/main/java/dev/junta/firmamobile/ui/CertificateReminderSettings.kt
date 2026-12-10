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
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Composable
internal fun certificateReminderSettings() {
    val context = LocalContext.current
    val settings = remember(context) { ReminderSettingsState(context) }
    certificateReminderSettings(settings) {
        context.startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}

@Composable
internal fun certificateReminderSettings(settings: ReminderSettingsState, onOpenSettings: () -> Unit) {
    val scope = rememberCoroutineScope()
    var visible by rememberSaveable { mutableStateOf(false) }
    var permissionRequested by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (permissionRequested) {
            permissionRequested = false
            settings.restorePermissionWait()
            scope.launch { settings.finishToggle(granted, denied = !granted) }
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(settings, lifecycle) {
        if (permissionRequested) settings.restorePermissionWait()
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
            if (settings.beginToggle(enabled)) {
                scope.launch {
                    // Only an explicit toggle can enter this permission-launch path.
                    try {
                        if (settings.state.waitingPermission && settings.preparePermissionRequest()) {
                            permissionRequested = true
                            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            settings.finishToggle(enabled)
                        }
                    } catch (_: SecurityException) {
                        permissionRequested = false
                        settings.failToggle()
                    } catch (cancelled: CancellationException) {
                        permissionRequested = false
                        settings.cancelToggle()
                        throw cancelled
                    } catch (_: IllegalStateException) {
                        permissionRequested = false
                        settings.failToggle()
                    }
                }
            }
        },
        onOpenSettings = onOpenSettings,
        onRetry = { scope.launch { settings.refresh() } },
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
    val waitingPermission: Boolean = false,
)

@Composable
internal fun certificateReminderSettingsDialog(
    state: CertificateReminderSettingsUiState,
    onToggle: (Boolean) -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
    onRetry: () -> Unit = {},
) {
    AccessibleConsentDialog(
        onDismissRequest = onDismiss,
        icon = { JuntaIconBubble(iconRes = R.drawable.ic_ui_bell, tone = JuntaTone.SAFFRON) },
        title = {
            Text(
                stringResource(R.string.certificate_reminder_settings),
                modifier = Modifier.fillMaxWidth().semantics { heading() },
                textAlign = TextAlign.Center,
            )
        },
        bodyModifier = Modifier.fillMaxWidth(),
        text = {
            ReminderStatusCard(state, onToggle)
            if (state.isLoaded && !state.busy && state.blocked) {
                Text(
                    stringResource(R.string.certificate_reminder_blocked),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
                TextButton(
                    onClick = onOpenSettings,
                    modifier = consentActionModifier(Modifier.testTag("certificate-reminder-system-settings")),
                ) {
                    ConsentActionLabel(stringResource(R.string.certificate_reminder_system_settings))
                }
            }
            if (state.presentation() == Wave23ReminderStatusPresentation.Failed) {
                Text(
                    stringResource(R.string.certificate_reminder_save_failed),
                    modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                    color = MaterialTheme.colorScheme.error,
                )
                TextButton(
                    onClick = onRetry,
                    modifier = consentActionModifier(Modifier.testTag("certificate-reminder-retry")),
                ) {
                    ConsentActionLabel(stringResource(R.string.wave23_reminder_retry))
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = consentActionModifier(Modifier.testTag("certificate-reminder-close")),
            ) {
                ConsentActionLabel(stringResource(R.string.certificate_reminder_done))
            }
        },
        dismissButton = {},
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
                Text(
                    stringResource(R.string.certificate_reminder_toggle),
                    modifier = Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    stringResource(state.statusLabel()),
                    Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
            Switch(checked = state.enabled, onCheckedChange = null, enabled = state.isLoaded && !state.busy)
        }
        if (state.showsSchedule()) Text(
            if (state.enabled) readinessHint(state.readiness)
            else stringResource(R.string.wave12_cert_life_reminder_schedule),
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 10.dp)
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

    private var pendingToggle = false

    // Reserve synchronously on the UI thread, before launching a coroutine or permission prompt.
    fun beginToggle(enabled: Boolean): Boolean {
        if (!state.isLoaded || state.busy) return false
        pendingToggle = true
        state = state.copy(busy = true, waitingPermission = enabled && state.needsPermission)
        return true
    }

    // ActivityResultRegistry can deliver an explicitly launched request after recreation.
    fun restorePermissionWait() {
        if (!state.busy) {
            pendingToggle = true
            state = state.copy(busy = true, waitingPermission = true)
        }
    }

    fun cancelToggle() {
        pendingToggle = false
        state = state.copy(busy = false, waitingPermission = false)
    }

    fun failToggle() {
        cancelToggle()
        state = state.copy(failed = true)
    }

    suspend fun finishToggle(enabled: Boolean, denied: Boolean = false) {
        if (!pendingToggle) return
        pendingToggle = false
        persistToggle(enabled, denied)
    }

    suspend fun save(enabled: Boolean, denied: Boolean = false) {
        if (state.busy) return
        persistToggle(enabled, denied)
    }

    private suspend fun persistToggle(enabled: Boolean, denied: Boolean) {
        state = state.copy(busy = true, waitingPermission = false)
        try {
            operations.withLock {
                permissionDenied = denied
                publish(persist(enabled))
            }
        } finally {
            state = state.copy(busy = false, waitingPermission = false)
        }
    }

    suspend fun loadIfNeeded() = operations.withLock {
        if (!state.isLoaded) publish(load(), preserveBusy = true)
    }

    suspend fun refresh() = operations.withLock {
        publish(load(), preserveBusy = true)
    }

    private fun publish(snapshot: ReminderSettingsSnapshot, preserveBusy: Boolean = false) {
        val busy = preserveBusy && state.busy
        permissionDenied = permissionDenied && snapshot.needsPermission
        state = CertificateReminderSettingsUiState(
            enabled = if (busy) state.enabled else snapshot.enabled,
            busy = busy,
            blocked = permissionDenied || snapshot.blocked,
            failed = snapshot.failed,
            isLoaded = true,
            needsPermission = snapshot.needsPermission,
            readiness = snapshot.readiness,
            waitingPermission = busy && state.waitingPermission,
        )
    }
}
