package dev.junta.firmamobile.ui

import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.CertificateValidityStatus
import dev.junta.firmamobile.certificate.StoredCertificateEntry
import dev.junta.firmamobile.certificate.StoredKeystoreLevel
import dev.junta.firmamobile.certificate.StoredSigningKeyReference
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

@RunWith(Parameterized::class)
internal class Wave23SavedCertificateDetailsTest(
    private val metadata: String,
    private val validity: CertificateValidityStatus,
    private val selected: Boolean,
) {
    @Test
    fun summaryRetainsDatesAndWarningsWithoutInventingValidity() {
        val summary = when (metadata) {
            "key-only" -> null
            "missing-issuer" -> CertificateSummary("Owner", "", START, END)
            "missing-date" -> CertificateSummary("Owner", "CA", START, Instant.MAX)
            else -> CertificateSummary("Owner", "CA", START, END)
        }
        val row = SavedCertificateRowPresentation(keyEntry("a"), selected, summary)
        val clock = CertificateClockSnapshot(timeFor(validity), ZoneOffset.UTC)
        val display = wave23SavedSummary(row, clock, Locale.ENGLISH)
        when (metadata) {
            "key-only" -> {
                assertNull(display.expiry)
                assertNull(display.status)
                assertEquals(R.string.wave11_saved_cert_unavailable_details, display.missingDetailsRes)
            }
            "missing-date" -> {
                assertNull(display.expiry)
                assertFalse(display.status == CertificateValidityStatus.VALID)
                assertEquals(
                    CertificateValidityStatus.NOT_YET_VALID.takeIf { validity == it },
                    display.status,
                )
            }
            else -> {
                assertEquals(row.expiryText(Locale.ENGLISH, ZoneOffset.UTC), display.expiry)
                assertEquals(validity, display.status)
                assertEquals(validity != CertificateValidityStatus.VALID, display.warning)
            }
        }
        assertEquals(selected, row.selected)
    }

    @Test
    fun seededExpansionSurvivesReorderSelectionAndClockTicksAndPrunesDeletedIds() {
        val random = Random(2302)
        val ids = (0..7).map { "id-$it" }
        var entries = ids.toSet()
        var expanded = emptySet<String>()
        val oracle = mutableSetOf<String>()
        repeat(160) { step ->
            val id = ids.random(random)
            when (random.nextInt(4)) {
                0 -> {
                    expanded = toggleSavedDetails(expanded, entries, id)
                    if (id in entries && !oracle.add(id)) oracle.remove(id)
                }
                1 -> {
                    entries = entries - id
                    oracle.remove(id)
                }
                2 -> entries = entries + id
                else -> {
                    // A selection/clock tick can change order and temporal status, not the identity.
                    val row = SavedCertificateRowPresentation(
                        keyEntry(id), step % 2 == 0,
                        CertificateSummary("Owner", "", START, END),
                    )
                    wave23SavedSummary(row, CertificateClockSnapshot(START.plusSeconds(step.toLong()),
                        ZoneOffset.UTC), Locale.ENGLISH)
                }
            }
            entries = entries.shuffled(random).toSet()
            expanded = retainSavedDetails(expanded, entries)
            assertEquals(oracle, expanded)
            assertTrue(entries.containsAll(expanded))
        }
    }

    private fun keyEntry(id: String) = StoredCertificateEntry(
        id, 1, null,
        StoredSigningKeyReference(1, "dev.junta.firmamobile.signing_key_v1." + "a".repeat(32),
            StoredKeystoreLevel.TEE, "b".repeat(64), "Owner"),
    )

    private fun timeFor(status: CertificateValidityStatus): Instant = when (status) {
        CertificateValidityStatus.VALID -> START
        CertificateValidityStatus.EXPIRING_SOON -> END.minusSeconds(3600)
        CertificateValidityStatus.EXPIRED -> END.plusNanos(1)
        CertificateValidityStatus.NOT_YET_VALID -> START.minusNanos(1)
    }

    companion object {
        private val START = Instant.parse("2025-01-01T00:00:00Z")
        private val END = Instant.parse("2026-01-01T00:00:00Z")

        @JvmStatic
        @Parameterized.Parameters(name = "{0}, {1}, selected={2}")
        fun cases(): Collection<Array<Any>> =
            listOf("complete", "missing-issuer", "missing-date", "key-only").flatMap { metadata ->
                CertificateValidityStatus.entries.flatMap { status ->
                    listOf(false, true).map { selected -> arrayOf<Any>(metadata, status, selected) }
                }
            }
    }
}
