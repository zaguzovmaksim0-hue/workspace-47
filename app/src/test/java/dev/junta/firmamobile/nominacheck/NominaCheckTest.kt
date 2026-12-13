package dev.junta.firmamobile.nominacheck

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Test

class NominaCheckTest {
    @Test
    fun ordinaryMonthSeparatesAllContributionsAndReconcilesReportedLines() {
        val pay = Earnings(BigDecimal("2000"), BigDecimal("200"))
        val audit = NominaCheck.audit(fullMonth, pay).value()
        val amounts = mapOf(
            PayLine.GROSS to "2000.00",
            PayLine.CC_BASE to "2000.00",
            PayLine.PROFESSIONAL_BASE to "2000.00",
            PayLine.COMMON to "94.00",
            PayLine.UNEMPLOYMENT to "31.00",
            PayLine.TRAINING to "2.00",
            PayLine.MEI to "3.00",
            PayLine.OVERTIME to "0.00",
            PayLine.FORCE_MAJEURE to "0.00",
            PayLine.SOCIAL_SECURITY to "130.00",
            PayLine.SOLIDARITY to "0.00",
            PayLine.NET to "1670.00",
        )
        assertEquals(PayLine.entries.toSet(), amounts.keys)
        amounts.forEach { (line, amount) ->
            val comparison = audit.compare(line, BigDecimal(amount)).value()
            assertEquals(line.name, BigDecimal("0.00"), comparison.difference)
        }
        val overcharge = audit.compare(PayLine.COMMON, BigDecimal("94.01")).value()
        assertEquals(BigDecimal("0.01"), overcharge.difference)
        val short = audit.compare(PayLine.NET, BigDecimal("1669.50")).value()
        assertEquals(BigDecimal("0.50"), short.shortfall)
        assertEquals(Audit.Unknown(Problem.AMOUNT), audit.compare(PayLine.NET, BigDecimal("0.005")))
    }

    @Test
    fun fourteenPaysAreNotDoubleChargedOnBonusMonth() {
        val regular = BigDecimal("1221.00").asPay().copy(annualExtras = BigDecimal("2442"))
        val normal = NominaCheck.audit(fullMonth, regular).value()
        val extra = NominaCheck.audit(fullMonth, regular.copy(extraPaid = regular.ordinary)).value()
        val twelve = NominaCheck.audit(fullMonth, BigDecimal("1424.50").asPay()).value()
        assertEquals(BigDecimal("203.50"), extra.bases.accruedExtras)
        assertEquals(twelve.bases.common, extra.bases.common)
        assertEquals(twelve.worker, normal.worker)
        assertEquals(normal.worker, extra.worker)
        assertEquals(BigDecimal("1128.41"), normal.net)
        assertEquals(BigDecimal("2349.41"), extra.net)
        assertEquals(BigDecimal("1331.91"), twelve.net)
    }

    @Test
    fun temporaryWithExtraPayAndBothKindsOfOvertimeUsesDifferentBases() {
        val pay = Earnings(
            ordinary = BigDecimal("2500"),
            irpf = BigDecimal("350"),
            annualExtras = BigDecimal("3600"),
            extraPaid = BigDecimal("900"),
            overtime = BigDecimal("100"),
            forceMajeure = BigDecimal("50"),
        )
        val temporary = fullMonth.copy(contract = Contract.TEMPORARY)
        val result = NominaCheck.audit(temporary, pay).value()
        assertEquals(BigDecimal("3550.00"), result.gross)
        assertEquals(BigDecimal("2800.00"), result.bases.common)
        assertEquals(BigDecimal("2950.00"), result.bases.professional)
        assertEquals(BigDecimal("47.20"), result.worker.unemployment)
        assertEquals(BigDecimal("1.00"), result.worker.forceMajeure)
        assertEquals(BigDecimal("4.70"), result.worker.overtime)
        assertEquals(BigDecimal("191.65"), result.worker.total)
        assertEquals(BigDecimal("3008.35"), result.net)
        val substitute = fullMonth.copy(contract = Contract.TEMPORARY_REDUCED_RATE)
        assertEquals(BigDecimal("45.73"), NominaCheck.audit(substitute, pay).value().worker.unemployment)
    }

    @Test
    fun unknownCasesNeverFallBackToAnOrdinaryPayslip() {
        val pay = BigDecimal("2000").asPay()
        val invalid = listOf(
            fullMonth.copy(period = fullMonth.period.minusYears(1)) to Problem.YEAR,
            fullMonth.copy(period = fullMonth.period.plusYears(1)) to Problem.YEAR,
            fullMonth.copy(group = 0) to Problem.GROUP,
            fullMonth.copy(group = 12) to Problem.GROUP,
            fullMonth.copy(mode = PayMode.DAILY) to Problem.GROUP,
            fullMonth.copy(mode = PayMode.OTHER_OR_UNKNOWN) to Problem.SCOPE,
            fullMonth.copy(contract = Contract.OTHER_OR_UNKNOWN) to Problem.SCOPE,
        )
        invalid.forEach { (job, reason) ->
            assertEquals(Audit.Unknown(reason), NominaCheck.audit(job, pay))
        }
        val overtime = pay.copy(overtime = BigDecimal("60"))
        assertEquals(Audit.Unknown(Problem.SCOPE), NominaCheck.audit(fullMonth.copy(group = 11), overtime))
    }

    @Test
    fun inconsistentOrUnboundedAmountsCannotProduceAnEstimate() {
        val pay = BigDecimal("2000").asPay()
        val invalid = listOf("-0.01", "0.001", "1E+999999", "1E-999999", "1000000000000")
        invalid.forEach { source ->
            val value = BigDecimal(source)
            listOf(
                pay.copy(ordinary = value), pay.copy(irpf = value), pay.copy(annualExtras = value),
                pay.copy(extraPaid = value), pay.copy(overtime = value), pay.copy(forceMajeure = value),
            ).forEach { assertEquals(Audit.Unknown(Problem.AMOUNT), NominaCheck.audit(fullMonth, it)) }
        }
        assertEquals(Audit.Unknown(Problem.EXTRAS), NominaCheck.audit(fullMonth, pay.copy(extraPaid = BigDecimal.ONE)))
        val tooHigh = pay.copy(irpf = BigDecimal("1990"))
        assertEquals(Audit.Unknown(Problem.DEDUCTIONS_EXCEED_GROSS), NominaCheck.audit(fullMonth, tooHigh))
        assertEquals(Audit.Unknown(Problem.SCOPE), NominaCheck.audit(fullMonth, BigDecimal.ZERO.asPay()))
    }
}
