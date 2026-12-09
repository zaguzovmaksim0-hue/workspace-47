package dev.junta.firmamobile.certificate

import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowAlarmManager

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [31])
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class ReminderReadinessTest {
    private val expiry = Instant.parse("2026-11-23T23:30:00Z")
    private val now = Instant.parse("2026-10-24T12:00:00Z")
    private lateinit var context: Application
    private lateinit var store: ReferenceStore

    @Before
    fun setup() {
        context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("certificate_expiry_reminders", Context.MODE_PRIVATE).edit().clear().commit()
        shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(true)
        ShadowAlarmManager.setAutoSchedule(false)
        store = ReferenceStore(
            StoredCertificateReference(
                Uri.parse("content://synthetic/not-a-real-file"), "synthetic.p12", "application/x-pkcs12", 10,
                CertificateSummary("Synthetic", "Synthetic", Instant.parse("2025-01-01T00:00:00Z"), expiry),
            ),
        )
    }

    @Test
    fun missingAndUnreadableMetadataAreDistinctAndRecoverWithoutExtraReads() = runBlocking {
        val scheduler = scheduler()
        val original = checkNotNull(store.reference)
        store.reference = null
        assertEquals(ReminderReadiness.NoCertificateMetadata, scheduler.saveSettings(true).readiness)
        assertEquals(1, store.reads)
        store.reference = original.copy(summary = null)
        assertEquals(ReminderReadiness.NoCertificateMetadata, scheduler.refreshSettings().readiness)
        store.failure = true
        assertEquals(ReminderReadiness.UnreadableMetadata, scheduler.refreshSettings().readiness)
        assertTrue(shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms.isEmpty())
        store.failure = false
        store.reference = original
        assertEquals(ReminderReadiness.DuePending, scheduler.refreshSettings().readiness)
        assertEquals(4, store.reads)
        assertEquals(1, shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms.size)
    }

    @Test
    fun deliveredWindowsAdvanceAndNeverReplay() = runBlocking {
        val first = scheduler()
        assertEquals(ReminderReadiness.DuePending, first.saveSettings(true).readiness)
        first.refresh(deliver = true)
        assertEquals(next("2026-11-16"), first.refreshSettings().readiness)
        val urgent = scheduler(Instant.parse("2026-11-16T12:00:00Z"))
        urgent.refresh(deliver = true)
        assertEquals(ReminderReadiness.NoUpcomingWindow, urgent.refreshSettings().readiness)
        assertEquals(ReminderReadiness.NoUpcomingWindow, first.refreshSettings().readiness)
        assertTrue(shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms.isEmpty())
    }

    @Test
    fun dateUsesInjectedZoneAndExpiredCertificateHasNoWindow() = runBlocking {
        assertEquals(next("2026-10-25"), scheduler(zone = ZoneId.of("Europe/Madrid")).saveSettings(true).readiness)
        assertEquals(
            ReminderReadiness.DuePending,
            scheduler(Instant.parse("2026-11-17T12:00:00Z")).refreshSettings().readiness,
        )
        assertEquals(
            ReminderReadiness.NoUpcomingWindow,
            scheduler(Instant.parse("2026-11-25T12:00:00Z")).refreshSettings().readiness,
        )
    }

    @Test
    fun blockedNotificationsDoNotConsumeOrScheduleWindow() = runBlocking {
        shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        val scheduler = scheduler()
        val blocked = scheduler.saveSettings(true)
        assertTrue(blocked.blocked)
        assertEquals(ReminderReadiness.DuePending, blocked.readiness)
        assertTrue(shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms.isEmpty())
        shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(true)
        assertEquals(ReminderReadiness.DuePending, scheduler.refreshSettings().readiness)
    }

    @Test
    fun lateOptInAndExactThresholdAreDueWhileFutureThresholdIsPlanned() = runBlocking {
        val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
        val preferences = context.getSharedPreferences("certificate_expiry_reminders", Context.MODE_PRIVATE)
        for (date in listOf("2026-10-24", "2026-11-16")) {
            val threshold = LocalDate.parse(date).atStartOfDay(ZoneOffset.UTC).toInstant()
            // The seven-day threshold supersedes the thirty-day one starting on its calendar day.
            for (at in listOf(threshold, threshold.plusSeconds(1), threshold.plusSeconds(86400))) {
                assertEquals(ReminderReadiness.DuePending, scheduler(at).saveSettings(true).readiness)
                assertEquals(1, alarms.scheduledAlarms.size)
                assertEquals(threshold.toEpochMilli(), alarms.scheduledAlarms.single().triggerAtTime)
                assertTrue(preferences.getStringSet("delivered", emptySet()).orEmpty().isEmpty())
            }
        }
        val beforeFirst = Instant.parse("2026-10-23T23:59:59Z")
        assertEquals(next("2026-10-24"), scheduler(beforeFirst).saveSettings(true).readiness)
        val first = scheduler()
        first.refresh(deliver = true)
        val beforeUrgent = Instant.parse("2026-11-15T23:59:59Z")
        assertEquals(next("2026-11-16"), scheduler(beforeUrgent).refreshSettings().readiness)
    }

    private fun scheduler(at: Instant = now, zone: ZoneId = ZoneOffset.UTC) =
        CertificateExpiryReminders(context, store, Clock.fixed(at, ZoneOffset.UTC), { zone }, { true })

    private fun next(date: String) = ReminderReadiness.NextScheduled(LocalDate.parse(date))

    private class ReferenceStore(var reference: StoredCertificateReference?) : CertificateReferenceStore {
        var reads = 0
        var failure = false
        override suspend fun read(): StoredCertificateReference? {
            reads++
            if (failure) throw IOException("Synthetic storage failure")
            return reference
        }
        override suspend fun write(reference: StoredCertificateReference) { this.reference = reference }
        override suspend fun clear() { reference = null }
    }
}
