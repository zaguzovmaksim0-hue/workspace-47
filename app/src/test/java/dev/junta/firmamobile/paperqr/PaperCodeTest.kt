package dev.junta.firmamobile.paperqr

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PaperCodeTest {
    private val fee = "0".repeat(10) + "75"
    private val nrc = fee + "R" + "A2T".repeat(3)
    private val csv = "aB3K".repeat(4)

    @Test
    fun dgtTasaBarcodesPreserveLeadingZeroesWithoutTreatingThemAsFines() {
        assertReference(fee, ReferenceKind.DGT_FEE, fee, PaperSource.DGT_FEE_BARCODE)
        listOf(fee.drop(1), fee + "0", fee.drop(1) + "X", fee + " ", " $fee").forEach {
            assertEquals(PaperReading.Unknown, inspectPaperCode(it, PaperSource.DGT_FEE_BARCODE))
        }
        assertEquals(
            PaperReading.Blocked(PaperWarning.DGT_FINE_NOT_PAYABLE_BY_QR),
            inspectPaperCode(fee, PaperSource.DGT_FINE_QR),
        )
    }

    @Test
    fun aFineQrIsNeverAChannelForPaymentEvenWhenItMentionsTheOfficialSite() {
        val warning = PaperReading.Blocked(PaperWarning.DGT_FINE_NOT_PAYABLE_BY_QR)
        val page = "https://sede.dgt.gob.es/es/multas/pago-de-multas/"
        assertEquals(warning, inspectPaperCode(page))
        listOf("https://example.org", page, "NRC: $nrc", "CSV: $csv").forEach {
            assertEquals(warning, inspectPaperCode(it, PaperSource.DGT_FINE_QR))
        }
    }

    @Test
    fun labelledOrExplicitNrcRemainsOpaqueEvenForLiquidationControlLetters() {
        assertReference("NRC: $nrc", ReferenceKind.AEAT_NRC, nrc)
        val numeric = "0".repeat(22)
        assertReference(numeric, ReferenceKind.AEAT_NRC, numeric, PaperSource.AEAT_NRC)
        listOf(nrc.drop(1), nrc + "A", nrc.replace("R", "I"), nrc.replace("0", "O"), "$nrc $nrc").forEach {
            assertEquals(PaperReading.Unknown, inspectPaperCode(it, PaperSource.AEAT_NRC))
        }
    }

    @Test
    fun onlyKnownLabelledOrExplicitDocumentShapesAreRecognizedWithoutChangingCaseOrSeparators() {
        val scope = "GEN"
        val hex = "bc4D"
        val budgetCode = "OIP_" + "A".repeat(12) + "9" + "B".repeat(11) + "JKL9"
        listOf(csv, "x1A".repeat(11), scope + hex.repeat(8), scope + "-$hex".repeat(8), budgetCode).forEach {
            assertReference("CSV: $it", ReferenceKind.DOCUMENT_CSV, it)
            assertReference(it, ReferenceKind.DOCUMENT_CSV, it, PaperSource.DOCUMENT_CSV)
        }
        listOf(csv + "X", "$csv ", "A".repeat(36), nrc, budgetCode.replace("9", "8"), csv + " $csv").forEach {
            assertEquals(PaperReading.Unknown, inspectPaperCode(it, PaperSource.DOCUMENT_CSV))
        }
    }

    @Test
    fun noGuessesAcrossContextsAndNoSubstringExtraction() {
        listOf(fee, nrc, csv, "", "  ", "invoice $fee", "x".repeat(1024)).forEach {
            assertEquals(PaperReading.Unknown, inspectPaperCode(it))
        }
        assertEquals(PaperReading.Unknown, inspectPaperCode(fee, PaperSource.AEAT_NRC))
        assertEquals(PaperReading.Unknown, inspectPaperCode(nrc, PaperSource.DGT_FEE_BARCODE))
        assertTrue(inspectPaperCode("CSV: $csv NRC: $nrc") !is PaperReading.Reference)
    }

    @Test
    fun loginDataIsNeverRetainedOrParsedAsAnInvoiceOrReference() {
        val warning = PaperReading.Blocked(PaperWarning.USE_OFFICIAL_CLAVE_APP)
        val page = "https://pasarela-ident.clave.gob.es/IdP2/AuthenticateCitizen"
        assertEquals(warning, inspectPaperCode("$page?$csv"))
        assertEquals(warning, inspectPaperCode("CSV: $csv", PaperSource.CLAVE_AUTH_QR))
        assertEquals(warning, inspectPaperCode("x".repeat(1024), PaperSource.CLAVE_AUTH_QR))
        assertEquals(
            PaperReading.Blocked(PaperWarning.UNSUPPORTED_LINK),
            inspectPaperCode(page.replace(".es/", ".es.example.org/")),
        )
    }

    @Test
    fun noOtherSchemesOrLinksEvenUnderTrustedFieldLabels() {
        val disallowed = listOf(
            "file:///folder", "http://clave.gob.es", "//example.org", "mailto:user@example.org",
            "CSV: https://example.org", "NRC: https://example.org", "https://example.org/$csv",
        )
        disallowed.forEach { assertEquals(PaperReading.Blocked(PaperWarning.UNSUPPORTED_LINK), inspectPaperCode(it)) }
    }

    @Test
    fun rejectOversizeAndIllFormedInputBeforeInspectingEvenALoginContext() {
        val unsafe = PaperReading.Blocked(PaperWarning.UNSAFE_INPUT)
        listOf("a".repeat(1025), "CSV: $csv" + " ".repeat(100_000), "$fee\r", "NRC:\u202e$nrc", "\ud800").forEach {
            for (source in PaperSource.entries) assertEquals(unsafe, inspectPaperCode(it, source))
        }
    }

    @Test
    fun seededScansPreserveOpaqueCodesAndRejectEveryInjectedControl() {
        val random = Random(460059)
        val alphabet = "aAbBDZ0198"
        val rejected = listOf('\u0000', '\u0009', '\n', '\u007f', '\u00a0', '\u200b', '\u2066', '\u202e', '\udc00')
        repeat(750) {
            val text = buildString { repeat(16) { append(alphabet.random(random)) } }
            assertReference(text, ReferenceKind.DOCUMENT_CSV, text, PaperSource.DOCUMENT_CSV)
            val index = random.nextInt(text.length + 1)
            val tainted = text.take(index) + rejected.random(random) + text.drop(index)
            val warning = PaperReading.Blocked(PaperWarning.UNSAFE_INPUT)
            assertEquals(warning, inspectPaperCode(tainted, PaperSource.entries.random(random)))
        }
    }

    private fun assertReference(
        text: String,
        kind: ReferenceKind,
        expected: String,
        source: PaperSource = PaperSource.UNSPECIFIED,
    ) {
        val result = inspectPaperCode(text, source) as PaperReading.Reference
        assertEquals(kind, result.kind)
        assertTrue(result.revealCode() == expected)
        assertEquals("Reference($kind, redacted)", result.toString())
    }
}
