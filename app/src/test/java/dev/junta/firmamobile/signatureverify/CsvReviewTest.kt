package dev.junta.firmamobile.signatureverify

import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CsvReviewTest {
    @Test fun agencyAndExactCodeProfileAreBothRequiredForAnOfficialLink() {
        val cases = listOf(
            Triple("Agencia Estatal de Administración Tributaria\nCódigo Seguro de Verificación (CSV): $aeat",
                aeat, Checker.AEAT),
            Triple("AEAT\nC.S.V.: $aeat", aeat, Checker.AEAT),
            Triple("Servicio Público de Empleo Estatal (SEPE)\nCSV: $sepe", sepe, Checker.SEPE),
            Triple("SEPE\nCódigo de Verificación Electrónico: $cve", cve, Checker.SEPE),
            Triple("Tesorería General de la Seguridad Social\nCódigo CEA: $cea", cea, Checker.SEGURIDAD_SOCIAL),
            Triple("INSS\nCEA: ${cea.replace("-", "")}", cea.replace("-", ""), Checker.SEGURIDAD_SOCIAL),
        )
        for ((source, value, expected) in cases) {
            val report = CsvReview.inspectText(source)
            assertEquals(CodeScan.COMPLETE, report.status)
            val item = report.codes.single()
            assertEquals(value, item.code)
            assertEquals(expected, item.checkerHint)
            val link = URI(checkNotNull(item.checkerHint.officialUrl))
            assertEquals("https", link.scheme)
            assertNull(link.userInfo)
            assertNull(link.query)
            assertNull(link.fragment)
            assertFalse(link.toString().contains(value))
            for (obj in listOf(report, report.codes, item)) {
                assertFalse(obj.toString().contains(value))
                assertFalse(obj.toString().contains(source))
            }
        }
        assertEquals("https://www2.agenciatributaria.gob.es/wlpl/KATA-APLI/cotejo/forms/CotejoSv",
            Checker.AEAT.officialUrl)
        assertEquals("https://sede.sepe.gob.es/veridoc/", Checker.SEPE.officialUrl)
        assertEquals("https://sede.seg-social.gob.es/wps/portal/sede/sede/Inicio/Serviciosverficacion/202746",
            Checker.SEGURIDAD_SOCIAL.officialUrl)
    }

    @Test fun declaredCeaCodeTableIsNotConfusedWithItsDocumentIdOrDate() {
        val source = "Seguridad Social\nId. CEA: Fecha: Código CEA: Página:\n" +
            "ZY12AB34CD56 12/04/2026 $cea 1\n"
        val code = CsvReview.inspectText(source).codes.single()
        assertEquals(cea, code.code)
        assertEquals(Checker.SEGURIDAD_SOCIAL, code.checkerHint)
        assertEquals(VerificationCodeKind.CEA, code.kind)
        assertTrue(CsvReview.inspectText("Seguridad Social\nId. CEA: ZY12AB34CD56").codes.isEmpty())
    }

    @Test fun ambiguousOrUnknownIssuersNeverInheritTheMostLikelyChecker() {
        for (text in listOf(
            "CSV: $aeat",
            "SEPE\nCSV: $aeat",
            "Seguridad Social\nCSV: $sepe",
            "AEAT\nCSV: $sepe",
            "AEAT\nSEPE\nCSV: $aeat",
            "Ayuntamiento\nCSV: RG12-0034-ABC9-DEF2",
            "https://sede.sepe.gob.es.example.org/\nCSV: $sepe",
            "FAKE-AEAT\nCSV: $aeat\nhttps://example.org/",
            "AEAT\nCSV: $aeat" + "XY",
        )) {
            val item = CsvReview.inspectText(text).codes.single()
            assertEquals(Checker.UNKNOWN, item.checkerHint)
            assertNull(item.checkerHint.officialUrl)
        }
    }

    @Test fun noExtractionFromBareValuesIdentifiersPathsOrMalformedTokens() {
        for (text in listOf(
            "Agencia Tributaria\n$aeat", "AEAT\nNIF: 12345678Z", "CSV: 12345678Z",
            "AEAT\nCSV: $aeat/other", "AEAT\nCSV: $aeat@domain.test",
            "AEAT\nCSV: $aeat\u202E", "SEPE\nCSV: $sepe\u200D",
            "https://example.org/?CSV=$aeat", "AEAT\nCSV: $aeat-",
            "CSV: " + "a1".repeat(70), "AEAT\nCSV: $aeat.abc",
        )) assertTrue(CsvReview.inspectText(text).codes.isEmpty())
    }

    @Test fun duplicateCodesAreCollapsedAndOverflowNeverPublishesAPartialList() {
        val twice = "Agencia Tributaria\nCSV: $aeat\nCSV: $aeat"
        assertEquals(1, CsvReview.inspectText(twice).codes.size)
        val lots = (0..CsvReview.MAX_CODES).joinToString("\n") { "CSV: DUMMYX1234567ABC$it" }
        for (text in listOf(lots, "$twice\n" + " ".repeat(CsvReview.MAX_TEXT))) {
            val result = CsvReview.inspectText(text)
            assertEquals(CodeScan.LIMIT_EXCEEDED, result.status)
            assertTrue(result.codes.isEmpty())
        }
        assertEquals(CodeScan.NO_TEXT, CsvReview.inspectText("  \n").status)
        assertEquals(CodeScan.COMPLETE, CsvReview.inspectText("No codes here.").status)
    }

    @Test fun officialTaxAgencyFooterAndStrictProfileAreSupportedWithoutTrustingSourceUrls() {
        val label = "Autenticidad verificable mediante Código Seguro de Verificación $aeat en\n"
        val origin = "https://sede.agenciatributaria.gob.es"
        val urls = listOf("$origin.evil.example", "$origin@example.test", "$origin/redirect", "$origin:81/")
        val real = CsvReview.inspectText(label + origin)
        assertEquals(Checker.AEAT, real.codes.single().checkerHint)
        assertEquals(aeat, real.codes.single().code)
        for (url in urls) assertEquals(Checker.UNKNOWN, CsvReview.inspectText(label + url).codes.single().checkerHint)
        for (value in listOf("A".repeat(16), "1".repeat(16))) {
            assertEquals(Checker.AEAT, CsvReview.inspectText("AEAT\nCSV: $value").codes.single().checkerHint)
        }
    }

    @Test fun crossPageAgencyReferencesNeverAuthorizeAnotherPagesDestination() {
        val collector = CodeCollector()
        collector.accept("AEAT", 1)
        collector.accept("CSV: $aeat", 2)
        val unrelated = collector.result().codes.single()
        assertEquals(2, unrelated.page)
        assertEquals(Checker.UNKNOWN, unrelated.checkerHint)
        collector.accept("SEPE\nCSV: $sepe", 3)
        assertTrue(collector.result().codes.all { it.checkerHint == Checker.UNKNOWN })
    }

    @Test fun exhaustiveLengthsCanOnlySelectTheDocumentedCheckerProfiles() {
        for (size in 1..128) {
            val code = "aB1".repeat(43).take(size)
            for ((issuer, label, length) in listOf(
                Triple("AEAT", "CSV", 16), Triple("SEPE", "CSV", 33), Triple("SEPE", "CVE", 36),
                Triple("INSS", "CEA", 30),
            )) {
                val report = CsvReview.inspectText("$issuer\n$label: $code")
                val checker = report.codes.singleOrNull()?.checkerHint ?: Checker.UNKNOWN
                assertEquals(size == length, checker.officialUrl != null)
            }
        }
    }

    private companion object {
        const val aeat = "AbCD0123TEST89xy"
        val sepe = "A1b".repeat(11)
        val cve = "B2c".repeat(12)
        const val cea = "AB1CD-EF2GH-IJ3KL-MN4OP-QR5ST-UV6WX"
    }
}
