package dev.junta.firmamobile.browser.print

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun rejectsEmptyMalformedAndUntrustedLocalUrls() {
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
            PrintEligibility.Rejected(PrintRejectionReason.UNTRUSTED_HOST),
            BrowserPrintPolicy.evaluateUrl("https://localhost/admin"),
        )
        assertEquals(
            PrintEligibility.Rejected(PrintRejectionReason.UNTRUSTED_HOST),
            BrowserPrintPolicy.evaluateUrl("https://127.0.0.1/receipt"),
        )
    }

    @Test
    fun sanitizesSpanishAccentedTitlesToAsciiSafeJobNames() {
        val fullDiacritics = BrowserPrintPolicy.buildJobName(
            url = "https://sede.aeat.es/justificante",
            pageTitle = "Resolución: España, Pingüino & Barça (Año 2026)",
            date = fixedDate,
        )
        assertEquals(
            "2026-12-11_sede.aeat.es_Resolucion_Espana_Pinguino_Barca_Ano_2026.pdf",
            fullDiacritics,
        )
        assertTrue(fullDiacritics.all { it.code < 128 })

        val boundedAccented = BrowserPrintPolicy.buildJobName(
            url = "https://sede.aeat.es/justificante",
            pageTitle = "Justificante de presentación — Resolución (España, Año 2026 / Pingüino & Barça)",
            date = fixedDate,
        )
        assertEquals(
            "2026-12-11_sede.aeat.es_Justificante_de_presentacion_Resolucion_Espana_Ano_2026.pdf",
            boundedAccented,
        )
        assertTrue(boundedAccented.all { it.code < 128 })
    }

    @Test
    fun stripsPathTraversalControlsAndReservedDeviceNames() {
        val traversal = BrowserPrintPolicy.buildJobName(
            url = "https://sede.aeat.es",
            pageTitle = "../../etc/passwd\\..\\..\\secret\u0000\r\n",
            date = fixedDate,
        )
        assertEquals("2026-12-11_sede.aeat.es_etc_passwd_secret.pdf", traversal)
        assertFalse(traversal.contains(".."))
        assertFalse(traversal.contains("/"))
        assertFalse(traversal.contains("\\"))

        val onlyTraversal = BrowserPrintPolicy.buildJobName(
            url = "https://sede.aeat.es",
            pageTitle = "../../../...\\\\",
            date = fixedDate,
        )
        assertEquals("2026-12-11_sede.aeat.es_justificante.pdf", onlyTraversal)

        val reserved = BrowserPrintPolicy.buildJobName(
            url = "https://sede.aeat.es",
            pageTitle = "CON",
            date = fixedDate,
        )
        assertEquals("2026-12-11_sede.aeat.es_justificante.pdf", reserved)

        val nonAsciiFallback = BrowserPrintPolicy.buildJobName(
            url = "https://sede.aeat.es",
            pageTitle = "🎉📄 日本語",
            date = fixedDate,
        )
        assertEquals("2026-12-11_sede.aeat.es_justificante.pdf", nonAsciiFallback)
    }

    @Test
    fun enforcesStrictLengthBoundsForVeryLongHostsAndTitles() {
        val longSubdomain = "a".repeat(50) + "." + "b".repeat(50) + ".gob.es"
        val longTitle = "Justificante_de_presentación_telemática_".repeat(40)

        val jobName = BrowserPrintPolicy.buildJobName(
            url = "https://$longSubdomain/documento",
            pageTitle = longTitle,
            date = fixedDate,
        )

        assertTrue(
            "Job name length ${jobName.length} exceeded ${BrowserPrintPolicy.MAX_JOB_NAME_LENGTH}: $jobName",
            jobName.length <= BrowserPrintPolicy.MAX_JOB_NAME_LENGTH,
        )
        assertTrue(jobName.startsWith("2026-12-11_"))
        assertTrue(jobName.endsWith(".pdf"))
        assertFalse(jobName.endsWith("_.pdf"))
        assertFalse(jobName.endsWith("-.pdf"))
        assertTrue(jobName.all { it.code < 128 })
    }

    @Test
    fun fallsBackGracefullyWhenUrlOrTitleIsMissing() {
        val jobName = BrowserPrintPolicy.buildJobName(
            url = "about:blank",
            pageTitle = null,
            date = fixedDate,
        )
        assertEquals("2026-12-11_pagina_justificante.pdf", jobName)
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
