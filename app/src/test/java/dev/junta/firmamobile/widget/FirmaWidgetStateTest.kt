package dev.junta.firmamobile.widget

import android.net.Uri
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.STORED_DEFAULT_CERTIFICATE_NAME
import dev.junta.firmamobile.certificate.SavedCertificateCatalogSnapshot
import dev.junta.firmamobile.certificate.StoredCertificateCatalog
import dev.junta.firmamobile.certificate.StoredCertificateEntry
import dev.junta.firmamobile.certificate.StoredCertificateReference
import dev.junta.firmamobile.certificate.StoredKeystoreLevel
import dev.junta.firmamobile.certificate.StoredSigningKeyReference
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@ConscryptMode(ConscryptMode.Mode.OFF)
class FirmaWidgetStateTest {

    private val madridZone: ZoneId = ZoneId.of("Europe/Madrid")
    private val now: Instant = ZonedDateTime.of(2026, 12, 11, 10, 0, 0, 0, madridZone).toInstant()

    // --- Privacy masking tests (never leak DNI / NIE / NIF / CIF / IDCES) ---

    @Test
    fun maskOwnerLabel_stripsFnmtDniAndMasksFullName() {
        val masked = FirmaWidgetPrivacy.maskOwnerLabel("GARCIA LOPEZ MARIA - 12345678Z")
        assertEquals("Garcia L.", masked)
        assertFalse(masked!!.contains("12345678"))
        assertFalse(FirmaWidgetPrivacy.containsSensitiveIdentifier(masked))
    }

    @Test
    fun maskOwnerLabel_stripsPrefixedNifDniAndPunctuatedFormats() {
        val samples = listOf(
            "PEREZ GOMEZ JUAN - NIF 87654321X",
            "PEREZ GOMEZ JUAN - DNI: 12.345.678-A",
            "PEREZ GOMEZ JUAN (12345678-Z)",
        )
        for (sample in samples) {
            val masked = FirmaWidgetPrivacy.maskOwnerLabel(sample)
            assertEquals("Failed for $sample", "Perez G.", masked)
            assertFalse("Leaked ID for $sample: $masked", FirmaWidgetPrivacy.containsSensitiveIdentifier(masked!!))
        }
    }

    @Test
    fun maskOwnerLabel_stripsAllNieVariants() {
        val samples = listOf(
            "IVANOV IVAN - NIE X1234567L",
            "IVANOV IVAN - Y9876543T",
            "IVANOV IVAN - Z-0011223-A",
            "IVANOV IVAN - IDCES-X1234567L",
        )
        for (sample in samples) {
            val masked = FirmaWidgetPrivacy.maskOwnerLabel(sample)
            assertEquals("Failed for $sample", "Ivanov I.", masked)
            assertFalse(masked!!.contains("1234567"))
            assertFalse(masked.contains("9876543"))
            assertFalse(masked.contains("0011223"))
            assertFalse(FirmaWidgetPrivacy.containsSensitiveIdentifier(masked))
        }
    }

    @Test
    fun maskOwnerLabel_extractsFromX500DistinguishedNameWithoutSerialNumber() {
        val cnDn = "CN=GARCIA LOPEZ MARIA - 12345678Z, SERIALNUMBER=IDCES-12345678Z, C=ES"
        assertEquals("Garcia L.", FirmaWidgetPrivacy.maskOwnerLabel(cnDn))

        val givenSurnameDn = "SERIALNUMBER=IDCES-X1234567L, GIVENNAME=ELENA, SURNAME=SMIRNOVA, C=ES"
        assertEquals("Elena S.", FirmaWidgetPrivacy.maskOwnerLabel(givenSurnameDn))

        val serialOnlyDn = "SERIALNUMBER=IDCES-12345678Z, 2.5.4.5=IDCES-12345678Z, C=ES"
        assertNull(FirmaWidgetPrivacy.maskOwnerLabel(serialOnlyDn))
    }

    @Test
    fun maskOwnerLabel_stripsCifAndPkcs12FilenamesWithIds() {
        assertEquals("Empresa E.", FirmaWidgetPrivacy.maskOwnerLabel("EMPRESA EJEMPLO SL - CIF B12345678"))
        assertEquals("Fnmt", FirmaWidgetPrivacy.maskOwnerLabel("12345678Z_fnmt.p12"))
        assertEquals("Cert", FirmaWidgetPrivacy.maskOwnerLabel("cert_X1234567L.pfx"))
        assertNull(FirmaWidgetPrivacy.maskOwnerLabel("12345678Z.p12"))
        assertNull(FirmaWidgetPrivacy.maskOwnerLabel("NIE X1234567L"))
    }

    @Test
    fun maskOwnerLabel_returnsNullForBlankOrDefaultPlaceholder() {
        assertNull(FirmaWidgetPrivacy.maskOwnerLabel(null))
        assertNull(FirmaWidgetPrivacy.maskOwnerLabel("   "))
        assertNull(FirmaWidgetPrivacy.maskOwnerLabel(STORED_DEFAULT_CERTIFICATE_NAME))
    }

    @Test
    fun formatter_defenseInDepthBlocksUnmaskedDniOrNiePassedDirectlyInState() {
        val leakyState = FirmaWidgetState(
            status = WidgetCertStatus.ACTIVE,
            daysRemaining = 120L,
            maskedOwnerLabel = "MARIA 12345678Z",
        )
        val copyEs = FirmaWidgetFormatter.format(leakyState, WidgetLocale.ES)
        assertEquals("Certificado digital", copyEs.ownerLine)
        assertFalse(copyEs.ownerLine.contains("12345678Z"))

        val leakyNieState = leakyState.copy(maskedOwnerLabel = "X1234567L")
        val copyRu = FirmaWidgetFormatter.format(leakyNieState, WidgetLocale.RU)
        assertEquals("Цифровой сертификат", copyRu.ownerLine)
        assertFalse(copyRu.ownerLine.contains("X1234567L"))
    }

    // --- Status & day countdown threshold tests ---

    @Test
    fun fromSnapshot_emptySnapshotProducesNoCertificate() {
        val snapshot = SavedCertificateCatalogSnapshot(
            savedEntries = emptyList(),
            hasPendingKeyDeletion = false,
            currentKeyEntry = null,
        )
        val state = FirmaWidgetState.fromSnapshot(snapshot, now, madridZone)
        assertEquals(WidgetCertStatus.NO_CERTIFICATE, state.status)
        assertNull(state.daysRemaining)
        assertNull(state.maskedOwnerLabel)
    }

    @Test
    fun fromSummary_missingSummaryProducesNoCertificateWithMaskedFallback() {
        val state = FirmaWidgetState.fromSummary(
            summary = null,
            fallbackLabel = "12345678Z_personal.p12",
            now = now,
            zoneId = madridZone,
        )
        assertEquals(WidgetCertStatus.NO_CERTIFICATE, state.status)
        assertNull(state.daysRemaining)
        assertEquals("Personal", state.maskedOwnerLabel)
    }

    @Test
    fun fromSummary_dayCountdownThresholdsAcrossActiveRenewalAndExpired() {
        // 61 calendar days -> ACTIVE (just outside 60-day FNMT renewal window)
        val active61 = FirmaWidgetState.fromSummary(
            summary = summaryExpiringInDays(61L),
            now = now,
            zoneId = madridZone,
        )
        assertEquals(WidgetCertStatus.ACTIVE, active61.status)
        assertEquals(61L, active61.daysRemaining)

        // 60 calendar days -> RENEWAL_WINDOW (exact boundary)
        val renewal60 = FirmaWidgetState.fromSummary(
            summary = summaryExpiringInDays(60L),
            now = now,
            zoneId = madridZone,
        )
        assertEquals(WidgetCertStatus.RENEWAL_WINDOW, renewal60.status)
        assertEquals(60L, renewal60.daysRemaining)

        // 1 calendar day -> RENEWAL_WINDOW
        val renewal1 = FirmaWidgetState.fromSummary(
            summary = summaryExpiringInDays(1L),
            now = now,
            zoneId = madridZone,
        )
        assertEquals(WidgetCertStatus.RENEWAL_WINDOW, renewal1.status)
        assertEquals(1L, renewal1.daysRemaining)

        // Later same day (notAfter still in future) -> RENEWAL_WINDOW with 0 days remaining
        val expiresToday = FirmaWidgetState.fromSummary(
            summary = CertificateSummary(
                ownerName = "GARCIA LOPEZ MARIA - 12345678Z",
                issuerName = "FNMT",
                validFrom = now.minusSeconds(86_400L),
                validUntil = now.plusSeconds(3_600L),
            ),
            now = now,
            zoneId = madridZone,
        )
        assertEquals(WidgetCertStatus.RENEWAL_WINDOW, expiresToday.status)
        assertEquals(0L, expiresToday.daysRemaining)

        // 1 second past notAfter -> EXPIRED
        val expiredJustNow = FirmaWidgetState.fromSummary(
            summary = CertificateSummary(
                ownerName = "GARCIA LOPEZ MARIA - 12345678Z",
                issuerName = "FNMT",
                validFrom = now.minusSeconds(86_400L * 365L),
                validUntil = now.minusSeconds(1L),
            ),
            now = now,
            zoneId = madridZone,
        )
        assertEquals(WidgetCertStatus.EXPIRED, expiredJustNow.status)
        assertEquals(0L, expiredJustNow.daysRemaining)
    }

    @Test
    fun fromSnapshot_prefersCurrentKeyEntryOverOtherSavedEntries() {
        val inactiveEntry = entryWithSummary(
            id = "00000000-0000-0000-0000-000000000001",
            ownerName = "INACTIVE PERSON - 11111111A",
            validUntil = now.minusSeconds(86_400L),
        )
        val activeKeyEntry = entryWithSummary(
            id = "00000000-0000-0000-0000-000000000002",
            ownerName = "ACTIVE HOLDER - 22222222B",
            validUntil = ZonedDateTime.of(2027, 6, 11, 10, 0, 0, 0, madridZone).toInstant(),
            withKey = true,
        )
        val snapshot = SavedCertificateCatalogSnapshot(
            savedEntries = listOf(inactiveEntry, activeKeyEntry),
            hasPendingKeyDeletion = false,
            currentKeyEntry = activeKeyEntry,
        )
        val state = FirmaWidgetState.fromSnapshot(snapshot, now, madridZone)
        assertEquals(WidgetCertStatus.ACTIVE, state.status)
        assertEquals("Active H.", state.maskedOwnerLabel)
        assertTrue((state.daysRemaining ?: 0L) > 60L)
    }

    @Test
    fun fromCatalog_prefersActiveEntryOverFirstEntry() {
        val expiredEntry = entryWithSummary(
            id = "00000000-0000-0000-0000-000000000001",
            ownerName = "OLD USER - 11111111A",
            validUntil = now.minusSeconds(3_600L),
        )
        val activeEntry = entryWithSummary(
            id = "00000000-0000-0000-0000-000000000002",
            ownerName = "CURRENT USER - 33333333C",
            validUntil = ZonedDateTime.of(2027, 1, 10, 10, 0, 0, 0, madridZone).toInstant(),
        )
        val catalog = StoredCertificateCatalog(
            entries = listOf(expiredEntry, activeEntry),
            activeId = activeEntry.id,
        )
        val state = FirmaWidgetState.fromCatalog(catalog, now, madridZone)
        assertEquals(WidgetCertStatus.RENEWAL_WINDOW, state.status)
        assertEquals(30L, state.daysRemaining)
        assertEquals("Current U.", state.maskedOwnerLabel)
    }

    // --- Localization tests (ES / EN / RU) ---

    @Test
    fun widgetLocale_mapsDeviceLocalesCleanly() {
        assertEquals(WidgetLocale.RU, WidgetLocale.fromLocale(Locale.forLanguageTag("ru-RU")))
        assertEquals(WidgetLocale.EN, WidgetLocale.fromLocale(Locale.US))
        assertEquals(WidgetLocale.ES, WidgetLocale.fromLocale(Locale.forLanguageTag("es-ES")))
        assertEquals(WidgetLocale.ES, WidgetLocale.fromLocale(Locale.forLanguageTag("ca-ES")))
        assertEquals(WidgetLocale.ES, WidgetLocale.fromLocale(Locale.FRANCE))
    }

    @Test
    fun formatter_formatsAllFourStatusesInSpanishEnglishAndRussian() {
        val active = FirmaWidgetState(WidgetCertStatus.ACTIVE, 120L, "Garcia L.")
        val renewal = FirmaWidgetState(WidgetCertStatus.RENEWAL_WINDOW, 14L, "Garcia L.")
        val renewalToday = FirmaWidgetState(WidgetCertStatus.RENEWAL_WINDOW, 0L, "Garcia L.")
        val expired = FirmaWidgetState(WidgetCertStatus.EXPIRED, 0L, "Garcia L.")
        val empty = FirmaWidgetState(WidgetCertStatus.NO_CERTIFICATE, null, null)

        // Spanish
        val esActive = FirmaWidgetFormatter.format(active, WidgetLocale.ES)
        assertEquals("Activo", esActive.statusBadge)
        assertEquals("Válido · 120 días", esActive.statusDetail)
        assertEquals("Firmar PDF", esActive.signPdfActionLabel)
        assertEquals("Portales", esActive.openCatalogActionLabel)

        val esRenewal = FirmaWidgetFormatter.format(renewal, WidgetLocale.ES)
        assertEquals("Renovar pronto", esRenewal.statusBadge)
        assertEquals("Caduca en 14 días · Renovar", esRenewal.statusDetail)

        assertEquals("Caduca hoy · Renovar", FirmaWidgetFormatter.format(renewalToday, WidgetLocale.ES).statusDetail)
        assertEquals("Caducado", FirmaWidgetFormatter.format(expired, WidgetLocale.ES).statusBadge)
        assertEquals("Certificado caducado", FirmaWidgetFormatter.format(expired, WidgetLocale.ES).statusDetail)
        assertEquals("Sin certificado", FirmaWidgetFormatter.format(empty, WidgetLocale.ES).statusBadge)
        assertEquals("Sin certificado activo", FirmaWidgetFormatter.format(empty, WidgetLocale.ES).ownerLine)

        // English
        val enActive = FirmaWidgetFormatter.format(active, WidgetLocale.EN)
        assertEquals("Active", enActive.statusBadge)
        assertEquals("Valid · 120 days left", enActive.statusDetail)
        assertEquals("Sign PDF", enActive.signPdfActionLabel)
        assertEquals("Portals", enActive.openCatalogActionLabel)

        val enRenewal = FirmaWidgetFormatter.format(renewal, WidgetLocale.EN)
        assertEquals("Renew soon", enRenewal.statusBadge)
        assertEquals("Expires in 14 days · Renew", enRenewal.statusDetail)

        assertEquals("Expires today · Renew", FirmaWidgetFormatter.format(renewalToday, WidgetLocale.EN).statusDetail)
        assertEquals("Expired", FirmaWidgetFormatter.format(expired, WidgetLocale.EN).statusBadge)
        assertEquals("Certificate expired", FirmaWidgetFormatter.format(expired, WidgetLocale.EN).statusDetail)
        assertEquals("No certificate", FirmaWidgetFormatter.format(empty, WidgetLocale.EN).statusBadge)
        assertEquals("No active certificate", FirmaWidgetFormatter.format(empty, WidgetLocale.EN).ownerLine)

        // Russian
        val ruActive = FirmaWidgetFormatter.format(active, WidgetLocale.RU)
        assertEquals("Активен", ruActive.statusBadge)
        assertEquals("Действителен · ещё 120 дней", ruActive.statusDetail)
        assertEquals("Подписать PDF", ruActive.signPdfActionLabel)
        assertEquals("Порталы", ruActive.openCatalogActionLabel)

        val ruRenewal = FirmaWidgetFormatter.format(renewal, WidgetLocale.RU)
        assertEquals("Скоро продление", ruRenewal.statusBadge)
        assertEquals("Истекает через 14 дней · Продлите", ruRenewal.statusDetail)

        assertEquals("Истекает сегодня · Продлите", FirmaWidgetFormatter.format(renewalToday, WidgetLocale.RU).statusDetail)
        assertEquals("Истёк", FirmaWidgetFormatter.format(expired, WidgetLocale.RU).statusBadge)
        assertEquals("Сертификат истёк", FirmaWidgetFormatter.format(expired, WidgetLocale.RU).statusDetail)
        assertEquals("Нет сертификата", FirmaWidgetFormatter.format(empty, WidgetLocale.RU).statusBadge)
        assertEquals("Сертификат не выбран", FirmaWidgetFormatter.format(empty, WidgetLocale.RU).ownerLine)
    }

    @Test
    fun formatter_handlesSingularAndRussianPluralFormsCorrectly() {
        assertEquals(
            "Caduca en 1 día · Renovar",
            FirmaWidgetFormatter.format(FirmaWidgetState(WidgetCertStatus.RENEWAL_WINDOW, 1L, "Ana M."), WidgetLocale.ES).statusDetail,
        )
        assertEquals(
            "Expires in 1 day · Renew",
            FirmaWidgetFormatter.format(FirmaWidgetState(WidgetCertStatus.RENEWAL_WINDOW, 1L, "Ana M."), WidgetLocale.EN).statusDetail,
        )
        assertEquals("1 день", FirmaWidgetFormatter.formatDaysRu(1L))
        assertEquals("2 дня", FirmaWidgetFormatter.formatDaysRu(2L))
        assertEquals("4 дня", FirmaWidgetFormatter.formatDaysRu(4L))
        assertEquals("5 дней", FirmaWidgetFormatter.formatDaysRu(5L))
        assertEquals("11 дней", FirmaWidgetFormatter.formatDaysRu(11L))
        assertEquals("14 дней", FirmaWidgetFormatter.formatDaysRu(14L))
        assertEquals("21 день", FirmaWidgetFormatter.formatDaysRu(21L))
        assertEquals("23 дня", FirmaWidgetFormatter.formatDaysRu(23L))
        assertEquals("25 дней", FirmaWidgetFormatter.formatDaysRu(25L))
        assertEquals("101 день", FirmaWidgetFormatter.formatDaysRu(101L))
        assertEquals("112 дней", FirmaWidgetFormatter.formatDaysRu(112L))
    }

    private fun summaryExpiringInDays(days: Long): CertificateSummary {
        val validUntil = ZonedDateTime.ofInstant(now, madridZone).plusDays(days).toInstant()
        return CertificateSummary(
            ownerName = "GARCIA LOPEZ MARIA - 12345678Z",
            issuerName = "AC FNMT Usuarios",
            validFrom = now.minusSeconds(86_400L * 365L),
            validUntil = validUntil,
        )
    }

    private fun entryWithSummary(
        id: String,
        ownerName: String,
        validUntil: Instant,
        withKey: Boolean = false,
    ): StoredCertificateEntry {
        val summary = CertificateSummary(
            ownerName = ownerName,
            issuerName = "AC FNMT Usuarios",
            validFrom = now.minusSeconds(86_400L * 365L),
            validUntil = validUntil,
        )
        val reference = StoredCertificateReference(
            uri = Uri.parse("content://dev.junta.firmamobile.test/cert/$id.p12"),
            displayName = "cert.p12",
            mimeType = "application/x-pkcs12",
            size = 4096L,
            summary = summary,
        )
        val key = if (withKey) {
            StoredSigningKeyReference(
                version = 1,
                alias = "jfm_signing_key_${id.replace("-", "")}",
                level = StoredKeystoreLevel.TEE,
                certificateSha256 = "0".repeat(64),
                displayName = ownerName,
            )
        } else {
            null
        }
        return StoredCertificateEntry(
            id = id,
            revision = 1L,
            reference = reference,
            signingKey = key,
        )
    }
}
