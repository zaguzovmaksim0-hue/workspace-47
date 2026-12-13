@file:Suppress("TooManyFunctions")

package dev.junta.firmamobile.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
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
import androidx.compose.runtime.key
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
import androidx.core.os.ConfigurationCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.CertificateExpiryReminders
import dev.junta.firmamobile.certificate.ReminderReadiness
import dev.junta.firmamobile.certificate.ReminderSettingsSnapshot
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal fun primaryLocale(configuration: Configuration): Locale =
    ConfigurationCompat.getLocales(configuration)[0] ?: Locale.getDefault()

internal fun openNotificationSettings(context: Context): Boolean {
    val intents = listOf(
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
    for (intent in intents) {
        try {
            context.startActivity(intent)
            return true
        } catch (_: ActivityNotFoundException) {
            // Try fallback settings screen.
        } catch (_: SecurityException) {
            // Try fallback settings screen.
        }
    }
    return false
}

@Composable
internal fun certificateReminderSettings() {
    val context = LocalContext.current
    val settings = remember(context) { ReminderSettingsState(context) }
    certificateReminderSettings(settings) {
        if (!openNotificationSettings(context)) settings.failToggle()
    }
}

@Suppress("LongMethod")
@Composable
internal fun certificateReminderSettings(settings: ReminderSettingsState, onOpenSettings: () -> Unit) {
    val scope = rememberCoroutineScope()
    var visible by rememberSaveable { mutableStateOf(false) }
    var permissionRequested by rememberSaveable { mutableStateOf(false) }
    var pendingEnableSaved by rememberSaveable { mutableStateOf(false) }
    var launcherGeneration by rememberSaveable { mutableStateOf(0) }
    val permission = rememberReminderPermissionLauncher(launcherGeneration) { granted ->
        if (permissionRequested) {
            permissionRequested = false
            if (!granted) pendingEnableSaved = false
            launchPermissionCompletion(scope, settings, granted) { pendingEnableSaved = false }
        }
    }
    ReminderLifecycleSync(
        settings = settings,
        restore = {
            if (visible && permissionRequested) settings.restorePermissionWait() else {
                permissionRequested = false
                if (pendingEnableSaved) settings.restorePendingEnableIntent()
            }
        },
        onSettled = { permissionRequested = false; pendingEnableSaved = false },
    )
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
                val generation = settings.toggleGeneration
                pendingEnableSaved = settings.hasPendingEnableIntent
                scope.launch {
                    runReminderToggle(settings, generation, enabled,
                        launchPermission = {
                            permissionRequested = true
                            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        },
                        clearSaved = { permissionRequested = false; pendingEnableSaved = false },
                    )
                }
            }
        },
        onOpenSettings = onOpenSettings,
        onRetry = { scope.launch { settings.refresh() } },
        onDismiss = {
            if (settings.state.waitingPermission) {
                permissionRequested = false; pendingEnableSaved = false
                launcherGeneration++
                settings.cancelToggle()
            }
            visible = false
        },
    )
}

private fun launchPermissionCompletion(
    scope: CoroutineScope,
    settings: ReminderSettingsState,
    granted: Boolean,
    clearPendingEnable: () -> Unit,
) {
    settings.restorePermissionWait()
    val generation = settings.toggleGeneration
    scope.launch {
        runReminderOperation(settings, generation, onTerminalFailure = clearPendingEnable) {
            settings.finishToggle(granted, denied = !granted, expectedGeneration = generation)
            if (settings.toggleGeneration == generation && !settings.hasPendingEnableIntent) {
                clearPendingEnable()
            }
        }
    }
}

@Composable
private fun ReminderLifecycleSync(
    settings: ReminderSettingsState,
    restore: () -> Unit,
    onSettled: () -> Unit,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(settings, lifecycle) {
        restore()
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            settings.refresh()
            if (!settings.state.busy && !settings.state.waitingPermission && !settings.hasPendingEnableIntent) {
                onSettled()
            }
        }
    }
}

@Composable
private fun rememberReminderPermissionLauncher(generation: Int, onResult: (Boolean) -> Unit) = key(generation) {
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), onResult)
}

private suspend fun runReminderToggle(
    settings: ReminderSettingsState,
    generation: Long,
    enabled: Boolean,
    launchPermission: () -> Unit,
    clearSaved: () -> Unit,
) {
    runReminderOperation(settings, generation, onTerminalFailure = clearSaved) {
        // Only an explicit toggle can enter this permission-launch path.
        if (settings.isActivePermissionWait(generation) && settings.preparePermissionRequest()) {
            if (settings.isActivePermissionWait(generation)) launchPermission()
        } else if (settings.toggleGeneration == generation) {
            settings.finishToggle(enabled, expectedGeneration = generation)
            if (settings.toggleGeneration == generation && !settings.hasPendingEnableIntent) clearSaved()
        }
    }
}

private suspend fun runReminderOperation(
    settings: ReminderSettingsState,
    generation: Long,
    onTerminalFailure: () -> Unit = {},
    block: suspend () -> Unit,
) {
    try {
        block()
    } catch (_: ActivityNotFoundException) {
        if (settings.toggleGeneration == generation) onTerminalFailure()
        settings.failToggleIfActive(generation)
    } catch (_: SecurityException) {
        if (settings.toggleGeneration == generation) onTerminalFailure()
        settings.failToggleIfActive(generation)
    } catch (cancelled: CancellationException) {
        settings.cancelToggleOnCancellation(generation)
        throw cancelled
    } catch (_: IllegalStateException) {
        if (settings.toggleGeneration == generation) onTerminalFailure()
        settings.failToggleIfActive(generation)
    }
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
        val locale = effectiveHomeLocale(LocalConfiguration.current)
        val date = remember(locale, readiness) {
            readiness.localDate.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
        }
        stringResource(R.string.wave18_reminder_next_date, date)
    }
}

@Suppress("TooManyFunctions")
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
    private var pendingEnableIntent = false
    private var activePersistGeneration: Long? = null
    internal var toggleGeneration: Long = 0L
        private set
    internal val hasPendingEnableIntent: Boolean
        get() = pendingEnableIntent

    // Reserve synchronously on the UI thread, before launching a coroutine or permission prompt.
    fun beginToggle(enabled: Boolean): Boolean {
        if (!state.isLoaded || state.busy) return false
        toggleGeneration++
        pendingToggle = true
        val needsWait = enabled && state.needsPermission
        if (needsWait) pendingEnableIntent = true
        state = state.copy(busy = true, waitingPermission = needsWait)
        return true
    }

    internal fun isActivePermissionWait(generation: Long): Boolean =
        toggleGeneration == generation && pendingToggle && state.waitingPermission

    // ActivityResultRegistry can deliver an explicitly launched request after recreation.
    fun restorePermissionWait() {
        if (!state.busy) {
            toggleGeneration++
            pendingToggle = true
            pendingEnableIntent = true
            state = state.copy(busy = true, waitingPermission = true)
        }
    }

    internal fun restorePendingEnableIntent() {
        if (!state.busy) {
            pendingEnableIntent = true
        }
    }

    fun cancelToggle() {
        toggleGeneration++
        pendingToggle = false
        pendingEnableIntent = false
        state = state.copy(busy = false, waitingPermission = false)
    }

    internal fun cancelToggleOnCancellation(generation: Long) {
        if (toggleGeneration == generation) {
            toggleGeneration++
            pendingToggle = false
            state = state.copy(busy = false, waitingPermission = false)
        }
    }

    fun failToggle() {
        cancelToggle()
        state = state.copy(failed = true)
    }

    internal fun failToggleIfActive(generation: Long) {
        if (toggleGeneration == generation) failToggle()
    }

    suspend fun finishToggle(
        enabled: Boolean,
        denied: Boolean = false,
        expectedGeneration: Long? = null,
    ) {
        if (!pendingToggle || (expectedGeneration != null && toggleGeneration != expectedGeneration)) return
        pendingToggle = false
        if (!enabled) pendingEnableIntent = false
        persistToggle(enabled, denied)
    }

    suspend fun save(enabled: Boolean, denied: Boolean = false) {
        if (state.busy) return
        toggleGeneration++
        pendingEnableIntent = false
        persistToggle(enabled, denied)
    }

    private suspend fun persistToggle(enabled: Boolean, denied: Boolean) {
        val opGeneration = toggleGeneration
        activePersistGeneration = opGeneration
        state = state.copy(busy = true, waitingPermission = false)
        try {
            operations.withLock {
                if (activePersistGeneration != opGeneration) return@withLock
                permissionDenied = denied
                val snapshot = persist(enabled)
                pendingEnableIntent = false
                publish(snapshot)
            }
        } finally {
            if (activePersistGeneration == opGeneration) {
                activePersistGeneration = null
                state = state.copy(busy = false, waitingPermission = false)
            }
        }
    }

    suspend fun loadIfNeeded() = operations.withLock {
        if (!state.isLoaded) publish(load(), preserveBusy = true)
    }

    suspend fun refresh() = operations.withLock {
        val snapshot = load()
        val canReconcile = activePersistGeneration == null && (state.waitingPermission || pendingEnableIntent)
        if (canReconcile && !snapshot.needsPermission) {
            reconcileGrantedPermission(snapshot)
        } else {
            if (activePersistGeneration == null && !state.waitingPermission) pendingEnableIntent = false
            publish(snapshot, preserveBusy = true)
        }
    }

    private suspend fun reconcileGrantedPermission(snapshot: ReminderSettingsSnapshot) {
        pendingToggle = false
        if (snapshot.enabled) {
            pendingEnableIntent = false
            publish(snapshot)
            return
        }
        val opGeneration = ++toggleGeneration
        activePersistGeneration = opGeneration
        state = state.copy(busy = true, waitingPermission = false)
        try {
            val persisted = persist(true)
            pendingEnableIntent = false
            if (activePersistGeneration == opGeneration) publish(persisted)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SecurityException) {
            pendingEnableIntent = false
            if (activePersistGeneration == opGeneration) publish(snapshot.copy(failed = true))
        } catch (_: IllegalStateException) {
            pendingEnableIntent = false
            if (activePersistGeneration == opGeneration) publish(snapshot.copy(failed = true))
        } finally {
            if (activePersistGeneration == opGeneration) {
                activePersistGeneration = null
                state = state.copy(busy = false, waitingPermission = false)
            }
        }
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
