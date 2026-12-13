package dev.junta.firmamobile.ui.assistant

import dev.junta.firmamobile.R.string as S
import java.time.Instant
import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantScenarioTest {
    private val now = Instant.parse("2026-07-31T12:00:00Z")
    private val places = listOf(S.region_andalusia, S.region_madrid, "0", S.va_yes)

    @Test fun labourAndHousingUseEnteredValues() {
        assertEquals("120", run("parocalc", "360").first())
        assertEquals("20", run("vidalaboral", "01/01/2026", "10/01/2026", "09/01/2026", "20/01/2026").first())
        val net = run("nominacheck", "5", "3", S.va_permanent, "2100", "150")
        assertEquals("1950.00".toBigDecimal(), net.lines.sumOf { it.content.toBigDecimal() })
        assertEquals("20.00", run("finiquito", S.va_resign, "01/01/2026", "10/04/2026", "24000", "20").first())
        assertEquals("60.00", run("bajamedica", "01/05/2026", "05/05/2026", "182", "50", "60").first())
        val rental = run("alquilerlau", "01/05/2026", S.va_person, "750", "12", "750", "0", "950")
        assertEquals(S.va_check_cost, rental.note)
        assertEquals("250.00", run("hipotecacheck", "3000", "0", "12").first())
        assertEquals("500.00", run("ibicompra", S.va_urban, "100000", "0", "0,5").first())
        assertEquals(S.va_checksum, run("catastroref", "9872023VH5797S0001WX").note)
        assertEquals(S.va_checksum, run("suministros", "ES 0987 5432 1098 7654 ZF").lines.single().label)
    }

    @Test fun fiscalToolsYieldRealEstimatesAndCalendarNotPortalAcknowledgements() {
        val dates = run("aeatcalendar", S.va_303, S.va_yes)
        assertTrue(requireNotNull(dates.calendar).contains("DTSTART;VALUE=DATE:20260415"))
        assertEquals(8, dates.lines.size)
        val income = run("aeatmodelos", S.va_130, S.va_yes, "3000", "1000", "100", "42000")
        assertEquals("300.00", income.first())
        val tax = run("aeatmodelos", S.va_303, S.va_yes, "500", "21", "105", "100", "10", "10")
        assertEquals("95.00", tax.first())
        assertEquals(S.va_nrc_scope, run("aeatnrc", "1".repeat(15) + "A".repeat(7)).note)
        val quota = run("retacuota", "16800", "2400", "0", "0", "1100", S.va_yes)
        assertTrue(quota.first().toBigDecimal().signum() > 0)
        val hash = run(
            "verifactuchain", S.va_f1, "0".repeat(8) + "T", "A1", "20/05/2026",
            "2026-05-20T10:00:00+02:00", "21.00", "121.00", S.va_yes, "A".repeat(64),
        )
        assertEquals(S.va_other_hash, hash.lines.single().label)
        assertTrue(run("formcatalog", S.va_postal, "29001").first().contains("Málaga"))
        assertTrue(run("formcatalog", S.va_activity, "CNAE: 62.01").first().contains("62.01"))
        assertTrue(run("formcatalog", S.va_activity, "IAE: 722").first().contains("722"))
    }

    @Test fun residenceToolsDoNotConflateTimelinesChecksAndEligibility() {
        assertEquals("30/06/2026", run("tietimeline", S.va_employee, "31/08/2026").first())
        val work = run("arraigoforms", "18", "90")
        assertTrue(work.lines.all { it.localized == S.va_short })
        assertEquals("4.2", run("exforms", S.va_initial, S.va_new_grant).first())
        assertEquals(S.va_mismatch, run("exforms", S.va_initial, S.va_renewal).lines.single().label)
        assertEquals(S.va_exempt, run("apostilla", "FR", S.va_birth, "30/05/2026").lines.single().label)
        val steps = run("padronkit", S.va_rented, S.va_unsure).lines.map { it.label }
        assertTrue(steps.containsAll(listOf(S.va_lease, S.va_occupancy)))
    }

    @Test fun calendarAndDocumentGuidanceDistinguishDeadlinesAndStatus() {
        val fine = run("dgt", "22/07/2026", "240", S.va_minor, *places.toTypedArray())
        assertEquals("120.00", fine.lines.last().content)
        assertEquals("12", run("puntosdgt", S.va_novice, "30/06/2023", "30/06/2025").first())
        val result = run("habiles", "06/07/2026", "2", S.va_working, *places.toTypedArray())
        assertEquals("08/07/2026", result.first())
        val silence = run("silencio", "03/07/2026", S.va_alzada, S.va_yes, *places.toTypedArray())
        assertEquals(S.va_pending, silence.note)
        val appeal = run("recursos", "02/06/2026", S.va_reposicion, *places.toTypedArray())
        assertTrue(requireNotNull(appeal.calendar).contains("DTSTART;VALUE=DATE:20260702"))
        val notice = run("dehu", S.va_chosen, S.region_madrid, "2026-07-30T21:00:00+02:00")
        assertEquals("09/08/2026", notice.first())
        assertEquals(S.va_not_reply, notice.note)
        assertEquals("1", run("apoderamiento", "01/07/2026", "01/08/2026").first())
        assertEquals(S.va_checksum, run("spainid", S.va_dni, "0".repeat(8) + "T").lines.single().label)
        assertEquals(S.va_invalid_code, run("spainid", S.va_dni, "0".repeat(8) + "X").lines.single().label)
    }

    @Test fun seededInputChecksPreventGuessingInvalidDatesAmountsOrChoices() {
        val rng = Random(11290)
        val money = money(S.va_payment)
        repeat(200) {
            val euros = rng.nextInt(100000).toString()
            val cents = rng.nextInt(100).toString().padStart(2, '0')
            assertTrue(money.accepts("$euros,$cents"))
            assertTrue(money.accepts("$euros.$cents"))
            assertFalse(money.accepts("$euros.${cents}0"))
            assertFalse(money.accepts("${euros}e999"))
            val month = rng.nextInt(1, 13)
            assertNull(parseDay(String.format(Locale.ROOT, "32/%02d/2026", month)))
        }
        val kind = choice(S.va_model, S.va_303, S.va_130)
        assertFalse(kind.accepts(S.va_111.toString()))
        assertFalse(secret(S.va_receipt).accepts("1".repeat(1000)))
        assertFalse(secret(S.va_code).accepts("AB\u0000C"))
        assertNull(parseDay("29/02/2026"))
    }

    private fun Report.first(): String = lines.first().content

    private fun run(id: String, vararg responses: Any): Report {
        val tool = AssistantToolRegistry.tools.single { it.id == id }
        val input = mutableMapOf<Int, String>()
        responses.forEachIndexed { index, response ->
            input[tool.activeFields(input)[index].label] = response.toString()
        }
        val report = requireNotNull(tool.evaluate(input, now)) { id }
        assertFalse(id, report.lines.any { it.label == S.va_review })
        return report
    }
}
