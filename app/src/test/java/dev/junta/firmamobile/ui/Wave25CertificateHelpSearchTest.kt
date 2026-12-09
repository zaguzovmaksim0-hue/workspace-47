package dev.junta.firmamobile.ui

import dev.junta.firmamobile.certificate.CertificateErrorCode
import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave25CertificateHelpSearchTest {
    private val entries = certificateHelpOrder.mapIndexed { index, error ->
        CertificateHelpEntry(error, "Diagnóstico-$index", "Solución-$index")
    }

    @Test
    fun commonSolutionsAndAllOtherEntriesRetainTheirOriginalOrder() {
        val common = listOf(
            CertificateUiError.INVALID_PASSWORD,
            CertificateUiError.INVALID_PKCS12_FILE,
            CertificateUiError.CERTIFICATE_EXPIRED,
        )
        assertEquals(common + CertificateUiError.entries.filterNot { it in common }, certificateHelpOrder)
        assertEquals(CertificateUiError.entries.toSet(), certificateHelpOrder.toSet())
        assertEquals(certificateHelpOrder.size, certificateHelpOrder.distinct().size)
        val seed = Random(250101)
        repeat(100) {
            val shuffled = entries.shuffled(seed)
            assertEquals(shuffled, filterCertificateHelp(shuffled, " ".repeat(seed.nextInt(0, 12))))
        }
        assertTrue(CertificateErrorCode.entries.all { code ->
            CertificateErrorPresentation.forCode(code) in certificateHelpOrder
        })
    }

    @Test
    fun seededAccentAndCaseVariantsMatchOnlyExpectedTitlesAndGuidance() {
        val seed = Random(250102)
        repeat(200) {
            val index = seed.nextInt(entries.size)
            val entry = entries[index]
            val source = if (seed.nextBoolean()) entry.title else entry.guidance
            val normalized = normalizeCertificateHelpSearch(source)
            val variant = normalized.map { ch ->
                val accented = when (ch) {
                    'a' -> "a\u0301"
                    'i' -> "í"
                    'o' -> "ó"
                    'u' -> "ü"
                    'n' -> "ñ"
                    else -> ch.toString()
                }
                if (seed.nextBoolean()) accented.uppercase(Locale.ROOT) else accented
            }.joinToString("")
            assertEquals(normalized, normalizeCertificateHelpSearch(variant))
            val shuffled = entries.shuffled(seed)
            // Full strings are anchored with a suffix here to avoid prefix ambiguity for 1 vs 10.
            val unique = shuffled.map { it.copy(title = it.title + "!", guidance = it.guidance + "!") }
            assertEquals(listOf(entry.error), filterCertificateHelp(unique, "  $variant! ").map { it.error })
            assertTrue(filterCertificateHelp(shuffled, "absent-${seed.nextLong()}").isEmpty())
        }
    }

    @Test
    fun matchingNeverBridgesSeparateFieldsAndKeepsAllMatchingEntriesInOrder() {
        assertTrue(filterCertificateHelp(entries, "diagnostico-0 solucion-0").isEmpty())
        assertEquals(entries, filterCertificateHelp(entries, "SOLUCION"))
        assertEquals("contrasena", normalizeCertificateHelpSearch(" CONTRASEÑA "))
        assertEquals("contrasena", normalizeCertificateHelpSearch("contrasen\u0303a"))
    }
}
