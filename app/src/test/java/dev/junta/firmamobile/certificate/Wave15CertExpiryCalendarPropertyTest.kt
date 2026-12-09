package dev.junta.firmamobile.certificate

import android.net.Uri
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.io.File
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave15CertExpiryCalendarPropertyTest {
    @get:Rule val temporaryFolder = TemporaryFolder()
    private val zones = listOf("Europe/Madrid", "Atlantic/Canary", "UTC").map(ZoneId::of)

    @Test
    fun shortCertificateCannotSpendItsLastReminderBeforeItStarts() {
        for (zone in zones) {
            val first = LocalDate.of(2028, 2, 29).atTime(17, 0).atZone(zone).toInstant()
            val expiry = LocalDate.of(2028, 3, 2).atTime(12, 0).atZone(zone).toInstant()
            val summary = CertificateSummary("Demo", "Emisor", first, expiry)
            val before = first.minusSeconds(20 * 86_400L)
            val available = CertificateExpiryReminder(7, first)
            assertEquals(available, CertificateExpiryReminderPolicy.next(summary, before, zone))
            assertEquals(available, CertificateExpiryReminderPolicy.next(summary, first, zone))
            assertNull(CertificateExpiryReminderPolicy.next(summary, first, zone, setOf(7)))
            assertNull(CertificateExpiryReminderPolicy.next(summary.copy(validFrom = expiry), before, zone))
            val invertedValidity = summary.copy(validFrom = expiry.plusNanos(1))
            assertNull(CertificateExpiryReminderPolicy.next(invertedValidity, before, zone))
        }
    }

    @Test
    fun datesAcrossMidnightDstAndLeapDaysMatchTheCivilCalendar() {
        val random = Random(150401)
        val landmarks = listOf("2024-02-29", "2026-03-29", "2026-10-25", "2028-02-29").map(LocalDate::parse)
        val thresholds = listOf(0L, 1L, 6L, 7L, 8L, 29L, 30L, 31L, 365L)
        repeat(810) { index ->
            val zone = zones[index % zones.size]
            val day = if (index < 108) landmarks[(index / 3) % landmarks.size]
            else LocalDate.of(2018, 1, 1).plusDays(random.nextLong(10_000))
            val offset = thresholds[(index / 3) % thresholds.size]
            val now = day.atTime(if (random.nextBoolean()) LocalTime.MIN else LocalTime.MAX).atZone(zone).toInstant()
            val end = day.plusDays(offset).atTime(if (random.nextBoolean()) LocalTime.MIN else LocalTime.MAX)
                .atZone(zone).toInstant()
            val expected = when {
                now > end -> CertificateExpirationWindow.EXPIRED
                offset == 0L -> CertificateExpirationWindow.TODAY
                offset <= 7 -> CertificateExpirationWindow.WITHIN_SEVEN_DAYS
                offset <= 30 -> CertificateExpirationWindow.WITHIN_THIRTY_DAYS
                else -> null
            }
            assertEquals(expected, CertificateExpirationPolicy.warning(end, now, zone)?.window)
            assertEquals(offset, CertificateExpirationPolicy.calendarDaysRemaining(end, now, zone))
            val start = day.plusDays(random.nextLong(-35, 32)).atTime(12, 0).atZone(zone).toInstant()
            assertNext(start, end, now, zone)
        }
    }

    private fun assertNext(start: Instant, end: Instant, now: Instant, zone: ZoneId) {
        val summary = CertificateSummary("Demo", "Demo", start, end)
        val due = maxOf(now, start)
        val expiryDay = end.atZone(zone).toLocalDate()
        val days = expiryDay.toEpochDay() - due.atZone(zone).toLocalDate().toEpochDay()
        val threshold = if (days > 7) 30 else 7
        val expected = if (due >= end || days <= 0) null else CertificateExpiryReminder(
            threshold, maxOf(start, expiryDay.minusDays(threshold.toLong()).atStartOfDay(zone).toInstant()),
        )
        assertEquals(expected, CertificateExpiryReminderPolicy.next(summary, now, zone))
    }

    @Test
    fun catalogPersistedNamesKeepTheOriginalExtensionAndGrantIdentity() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val file = File(temporaryFolder.root, "names.preferences_pb")
            val store = PreferencesCertificateReferenceStore(PreferenceDataStoreFactory.create(scope = scope) { file })
            val providerName = "Certificado de Peña".repeat(24) + ".pFx"
            var queries = 0
            val access = object : CertificateDocumentAccess {
                override fun queryMetadata(uri: Uri): CertificateDocumentMetadata {
                    queries++
                    return CertificateDocumentMetadata(providerName, "application/octet-stream", 400)
                }
                override fun open(uri: Uri): Nothing = error("catalogue must not read the private key")
                override fun takePersistableReadPermission(uri: Uri) = Unit
                override fun releasePersistableReadPermission(uri: Uri) = Unit
            }
            val catalog = CertificateFileCatalog(access, store)
            val uris = listOf(Uri.parse("content://demo/a"), Uri.parse("content://demo/b"))
            val added = uris.map { (catalog.add(it) as CertificateSelectionResult.Success).reference }
            assertEquals(uris, added.map { it.uri })
            assertEquals(added, store.readCatalog().entries.map { it.reference })
            assertEquals(2, queries)
            assertTrue(added.first().displayName.endsWith(".pFx"))
            assertTrue(added.last().displayName.endsWith(" (2).pFx"))
            assertTrue(added.all { it.displayName.length <= 256 })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun labelCollisionsUseTheFirstFreeNumberWithoutBreakingAnAccentOrSurrogatePair() {
        val existing = listOf("PEÑA.P12", "Peña (2).p12", "Peña (4).p12")
        assertEquals("Pen\u0303a (3).p12", catalogFileLabel("Pen\u0303a.p12", existing))
        assertEquals("Peña (3).p12", catalogFileLabel("Peña (2).p12", existing))
        val stem = "ú".repeat(251)
        assertEquals(stem + ".pfx", catalogFileLabel(stem + "📁nombre.pfx", emptyList()))
    }

    @Test
    fun seededFileSetsHaveUniqueBoundedStableNamesAndPreserveTheSuffix() {
        val random = Random(150404)
        repeat(400) {
            val stem = listOf("Certificado", "Peña", "Pen\u0303a", "Núria", "Íñigo📁", "ç").random(random)
                .repeat(random.nextInt(1, 90))
            val ext = listOf(".p12", ".pfx", ".PFX", ".P12").random(random)
            val seen = mutableListOf<String>()
            repeat(random.nextInt(2, 17)) { number ->
                val raw = (if (number % 2 == 0) stem else stem.uppercase(Locale.ROOT)) + ext
                val chosen = catalogFileLabel(raw, seen)
                assertEquals(chosen, catalogFileLabel(raw, seen.reversed()))
                assertTrue(chosen.endsWith(ext))
                assertTrue(chosen.length <= 256)
                assertTrue(chosen.codePoints().noneMatch { Character.getType(it) == Character.SURROGATE.toInt() })
                seen += chosen
            }
            val folded = seen.map { Normalizer.normalize(it, Normalizer.Form.NFC).lowercase(Locale.ROOT) }.toSet()
            assertEquals(seen.size, folded.size)
        }
    }
}
