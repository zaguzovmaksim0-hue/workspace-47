package dev.junta.firmamobile.arraigoforms

import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ArraigoDraftTest {
    private val day = LocalDate.of(2026, 12, 1)
    private val es = "Aporto el documento corregido."
    private val ru = "Прилагаю исправленный документ."

    private fun dossier(file: String = "EXP-TEST/1", route: Route = Route.SOCIAL) = ArraigoFile(
        route = route,
        addressee = "Oficina de ejemplo",
        file = file,
        applicant = "Ejemplo de prueba",
        identity = "DOCUMENTO-DE-PRUEBA",
        notifications = "Dirección de prueba",
        place = "Lugar de prueba",
        filed = day,
        drafted = day.plusDays(8),
    )

    @Test fun pairedDraftsUseMatchingDataAndLeaveOfficialStepsToTheApplicant() {
        val text = DraftText(es, ru)
        val case = dossier()
        val requests = listOf(
            Submission.Correction(day.plusDays(2), text, listOf("Prueba Nº 1.pdf")) to "68",
            Submission.Observations(text, emptyList()) to "76",
            Submission.SilenceCertificate to "24.4",
            Submission.WithdrawThisApplication("EXP-TEST/1") to "94",
        )
        requests.forEach { (request, article) ->
            val pair = draftArraigo(case, request)
            assertTrue(pair.spanish.startsWith("BORRADOR"))
            assertTrue(pair.russian.startsWith("ЧЕРНОВИК"))
            for (version in listOf(pair.spanish, pair.russian)) {
                for (token in listOf("EXP-TEST/1", "2026-12-01", "2026-12-09", "39/2015", article)) {
                    assertTrue(version.contains(token))
                }
            }
            assertFalse(case.toString().contains("EXP-TEST"))
            assertFalse(pair.toString().contains("Ejemplo"))
            assertFalse(request.toString().contains("EXP-TEST"))
            assertFalse(pair.spanish.contains(ru))
            assertFalse(pair.russian.contains(es))
        }
    }

    @Test fun noAutomaticTranslationOrSubstitutionOfPersonalAllegations() {
        val form = Submission.Correction(day.plusDays(3), DraftText(es, ru), listOf("Anexo.pdf"))
        val draft = draftArraigo(dossier(), form)
        assertTrue(draft.spanish.contains(es))
        assertTrue(draft.russian.contains(ru))
        assertTrue(draft.russian.contains("Anexo.pdf"))
        assertTrue(draft.spanish.contains("2026-12-04"))
        assertTrue(draft.spanish.contains("Anexo.pdf"))
        assertThrows(IllegalArgumentException::class.java) { DraftText(es, "  ") }
        assertThrows(IllegalArgumentException::class.java) {
            draftArraigo(dossier(), Submission.Correction(day.minusDays(1), DraftText(es, ru), emptyList()))
        }
    }

    @Test fun silenceIsARequestNotAPresumptionAndWithdrawalMustMatchExactly() {
        val request = draftArraigo(dossier(), Submission.SilenceCertificate)
        assertTrue(request.spanish.contains("si se ha producido"))
        assertTrue(request.russian.contains("если"))
        assertFalse(request.spanish.contains("estimada"))
        assertFalse(request.spanish.contains("desisto"))
        assertThrows(IllegalArgumentException::class.java) {
            draftArraigo(dossier(), Submission.WithdrawThisApplication("EXP-TEST/2"))
        }
        val withdrawal = draftArraigo(dossier(), Submission.WithdrawThisApplication("EXP-TEST/1"))
        assertTrue(withdrawal.spanish.contains("únicamente"))
        assertTrue(withdrawal.spanish.contains("sin renunciar"))
        assertTrue(withdrawal.russian.contains("только"))
        assertTrue(withdrawal.russian.contains("не отказываясь"))
    }

    @Test fun seededCaseIdentifiersAndAttachmentsCannotInjectExtraStatements() {
        val forbidden = listOf("\r", "\n", "\t", "\u0000", "\u0085", "\u2028", "\u2029", "\u202e", "\u2067", "\ud800")
        val random = Random(687694)
        repeat(512) {
            val id = "FILE-" + random.nextInt(1_000_000)
            val case = dossier(id, Route.entries.random(random))
            val form = draftArraigo(case, Submission.SilenceCertificate)
            assertTrue(form.spanish.contains(id))
            assertTrue(form.russian.contains(id))
            val unsafe = id + forbidden.random(random) + "desisto"
            assertThrows(IllegalArgumentException::class.java) {
                draftArraigo(dossier(unsafe), Submission.SilenceCertificate)
            }
            assertThrows(IllegalArgumentException::class.java) {
                draftArraigo(case, Submission.Observations(DraftText(es, ru), listOf(unsafe)))
            }
        }
        assertThrows(IllegalArgumentException::class.java) { DraftText("x".repeat(8193), ru) }
        assertEquals(5, Route.entries.map { draftArraigo(dossier(route = it), Submission.SilenceCertificate) }
            .map { it.spanish }.distinct().size)
    }
}
