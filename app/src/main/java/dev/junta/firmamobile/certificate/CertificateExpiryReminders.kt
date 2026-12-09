package dev.junta.firmamobile.certificate

import android.content.Context
import android.content.SharedPreferences
import java.io.IOException
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Local presentation state only; never reads a PKCS#12 or unlocks a certificate. */
internal class CertificateExpiryReminders(
    context: Context,
    private val references: CertificateReferenceStore = PreferencesCertificateReferenceStore(
        context.applicationContext.certificateReferenceDataStore,
    ),
    private val clock: Clock = Clock.systemUTC(),
    private val zoneId: () -> ZoneId = ZoneId::systemDefault,
    private val notifications: CertificateReminderNotifications =
        CertificateReminderNotifications(context.applicationContext),
    private val showNotification: (Int) -> Boolean = notifications::show,
    preferencesSource: () -> SharedPreferences = {
        context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    },
) {
    private val preferences by lazy(preferencesSource)

    fun isEnabled(): Boolean = try {
        preferences.getBoolean(ENABLED, false)
    } catch (_: ClassCastException) {
        false
    }

    suspend fun setEnabled(enabled: Boolean): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock { saveEnabled(enabled) }
    }

    suspend fun preparePermissionRequest(): Boolean = withContext(Dispatchers.IO) {
        notifications.ensureChannel()
        !notifications.hasPermission()
    }

    suspend fun refreshSettings(): ReminderSettingsSnapshot = withContext(Dispatchers.IO) {
        mutex.withLock {
            refreshSafely(deliver = false)
            settingsSnapshot()
        }
    }

    suspend fun saveSettings(enabled: Boolean): ReminderSettingsSnapshot = withContext(Dispatchers.IO) {
        mutex.withLock {
            val saved = saveEnabled(enabled)
            settingsSnapshot(failed = !saved)
        }
    }

    private suspend fun saveEnabled(enabled: Boolean): Boolean {
        val saved = preferences.edit().putBoolean(ENABLED, enabled).commit()
        if (saved) {
            refreshSafely(deliver = false)
        } else {
            preferences.edit().putBoolean(ENABLED, false).apply()
            cancel()
        }
        return saved
    }

    private fun settingsSnapshot(failed: Boolean = false): ReminderSettingsSnapshot {
        val enabled = isEnabled()
        val needsPermission = !notifications.hasPermission()
        return ReminderSettingsSnapshot(
            enabled = enabled,
            needsPermission = needsPermission,
            blocked = enabled && !notifications.ensureAvailable(),
            failed = failed,
        )
    }

    suspend fun refresh(deliver: Boolean = false) = withContext(Dispatchers.IO) {
        mutex.withLock { refreshSafely(deliver) }
    }

    // Serialize reference writes/deletion with delivery, not just their asynchronous UI effects.
    suspend fun changeReference(change: suspend () -> Unit) = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                change()
            } finally {
                withContext(NonCancellable) {
                    refreshSafely(deliver = false)
                }
            }
        }
    }

    private suspend fun refreshSafely(deliver: Boolean) {
        if (!isEnabled()) {
            cancel()
            return
        }
        try {
            reconcile(deliver)
        } catch (_: InvalidReminderLedger) {
            invalidateReminderLedger(preferences)
            cancel()
        } catch (_: ClassCastException) {
            // An unreadable reminder ledger cannot authorize delivery. Never touch the certificate.
            invalidateReminderLedger(preferences)
            cancel()
        } catch (_: IOException) {
            cancel() // A metadata/storage failure must not notify or fail certificate selection.
        } catch (_: SecurityException) {
            cancel() // Permission may be revoked between checking and notifying.
        }
    }

    private suspend fun reconcile(deliver: Boolean) {
        val reference = try {
            references.read()
        } catch (malformed: IllegalArgumentException) {
            // Let refreshSafely withdraw the stale alarm without treating unreadable metadata as a deletion.
            throw IOException("Invalid certificate reminder metadata", malformed)
        }
        val summary = reference?.summary
        val key = reference?.takeIf { summary != null }?.let(::referenceKey)
        val storedKey = preferences.getString(REFERENCE_KEY, null)
        var delivered = readReminderLedger(preferences, storedKey)
        if (storedKey != key) {
            delivered = emptySet()
            persist(preferences.edit().putString(REFERENCE_KEY, key).remove(DELIVERED))
            cancel()
        }
        if (summary == null || !notifications.ensureAvailable()) {
            cancel()
            return
        }
        val now = clock.instant()
        val zone = zoneId()
        val next = CertificateExpiryReminderPolicy.next(summary, now, zone, delivered)
        if (deliver && next != null && !now.isBefore(next.at)) {
            val days = CertificateExpirationPolicy.warning(summary.validUntil, now, zone)?.daysRemaining ?: 0L
            if (!showNotification(days.toInt())) {
                // Permission or channel changed. A later refresh can schedule this same window.
                notifications.cancelAlarm()
                return
            }
            // The stable notification ID replaces an earlier post if storage failed after notify.
            delivered = delivered + next.thresholdDays
            persist(preferences.edit().putStringSet(DELIVERED, delivered.map { it.toString() }.toSet()))
        }
        scheduleNext(summary, now, zone, delivered)
    }

    private fun scheduleNext(summary: CertificateSummary, now: Instant, zone: ZoneId, delivered: Set<Int>) {
        val next = CertificateExpiryReminderPolicy.next(summary, now, zone, delivered)
        if (next == null) notifications.cancelAlarm() else notifications.schedule(next.at)
    }

    private fun cancel() {
        notifications.cancelAlarm()
        notifications.clearNotification()
    }

    private fun persist(editor: SharedPreferences.Editor) {
        if (!editor.commit()) throw IOException("Reminder state could not be persisted")
    }

    private fun referenceKey(reference: StoredCertificateReference): String {
        val input = buildString {
            append(reference.uri).append('\u0000').append(reference.summary?.validUntil)
            // Preserve ordinary-file history; each explicitly selected key has its own reminder windows.
            reference.selectedCertificateSha256?.let { append('\u0000').append(it) }
        }.toByteArray(Charsets.UTF_8)
        return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(input))
    }

    private companion object {
        // All instances, including a receiver racing a certificate replacement, share this lock.
        val mutex = Mutex()
        const val PREFERENCES = "certificate_expiry_reminders"
    }
}


// Validate even on reference replacement; corrupt history cannot authorize delivery.
private fun readReminderLedger(preferences: SharedPreferences, key: String?): Set<Int> {
    val validKey = key == null || runCatching {
        val decoded = Base64.getDecoder().decode(key)
        decoded.size == SHA256_BYTES && Base64.getEncoder().encodeToString(decoded) == key
    }.getOrDefault(false)
    val history = preferences.getStringSet(DELIVERED, emptySet()).orEmpty()
    val validHistory = history.all { it in VALID_THRESHOLDS }
    val hasOwner = key != null || history.isEmpty()
    if (!validKey || !validHistory || !hasOwner) throw InvalidReminderLedger()
    return history.map(String::toInt).toSet()
}

private fun invalidateReminderLedger(preferences: SharedPreferences) {
    preferences.edit().putBoolean(ENABLED, false).remove(REFERENCE_KEY).remove(DELIVERED).apply()
}

private class InvalidReminderLedger : IllegalArgumentException()
private const val SHA256_BYTES = 32
private val VALID_THRESHOLDS = setOf("7", "30")

private const val ENABLED = "enabled"
private const val REFERENCE_KEY = "reference_key"
private const val DELIVERED = "delivered"

internal data class ReminderSettingsSnapshot(
    val enabled: Boolean,
    val needsPermission: Boolean,
    val blocked: Boolean,
    val failed: Boolean,
)
