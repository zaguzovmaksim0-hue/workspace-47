package dev.junta.firmamobile.certificate

import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Random
import javax.crypto.KeyGenerator
import javax.security.auth.x500.X500Principal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

class CertificateLifecycleHardeningTest {
    @Test
    fun representativeSubjectsRemainReadableAfterFormattingNoise() {
        val rng = Random(19770327)
        val hidden = listOf("\u0000", "\u0085", "\u200e", "\u2028", "\u2029", "\u202e", "\u2067", "\ud800")
        val names = listOf("MUÑOZ PEÑA ÁNGELA - NIF DEMO", "Núria Çàlida", "Representació d'Àneu", "Íñigo Güell")
        for (name in names) {
            val dn = X500Principal("CN=$name,O=Entidad de pruebas,C=ES").getName(X500Principal.RFC2253)
            assertEquals(name, dn.substringAfter("CN=").substringBefore(",O="))
            repeat(40) {
                val decorated = name.map { hidden[rng.nextInt(hidden.size)] + it }.joinToString("")
                assertEquals(CertificateDisplayName.Named(name), CertificateDisplayNamePolicy.presentation(decorated))
            }
        }
        assertEquals(CertificateDisplayName.Default, CertificateDisplayNamePolicy.presentation(hidden.joinToString("")))
    }

    @Test
    fun namesAreBoundedWithoutUnpairedSurrogatesOrBreakingLegacyStorage() {
        val prefix = "ñ".repeat(255)
        assertEquals(CertificateDisplayName.Named(prefix), CertificateDisplayNamePolicy.presentation(prefix + "🌼"))
        val complete = "ñ".repeat(254) + "🌼"
        assertEquals(CertificateDisplayName.Named(complete), CertificateDisplayNamePolicy.presentation(complete + "x"))
        // The persisted catalogue validates against sanitize(), not against the newer rendering rules.
        assertEquals("a\u0085b", CertificateDisplayNamePolicy.sanitize("a\u0085b"))
        assertEquals(CertificateDisplayName.Named("ab"), CertificateDisplayNamePolicy.presentation("a\u0085b"))
        assertEquals(CertificateDisplayName.Default, CertificateDisplayNamePolicy.presentation(""))
    }

    @Test
    fun seededReminderWindowsUseLocalCalendarDatesAcrossBothSpanishTimeZones() {
        val rng = Random(20261025)
        for (zone in listOf(ZoneId.of("Europe/Madrid"), ZoneId.of("Atlantic/Canary"))) {
            repeat(400) {
                val date = LocalDate.of(2010 + rng.nextInt(35), if (rng.nextBoolean()) 3 else 10, 25 + rng.nextInt(7))
                val days = rng.nextInt(44) - 2
                val expiry = date.atTime(19, 30).atZone(zone).toInstant()
                val now = date.minusDays(days.toLong()).atTime(12, 30).atZone(zone).toInstant()
                val delivered = if (rng.nextBoolean()) setOf(30) else emptySet()
                val threshold = if (days <= 7 || 30 in delivered) 7 else 30
                val expected = if (days <= 0) null else CertificateExpiryReminder(
                    threshold,
                    date.minusDays(threshold.toLong()).atStartOfDay(zone).toInstant(),
                )
                assertEquals(expected, CertificateExpiryReminderPolicy.next(expiry, now, zone, delivered))
                assertNull(CertificateExpiryReminderPolicy.next(expiry, now, zone, setOf(7)))
            }
        }
    }

    @Test
    fun datesOutsideAndroidAlarmRangeCannotCrashOrSchedule() {
        val zone = ZoneId.of("Atlantic/Canary")
        for (bad in listOf(Instant.MIN, Instant.MAX, Instant.ofEpochMilli(Long.MAX_VALUE).plusSeconds(1))) {
            assertNull(CertificateExpiryReminderPolicy.next(bad, Instant.EPOCH, zone))
            assertNull(CertificateExpiryReminderPolicy.next(Instant.EPOCH, bad, zone))
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [31])
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class CertificateLifecycleAndroidHardeningTest {
    private val now = Instant.parse("2030-03-20T12:00:00Z")
    private val reference = StoredCertificateReference(
        Uri.parse("content://example.invalid/synthetic.p12"), "Muñoz.p12", "application/x-pkcs12", 200, null,
    )

    @Test
    fun onlyTheSameSelectedEntryCanRestoreFromTheSameContainer() = runBlocking {
        val rng = Random(20261207)
        val cache = newCache { 0L }
        repeat(24) {
            val selected = reference.copy(selectedCertificateSha256 = fingerprint(rng))
            val other = selected.copy(selectedCertificateSha256 = fingerprint(rng))
            assertTrue(cache.store(selected, "prueba".toCharArray(), now, now.plusSeconds(60), 0L))
            checkNotNull(cache.restore(selected, now)).use { restored ->
                assertTrue(restored.password.contentEquals("prueba".toCharArray()))
            }
            assertNull(cache.restore(if (it % 2 == 0) other else reference, now))
        }
    }

    @Test
    fun revokedOrExpiredAtHandoffNeverReturnsAndZeroesAllocatedPassword() = runBlocking {
        var ticks = 0L
        val cache = newCache { ticks }
        for (revoke in listOf(false, true)) {
            ticks = 0L
            val expiresAt = now.plusSeconds(60)
            assertTrue(cache.store(reference, "prueba".toCharArray(), now, expiresAt, ticks))
            var allocated: CharArray? = null
            val result = cache.restoreObserved(reference, expiresAt.minusSeconds(1)) {
                allocated = it.password
                if (revoke) cache.invalidate() else ticks = Duration.ofSeconds(1).toNanos()
            }
            assertNull(result)
            assertTrue(checkNotNull(allocated).all { it == '\u0000' })
        }
    }

    @Test
    fun changingEntryKeepsOneAlarmAndStartsANewWindowButForgettingNeverDelivers() = runBlocking {
        val context: Application = RuntimeEnvironment.getApplication()
        val notificationManager = context.getSystemService(NotificationManager::class.java)
        shadowOf(notificationManager).setNotificationsEnabled(true)
        ShadowAlarmManager.setAutoSchedule(false)
        val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
        context.getSharedPreferences("certificate_expiry_reminders", Context.MODE_PRIVATE).edit().clear().commit()
        val summary = CertificateSummary("Muñoz", "Emisor", now.minusSeconds(10), now.plus(Duration.ofDays(6)))
        val store = MemoryReference(reference.copy(summary = summary, selectedCertificateSha256 = "a".repeat(64)))
        var deliveries = 0
        val reminders = CertificateExpiryReminders(context, store, Clock.fixed(now, ZoneOffset.UTC),
            zoneId = { ZoneId.of("Europe/Madrid") }, showNotification = { deliveries++; true })
        assertTrue(reminders.setEnabled(true))
        repeat(2) { reminders.refresh() }
        assertEquals(1, alarms.scheduledAlarms.size)
        repeat(2) { reminders.refresh(deliver = true) }
        assertEquals(1, deliveries)
        store.current = checkNotNull(store.current).copy(selectedCertificateSha256 = "b".repeat(64))
        repeat(2) { reminders.refresh(deliver = true) }
        assertEquals(2, deliveries)
        store.corrupt = true
        reminders.refresh(deliver = true)
        assertTrue(alarms.scheduledAlarms.isEmpty())
        store.corrupt = false
        reminders.refresh(deliver = true)
        reminders.changeReference { store.clear() }
        reminders.refresh(deliver = true)
        assertEquals(2, deliveries)
        assertTrue(alarms.scheduledAlarms.isEmpty())
    }

    @Test
    fun sessionAndSigningReviewUseTheSameReadableOwnerUntilMonotonicExpiry() = runBlocking {
        val clock = Clock.fixed(TestCertificateFactory.now, ZoneOffset.UTC)
        val bytes = TestCertificateFactory.validRsa()
        val cert = (Pkcs12Loader(clock = clock).load(bytes.inputStream(), bytes.size.toLong(),
            TestCertificateFactory.password()) as CertificateLoadResult.Success).identity
        val synthetic = cert.withPrivateKey {
            UnlockedIdentity(it, cert.certificate, cert.chain, cert.summary.copy(ownerName = "Iñi\u202ego Peña"))
        }
        var ticks = 0L
        val session = CertificateSession(clock, Duration.ofSeconds(2), monotonicNanos = { ticks })
        session.unlock(synthetic)
        val shown = (session.state() as CertificateSessionState.Unlocked).summary
        assertEquals("Iñigo Peña", shown.ownerName)
        checkNotNull(session.signingSnapshot()).use {
            assertEquals(shown, it.summary)
            ticks = Duration.ofSeconds(2).toNanos()
            assertNull(session.identityForSigning(it))
        }
        assertEquals(CertificateSessionState.Locked(shown), session.state())
    }

    private fun fingerprint(rng: Random): String = rng.nextLong().toULong().toString(16).padStart(64, '0')

    private fun newCache(clock: () -> Long): EncryptedCertificateUnlockCache {
        val key = KeyGenerator.getInstance("AES").apply { init(128) }.generateKey()
        return EncryptedCertificateUnlockCache(
            storage = MemoryRecord(),
            keyProvider = CertificateUnlockKeyProvider { key },
            bootTimeSource = CertificateUnlockBootTimeSource { CertificateUnlockBootTime(1, clock()) },
            sessionMonotonicNanos = clock,
            ioDispatcher = Dispatchers.Unconfined,
        )
    }

    private class MemoryRecord : CertificateUnlockRecordStorage {
        var bytes: ByteArray? = null
        override fun read(): ByteArray? = bytes?.copyOf()
        override fun write(record: ByteArray): Boolean { bytes = record.copyOf(); return true }
        override fun clear(): Boolean { bytes?.fill(0); bytes = null; return true }
    }

    private class MemoryReference(var current: StoredCertificateReference?) : CertificateReferenceStore {
        var corrupt = false
        override suspend fun read(): StoredCertificateReference? { require(!corrupt); return current }
        override suspend fun write(reference: StoredCertificateReference) { current = reference }
        override suspend fun clear() { current = null }
    }
}
