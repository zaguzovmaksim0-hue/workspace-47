package dev.junta.firmamobile.profileguard

import java.util.Locale
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Test

class ProfileIdentityTest {
    @Test
    fun printedFormsPreserveLeadingZerosAndNeverConflateDniWithNie() {
        // Same numeric value and mod-23 control; the letter prefix still belongs to the identity.
        val dni = personalNumber(23)
        val nie = personalNumber(23, 'X')
        val own = attempt(ProfileKind.PERSONAL, dni)
        val printed = own.document().copy(holderNif = " 00.000.023-t ")
        assertEquals(ProfileCheck.MATCH, check(own, printed, own.credential(dni)))
        assertEquals(ProfileCheck.CERTIFICATE_MISMATCH, check(own, printed, own.credential(nie)))
        val second = attempt(ProfileKind.PARTNER, nie)
        val card = second.credential("x-0000023-t")
        assertEquals(ProfileCheck.MATCH, check(second, second.document(), card))
        assertEquals(ProfileCheck.DOCUMENT_MISMATCH, check(second, second.document().copy(holderNif = dni), card))
    }

    @Test
    fun unsupportedAndAmbiguousInputsCannotPassByStringEquality() {
        val dni = personalNumber(23_000_004)
        val company = entityNumber('A', 1_234_567)
        val malformed = listOf(
            "", " ", "0".repeat(65), dni.drop(1), dni + "\n", dni + "\u0000",
            "\u202E$dni", "\u00a0$dni", dni + " / " + dni, "CN=$dni", "ES$dni", dni.replace('0', '０'),
            "K" + company.drop(1), "L" + company.drop(1), "M" + company.drop(1),
        )
        for (raw in malformed) {
            for (kind in ProfileKind.entries) {
                val selection = attempt(kind, raw)
                val result = check(selection, selection.document(), selection.credential(raw))
                assertEquals(ProfileCheck.INVALID_SELECTION, result)
            }
        }
    }

    @Test
    fun entityHolderAndHumanSignerAreNotInterchangeable() {
        val entity = entityNumber('B', 3_141_592)
        val person = personalNumber(3_141_592)
        val organization = attempt(ProfileKind.COMPANY, person)
        assertEquals(ProfileCheck.INVALID_SELECTION, check(organization, null, null))
        for (kind in listOf(ProfileKind.PERSONAL, ProfileKind.PARTNER)) {
            assertEquals(ProfileCheck.INVALID_SELECTION, check(attempt(kind, entity), null, null))
        }
        val request = attempt(ProfileKind.COMPANY, entity)
        val doc = request.document().copy(holderNif = "b-3141592-0")
        val valid = request.representative(person)
        val grant = request.authority(person)
        assertEquals(ProfileCheck.MATCH, check(request, doc, valid, grant))
        val entitySigner = request.representative(entity)
        assertEquals(ProfileCheck.CERTIFICATE_MISMATCH, check(request, doc, entitySigner, request.authority(entity)))
    }

    @Test
    fun seededPersonalProfilesRequireEveryIdentityToMatchAcrossAllControlResidues() {
        val random = Random(41001)
        val controls = mutableSetOf<Char>()
        repeat(512) { index ->
            val kind = if (index % 2 == 0) ProfileKind.PERSONAL else ProfileKind.PARTNER
            val prefix = listOf(null, 'X', 'Y', 'Z')[random.nextInt(4)]
            val number = random.nextInt(9_999_999)
            val holder = personalNumber(number, prefix)
            val different = personalNumber(number + 1, prefix)
            val invalid = holder.dropLast(1) + different.last()
            val request = attempt(kind, holder)
            val document = request.document()
            val own = request.credential(holder.lowercase(Locale.ROOT))
            controls += holder.last()
            assertEquals(ProfileCheck.MATCH, check(request, document, own))
            assertEquals(ProfileCheck.CERTIFICATE_MISMATCH, check(request, document, request.credential(different)))
            assertEquals(ProfileCheck.DOCUMENT_MISMATCH, check(request, document.copy(holderNif = different), own))
            val broken = attempt(kind, invalid)
            val result = check(broken, broken.document(), broken.credential(invalid))
            assertEquals(ProfileCheck.INVALID_SELECTION, result)
        }
        assertEquals(23, controls.size)
    }

    @Test
    fun seededEntityControlsAndRepresentativeBindingsCoverBothControlTypes() {
        val random = Random(41002)
        val controls = mutableSetOf<Char>()
        for (prefix in "ABCDEFGHJUVNPQRSW") {
            for (kind in listOf(ProfileKind.COMPANY, ProfileKind.CLIENT)) {
                repeat(16) {
                    val number = random.nextInt(9_999_999)
                    val holder = entityNumber(prefix, number)
                    val another = entityNumber(prefix, number + 1)
                    val signer = personalNumber(random.nextInt(10_000_000), 'Y')
                    val request = attempt(kind, holder)
                    val doc = request.document()
                    val cert = request.representative(signer)
                    val grant = request.authority(signer)
                    controls += holder.last()
                    assertEquals(ProfileCheck.MATCH, check(request, doc, cert, grant))
                    val wrong = check(request, doc, cert.copy(representedNif = another), grant)
                    assertEquals(ProfileCheck.CERTIFICATE_MISMATCH, wrong)
                    val changed = check(request, doc.copy(holderNif = another), cert, grant)
                    assertEquals(ProfileCheck.DOCUMENT_MISMATCH, changed)
                    val swapped = check(request, doc, cert, grant.copy(principalNif = another))
                    assertEquals(ProfileCheck.AUTHORITY_MISMATCH, swapped)
                    val wrongType = entityNumber(if (holder.last().isDigit()) 'P' else 'B', number).last()
                    assertInvalidEntity(kind, holder.dropLast(1) + wrongType, signer)
                    assertInvalidEntity(kind, holder.dropLast(1) + another.last(), signer)
                }
            }
        }
        assertEquals(20, controls.size)
    }

    private fun assertInvalidEntity(kind: ProfileKind, raw: String, signer: String) {
        val request = attempt(kind, raw)
        val value = check(request, request.document(), request.representative(signer), request.authority(signer))
        assertEquals(ProfileCheck.INVALID_SELECTION, value)
    }
}
