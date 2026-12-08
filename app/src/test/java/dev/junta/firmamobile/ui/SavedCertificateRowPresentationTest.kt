package dev.junta.firmamobile.ui

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.CertificateValidityStatus
import dev.junta.firmamobile.certificate.StoredCertificateEntry
import dev.junta.firmamobile.certificate.StoredCertificateReference
import dev.junta.firmamobile.certificate.StoredKeystoreLevel
import dev.junta.firmamobile.certificate.StoredSigningKeyReference
import dev.junta.firmamobile.certificate.KeystoreSigningKeyImporter
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class SavedCertificateRowPresentationTest {
    @get:Rule
    val compose = createComposeRule()

    private val end = Instant.parse("2028-03-26T23:30:00Z")
    private val start = end.minusSeconds(365L * 86_400)
    private val zone = ZoneId.of("Europe/Madrid")
    private val summary = CertificateSummary("María Pérez", "AC de prueba", start, end)

    @Test
    fun selectedFileIsVisibleFirstWithItsLatestDetailsEvenWhenNamesMatch() {
        val file = entry("chosen", null)
        val other = entry("other", summary.copy(issuerName = "Otra AC"))
        val rows = savedCertificateRows(
            CertificateUiState.Unlocked(requireNotNull(file.reference), summary),
            SavedCertificatesUiState(listOf(other, file)),
        )
        assertEquals(listOf(file, other), rows.map { it.entry })
        assertEquals(listOf(true, false), rows.map { it.selected })
        assertEquals(listOf(summary, other.reference?.summary), rows.map { it.summary })
        assertEquals(listOf(false, true), rows.map { it.removableHere })
    }

    @Test
    fun validityUsesInclusiveExpiryAndTheUsersLocalDate() {
        val row = SavedCertificateRowPresentation(entry("certificate", summary), false, summary)
        assertEquals(CertificateValidityStatus.EXPIRING_SOON, row.validity(CertificateClockSnapshot(end, zone)))
        assertEquals(CertificateValidityStatus.EXPIRED, row.validity(CertificateClockSnapshot(end.plusNanos(1), zone)))
        val notYet = CertificateClockSnapshot(start.minusNanos(1), zone)
        assertEquals(CertificateValidityStatus.NOT_YET_VALID, row.validity(notYet))
        assertEquals(CertificateValidityStatus.VALID, row.validity(CertificateClockSnapshot(start, zone)))
        for (tag in listOf("es", "en", "ca", "eu", "gl")) {
            val locale = Locale.forLanguageTag(tag)
            val day = end.atZone(zone).toLocalDate()
            assertEquals(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(day),
                row.expiryText(locale, zone))
        }
    }

    @Test
    fun seededCataloguePreservesAllEntriesAndNeverChoosesByDisplayName() {
        val random = Random(814731)
        val zones = listOf(zone, ZoneId.of("Atlantic/Canary"), ZoneId.of("UTC"))
        repeat(240) { turn ->
            val entries = List(random.nextInt(2, 10)) { index ->
                val expiry = end.plusSeconds(random.nextLong(-80, 80) * 86_400)
                entry("$turn-$index", if (index % 3 == 0) null else summary.copy(validUntil = expiry))
            }.shuffled(random)
            val active = entries.random(random)
            val rows = savedCertificateRows(CertificateUiState.Locked(requireNotNull(active.reference), null, null),
                SavedCertificatesUiState(entries))
            assertEquals(active, rows.single { it.selected }.entry)
            assertEquals(listOf(active) + entries.filterNot { it == active }, rows.map { it.entry })
            for (row in rows) {
                val clock = CertificateClockSnapshot(end, zones.random(random))
                val record = row.entry.reference?.summary
                if (record == null) {
                    assertNull(row.expiryText(Locale.ENGLISH, clock.zone))
                    assertNull(row.validity(clock))
                } else {
                    assertEquals(clock.validity(record).status, row.validity(clock))
                }
            }
        }
    }

    @Test
    fun metadataHintDependsOnSourceAndDetailsNotSelection() {
        val key = keyEntry("hardware", StoredKeystoreLevel.STRONGBOX)
        val file = entry("file", null)
        val entries = listOf(key, file)
        val states = listOf(
            CertificateUiState.NoCertificate() to key,
            CertificateUiState.Locked(requireNotNull(file.reference), null, null) to file,
            CertificateUiState.Unlocked(requireNotNull(file.reference), summary) to file,
        )
        for ((state, active) in states) {
            val rows = savedCertificateRows(state, SavedCertificatesUiState(entries, activeKey = key))
            assertEquals(active, rows.single { it.selected }.entry)
            assertEquals(R.string.wave11_saved_cert_unavailable_details, rows.single { it.entry == key }.missingDetailsRes)
            assertEquals(
                if (state is CertificateUiState.Unlocked) null else R.string.wave11_saved_cert_unlock_details,
                rows.single { it.entry == file }.missingDetailsRes,
            )
        }
    }

    @Test
    fun seededMetadataHintsPreserveKeyAndFileDistinction() {
        val random = Random(0xB11C)
        repeat(300) { turn ->
            val key = keyEntry("key-$turn", StoredKeystoreLevel.entries.random(random))
            val file = entry("file-$turn", null)
            val known = entry("known-$turn", summary)
            val entries = listOf(key, file, known).shuffled(random)
            val active = entries.random(random)
            val state = when (active) {
                key -> CertificateUiState.NoCertificate()
                file -> if (random.nextBoolean()) {
                    CertificateUiState.Unlocked(requireNotNull(file.reference), summary)
                } else CertificateUiState.Locked(requireNotNull(file.reference), null, null)
                else -> CertificateUiState.Unlocked(requireNotNull(known.reference), summary)
            }
            val rows = savedCertificateRows(state, SavedCertificatesUiState(entries, activeKey = key))
            assertEquals(active, rows.single { it.selected }.entry)
            for (row in rows) {
                val expected = when {
                    row.entry == key -> R.string.wave11_saved_cert_unavailable_details
                    row.entry == known || (row.entry == active && state is CertificateUiState.Unlocked) -> null
                    else -> R.string.wave11_saved_cert_unlock_details
                }
                assertEquals(expected, row.missingDetailsRes)
            }
        }
    }

    @Test
    fun lockedFileAtDoubleTextScaleHasHonestDetailsAndNoSwitchOrInactiveDeletion() {
        val file = entry("current", null)
        val other = entry("another", summary)
        val calls = mutableListOf<String>()
        val actions = SavedCertificatesActions(SavedCertificatesUiState(listOf(other, file)),
            { calls += "add" }, { calls += "switch" }, { calls += "remove" })
        compose.setContent {
            val density = Density(LocalDensity.current.density, 2f)
            CompositionLocalProvider(LocalSavedCertificates provides actions, LocalDensity provides density) {
                JuntaFirmaTheme {
                    Box(Modifier.width(250.dp)) {
                        savedCertificatesSection(CertificateUiState.Locked(requireNotNull(file.reference), null, null))
                    }
                }
            }
        }
        val context = ApplicationProvider.getApplicationContext<Context>()
        compose.onNodeWithTag("current-saved-certificate-current").assertExists()
        val useLabel = context.getString(R.string.saved_certificate_use_named, "current.p12")
        val use = compose.onNodeWithContentDescription(useLabel)
        use.assertIsNotEnabled()
        val info = compose.onNodeWithText(context.getString(R.string.wave11_saved_cert_unlock_details))
            .fetchSemanticsNode().boundsInRoot
        val action = use.fetchSemanticsNode().boundsInRoot
        assertTrue("The selection control must wrap below the identity", action.top >= info.bottom)
        compose.onNodeWithContentDescription(context.getString(R.string.saved_certificate_remove_named, "current.p12"))
            .assertDoesNotExist()
        compose.runOnIdle { assertTrue(calls.isEmpty()) }
    }

    private fun keyEntry(id: String, level: StoredKeystoreLevel) = StoredCertificateEntry(
        id, 1, null,
        StoredSigningKeyReference(1, KeystoreSigningKeyImporter.ALIAS_PREFIX + "a".repeat(32),
            level, "b".repeat(64), "$id.p12"),
    )

    private fun entry(id: String, details: CertificateSummary?) = StoredCertificateEntry(
        id, 1,
        StoredCertificateReference(Uri.parse("content://documents/$id"), "$id.p12", "application/x-pkcs12", 1, details),
    )
}
