package dev.junta.firmamobile.docfiling

import dev.junta.firmamobile.spainid.SpainIdCheck
import dev.junta.firmamobile.spainid.SpainIdKind
import java.time.LocalDate
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentFilingTest {
    private val date = LocalDate.of(2024, 2, 29)

    @Test
    fun spanishReceiptHasStableFoldersAndNoIdentifierByDefault() {
        val request = DocumentFiling(
            " Mi perfil ", date, "Seguridad Social", "  Resolución · año 2024 ", ArchiveFormat.PDF,
        )
        val path = request.preview()
        assertEquals("Mi-perfil/2024/Seguridad-Social", path.directory)
        assertEquals("2024-02-29_Seguridad-Social_NIF-oculto_Resolucion-ano-2024.pdf", path.fileName)
        assertEquals(path.directory + "/" + path.fileName, path.relativePath)
        assertEquals(1, path.version)
        assertEquals(path.relativePath, request.preview().relativePath)
    }

    @Test
    fun checkedNifNeedsExplicitDisclosureAndNeverAppearsInDiagnostics() {
        val number = "0".repeat(8)
        val exposed = FilingNif.visible(SpainIdKind.DNI, " $number-t ")
        val request = DocumentFiling("Personal", date, "AEAT", "Declaración", ArchiveFormat.XSIG, exposed)
        val path = request.preview()
        assertEquals("2024-02-29_AEAT_${number}T_Declaracion.xsig", path.fileName)
        for (item in listOf(exposed, request, path, FilingBatch(listOf(path.relativePath)))) {
            for (sensitive in listOf(number, "Personal", "AEAT", "2024", "Declaracion")) {
                assertFalse(item.toString().contains(sensitive))
            }
        }
        assertThrows(IllegalArgumentException::class.java) { FilingNif.visible(SpainIdKind.DNI, number + "X") }
        assertThrows(IllegalArgumentException::class.java) { FilingNif.visible(SpainIdKind.NUSS, number) }
    }

    @Test
    fun onlyDniNieAndEntityIdentifiersAreEligibleForTheNifSlot() {
        val digits = "0".repeat(7)
        val nie = FilingNif.visible(SpainIdKind.NIE, "x-$digits-t")
        val company = FilingNif.visible(SpainIdKind.ENTITY_NIF, "b-$digits-0")
        for ((id, visible) in listOf(nie to "X${digits}T", company to "B${digits}0")) {
            val path = DocumentFiling("Local", date, "AEAT", "Factura", ArchiveFormat.XML, id).preview()
            assertEquals("2024-02-29_AEAT_${visible}_Factura.xml", path.fileName)
            assertFalse(path.toString().contains(visible))
        }
        val serial = "01" + digits + "1"
        val nuss = serial + (serial.removeRange(2, 3).toLong() % 97).toString().padStart(2, '0')
        assertTrue(SpainIdKind.NUSS.check(nuss) is SpainIdCheck.ChecksumMatch)
        assertThrows(IllegalArgumentException::class.java) { FilingNif.visible(SpainIdKind.NUSS, nuss) }
    }

    @Test
    fun punctuationCannotOverrideFormatOrInjectVersion() {
        val path = filing("Registro Nº 4 (copia)_v2.pdf").preview()
        assertEquals("2024-02-29_AEAT_NIF-oculto_Registro-No-4-copia-v2-pdf.xml", path.fileName)
        for (format in ArchiveFormat.entries) {
            val name = DocumentFiling("Perfil", date, "INSS", "Solicitud", format).preview().fileName
            assertEquals(format.name.lowercase(Locale.ROOT), name.substringAfterLast('.'))
            assertEquals(1, name.count { it == '.' })
        }
    }

    @Test
    fun incompleteUnsafeOrOversizedLabelsCannotBecomeDestinations() {
        val bad = listOf(
            "", "..", " .. ", "—", "á/b", "x\\y", "a:b", "A\u0000", "a\u202E", "\uD800", "x／y", "A".repeat(513),
        )
        for (label in bad) {
            assertThrows(IllegalArgumentException::class.java) { filing(label) }
            assertThrows(IllegalArgumentException::class.java) { filing("Alta", profile = label) }
            assertThrows(IllegalArgumentException::class.java) { filing("Alta", authority = label) }
        }
        for (reserved in listOf("CON", "aux", "prn", "NUL", "cóm1", "LPT²", "Perfil".repeat(9))) {
            assertThrows(IllegalArgumentException::class.java) { filing("Alta", profile = reserved) }
        }
    }

    @Test
    fun dateUsesExactlyFourDigitsAndDirectoryYearAgrees() {
        val early = DocumentFiling("Solo", LocalDate.of(7, 1, 4), "INSS", "Alta", ArchiveFormat.PDF)
        assertTrue(early.preview().relativePath.startsWith("Solo/0007/INSS/0007-01-04_"))
        for (invalid in listOf(LocalDate.MIN, LocalDate.of(0, 1, 1), LocalDate.MAX)) {
            assertThrows(IllegalArgumentException::class.java) {
                DocumentFiling("Solo", invalid, "AEAT", "Modelo", ArchiveFormat.PDF)
            }
        }
    }

    @Test
    fun normalizationPreservesNonLatinNamesAndAllCompleteUtf8CodePoints() {
        val supplementaryLetter = String(Character.toChars(0x10400))
        val title = "Мой документ " + supplementaryLetter.repeat(96)
        val path = filing(title, authority = "証".repeat(80)).preview()
        assertTrue(path.fileName.contains("_Мой-документ-"))
        assertTrue(path.fileName.contains(supplementaryLetter))
        assertTrue(path.fileName.toByteArray().size <= 180)
        assertEquals(path.fileName, path.fileName.toByteArray().decodeToString(throwOnInvalidSequence = true))
        assertNotEquals(filing("Año").preview().relativePath, filing("Año 2").preview().relativePath)
    }

    private fun filing(title: String, profile: String = "Familia", authority: String = "AEAT") =
        DocumentFiling(profile, date, authority, title, ArchiveFormat.XML)
}
