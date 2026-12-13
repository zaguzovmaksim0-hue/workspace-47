package dev.junta.firmamobile.browser.print

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowserPrintPolicyTest {
    private val fixedDate = LocalDate.of(2026, 12, 11)

    @Test
    fun allowsValidHttpsGovernmentUrls() {
        val result = BrowserPrintPolicy.evaluateUrl("https://sede.aeat.es/wlpl/REGI-JDIT/justificante")
        assertTrue(result is PrintEligibility.Allowed)
        result as PrintEligibility.Allowed
        assertEquals("sede.aeat.es", result.host)
        assertTrue(BrowserPrintPolicy.isPrintableUrl("https://sede.aeat.es"))
        assertTrue(BrowserPrintPolicy.isPrintableUrl("HTTPS://SEDE.SEG-SOCIAL.GOB.ES:8443/recibo?id=1"))
    }

    @Test
    fun rejectsNonHttpsAndSpecialSchemes() {
        val nonHttps = listOf(
            "about:blank",
            "http://sede.aeat.es",
            "file:///data/local/tmp/secret.html",
            "javascript:window.print()",
            "blob:https://sede.aeat.es/1234",
            "content://dev.junta.firmamobile.fileprovider/doc.pdf",
        )
        for (url in nonHttps) {
            val result = BrowserPrintPolicy.evaluateUrl(url)
            assertEquals(
                "Expected NON_HTTPS_SCHEME for $url",
                PrintEligibility.Rejected(PrintRejectionReason.NON_HTTPS_SCHEME),
                result,
            )
            assertFalse(BrowserPrintPolicy.isPrintableUrl(url))
        }
    }

    @Test
    fun rejectsErrorPagesAndBrowserErrorFlag() {
        val errorUrls = listOf(
            "chrome-error://chromewebdata/",
            "about:neterror?e=dnsNotFound",
            "about:certerror",
            "data:text/html,<h1>Error</h1>",
        )
        for (url in errorUrls) {
            assertEquals(
                "Expected ERROR_PAGE for $url",
                PrintEligibility.Rejected(PrintRejectionReason.ERROR_PAGE),
                BrowserPrintPolicy.evaluateUrl(url),
            )
            assertFalse(BrowserPrintPolicy.isPrintableUrl(url))
        }

        assertEquals(
            PrintEligibility.Rejected(PrintRejectionReason.ERROR_PAGE),
            BrowserPrintPolicy.evaluateUrl("https://sede.aeat.es", hasBrowserError = true),
        )
        assertFalse(BrowserPrintPolicy.isPrintableUrl("https://sede.aeat.es", hasBrowserError = true))
    }

    @Test
    fun rejectsEmptyMalformedAndDisallowedHostSyntaxUrls() {
        assertEquals(
            PrintEligibility.Rejected(PrintRejectionReason.EMPTY_URL),
            BrowserPrintPolicy.evaluateUrl(null),
        )
        assertEquals(
            PrintEligibility.Rejected(PrintRejectionReason.EMPTY_URL),
            BrowserPrintPolicy.evaluateUrl("   "),
        )
        assertEquals(
            PrintEligibility.Rejected(PrintRejectionReason.INVALID_URL),
            BrowserPrintPolicy.evaluateUrl("https://user:pass@sede.aeat.es/recibo"),
        )
        assertEquals(
            PrintEligibility.Rejected(PrintRejectionReason.INVALID_URL),
            BrowserPrintPolicy.evaluateUrl("https://sede.aeat.es/\u0000bad"),
        )
        assertEquals(
            PrintEligibility.Rejected(PrintRejectionReason.DISALLOWED_HOST_SYNTAX),
            BrowserPrintPolicy.evaluateUrl("https://localhost/admin"),
        )
        assertEquals(
            PrintEligibility.Rejected(PrintRejectionReason.DISALLOWED_HOST_SYNTAX),
            BrowserPrintPolicy.evaluateUrl("https://127.0.0.1/receipt"),
        )
    }

    @Test
    fun blocksUncommittedNavigationAndTlsErrors() {
        val uncommitted = PrintPageSnapshot(
            url = "https://sede.aeat.es/justificante",
            isMainFrameCommitted = false,
            hasTlsError = false,
            navigationGeneration = 12L,
        )
        assertEquals(
            PrintEligibility.Rejected(PrintRejectionReason.UNCOMMITTED_NAVIGATION),
            BrowserPrintPolicy.evaluatePage(uncommitted, externalPrintServiceConsentGranted = true),
        )
        assertFalse(BrowserPrintPolicy.isPrintablePage(uncommitted, externalPrintServiceConsentGranted = true))

        val negativeGeneration = PrintPageSnapshot(
            url = "https://sede.aeat.es/justificante",
            isMainFrameCommitted = true,
            navigationGeneration = -1L,
        )
        assertEquals(
            PrintEligibility.Rejected(PrintRejectionReason.UNCOMMITTED_NAVIGATION),
            BrowserPrintPolicy.evaluatePage(negativeGeneration, externalPrintServiceConsentGranted = true),
        )

        val tlsError = PrintPageSnapshot(
            url = "https://sede.aeat.es/justificante",
            isMainFrameCommitted = true,
            hasTlsError = true,
            navigationGeneration = 12L,
        )
        assertEquals(
            PrintEligibility.Rejected(PrintRejectionReason.TLS_ERROR),
            BrowserPrintPolicy.evaluatePage(tlsError, externalPrintServiceConsentGranted = true),
        )

        val validCommitted = PrintPageSnapshot(
            url = "https://sede.aeat.es/justificante",
            isMainFrameCommitted = true,
            hasTlsError = false,
            hasBrowserError = false,
            navigationGeneration = 42L,
        )
        val allowed = BrowserPrintPolicy.evaluatePage(validCommitted, externalPrintServiceConsentGranted = true)
        assertTrue(allowed is PrintEligibility.Allowed)
        assertEquals(42L, (allowed as PrintEligibility.Allowed).navigationGeneration)
    }

    @Test
    fun gatesExportOnExternalPrintServiceConsent() {
        val snapshot = PrintPageSnapshot(
            url = "https://sede.aeat.es/justificante",
            isMainFrameCommitted = true,
            hasTlsError = false,
            navigationGeneration = 7L,
        )

        assertEquals(
            PrintEligibility.Rejected(PrintRejectionReason.EXTERNAL_PRINT_CONSENT_REQUIRED),
            BrowserPrintPolicy.evaluatePage(snapshot),
        )
        assertFalse(BrowserPrintPolicy.isPrintablePage(snapshot))
        assertEquals(
            PrintEligibility.Rejected(PrintRejectionReason.EXTERNAL_PRINT_CONSENT_REQUIRED),
            BrowserPrintPolicy.evaluateUrl(
                rawUrl = "https://sede.aeat.es/justificante",
                externalPrintServiceConsentGranted = false,
            ),
        )
        assertTrue(BrowserPrintPolicy.isPrintablePage(snapshot, externalPrintServiceConsentGranted = true))
        assertFalse(BrowserPdfExportOptions().externalPrintServiceConsentGranted)
    }

    @Test
    fun buildsPrivacySafeGenericJobNameIgnoringPageTitlePii() {
        val jobName = BrowserPrintPolicy.buildJobName(
            url = "https://sede.aeat.es/wlpl/REGI-JDIT/justificante",
            pageTitle = "Justificante IRPF - María García López - DNI 12345678Z - Expediente 2026/998877",
            date = fixedDate,
        )
        assertEquals("FirmaMobile_sede.aeat.es_2026-12-11.pdf", jobName)
        assertFalse(jobName.contains("Maria", ignoreCase = true))
        assertFalse(jobName.contains("Garcia", ignoreCase = true))
        assertFalse(jobName.contains("12345678Z"))
        assertFalse(jobName.contains("998877"))
        assertTrue(jobName.all { it.code < 128 })

        val nieAndTraversal = BrowserPrintPolicy.buildJobName(
            url = "https://sede.seg-social.gob.es/recibo",
            pageTitle = "../../NIE X1234567L Juan Pérez\u0000\r\n",
            date = fixedDate,
        )
        assertEquals("FirmaMobile_sede.seg-social.gob.es_2026-12-11.pdf", nieAndTraversal)
        assertFalse(nieAndTraversal.contains("X1234567L"))
        assertFalse(nieAndTraversal.contains(".."))

        val missingUrl = BrowserPrintPolicy.buildJobName(
            url = "about:blank",
            pageTitle = "Certificado DNI 00000000T",
            date = fixedDate,
        )
        assertEquals("FirmaMobile_Document_2026-12-11.pdf", missingUrl)
    }

    @Test
    fun enforcesStrictLengthBoundsAndAsciiSafetyForLongHosts() {
        val longSubdomain = "a".repeat(50) + "." + "b".repeat(50) + ".gob.es"

        val jobName = BrowserPrintPolicy.buildJobName(
            url = "https://$longSubdomain/documento",
            pageTitle = "DNI 12345678Z",
            date = fixedDate,
        )

        assertTrue(
            "Job name length ${jobName.length} exceeded ${BrowserPrintPolicy.MAX_JOB_NAME_LENGTH}: $jobName",
            jobName.length <= BrowserPrintPolicy.MAX_JOB_NAME_LENGTH,
        )
        assertTrue(jobName.startsWith("FirmaMobile_"))
        assertTrue(jobName.endsWith("_2026-12-11.pdf"))
        assertFalse(jobName.contains("12345678Z"))
        assertTrue(jobName.all { it.code < 128 })

        val reservedHost = BrowserPrintPolicy.buildJobName(
            url = "https://con.es/doc",
            pageTitle = "Secret Title",
            date = fixedDate,
        )
        assertEquals("FirmaMobile_Document_2026-12-11.pdf", reservedHost)
    }

    @Test
    fun sanitizesJobNameOverrideStrictlyAndFallsBackToGenericDocument() {
        val defaults = BrowserPdfExportOptions()
        assertNull(defaults.jobNameOverride)
        assertEquals("FirmaMobile_Document", defaults.resolvedJobName)

        val explicitGeneric = BrowserPdfExportOptions(
            externalPrintServiceConsentGranted = true,
            isMainFrameCommitted = true,
            hasBrowserError = false,
            hasTlsError = false,
            navigationGeneration = 3L,
            jobNameOverride = "FirmaMobile_Document",
        )
        assertEquals("FirmaMobile_Document", explicitGeneric.resolvedJobName)

        val customAllowed = BrowserPdfExportOptions(jobNameOverride = "Receipt-2026_A4")
        assertEquals("Receipt-2026_A4", customAllowed.resolvedJobName)

        val sanitized = BrowserPrintPolicy.sanitizeJobNameOverride("../Justificante María\r\n?id=1")
        assertEquals("Justificante_Mar_a_id_1", sanitized)
        assertTrue(sanitized.matches(Regex("[A-Za-z0-9_-]+")))

        val longOverride = "A".repeat(BrowserPrintPolicy.MAX_JOB_NAME_OVERRIDE_LENGTH + 40)
        val truncated = BrowserPrintPolicy.sanitizeJobNameOverride(longOverride)
        assertEquals(BrowserPrintPolicy.MAX_JOB_NAME_OVERRIDE_LENGTH, truncated.length)
        assertTrue(truncated.matches(Regex("[A-Za-z0-9_-]+")))

        val fallbackInputs = listOf(
            null, "", "   ", "../../..", "日本語/🚀", "---___", "CON", "nul", "com1", "LPT9",
        )
        for (input in fallbackInputs) {
            assertEquals(
                "Expected generic fallback for <$input>",
                "FirmaMobile_Document",
                BrowserPrintPolicy.sanitizeJobNameOverride(input),
            )
        }
    }

    @Test
    fun providesSensibleIsoA4PrintAttributes() {
        val portrait = BrowserPrintPolicy.defaultPrintAttributes()
        assertEquals("ISO_A4", portrait.mediaSizeId)
        assertEquals(8270, portrait.widthMils)
        assertEquals(11690, portrait.heightMils)
        assertEquals(PrintOrientation.PORTRAIT, portrait.orientation)
        assertEquals(PrintColorMode.COLOR, portrait.colorMode)
        assertEquals(300, portrait.horizontalDpi)
        assertEquals(300, portrait.verticalDpi)
        assertEquals(0, portrait.minMarginsMils)

        val landscape = BrowserPrintPolicy.defaultPrintAttributes(
            orientation = PrintOrientation.LANDSCAPE,
            colorMode = PrintColorMode.MONOCHROME,
        )
        assertEquals(11690, landscape.widthMils)
        assertEquals(8270, landscape.heightMils)
        assertEquals(PrintOrientation.LANDSCAPE, landscape.orientation)
        assertEquals(PrintColorMode.MONOCHROME, landscape.colorMode)
    }
}
