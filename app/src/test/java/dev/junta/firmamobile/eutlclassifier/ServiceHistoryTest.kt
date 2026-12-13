package dev.junta.firmamobile.eutlclassifier

import dev.junta.firmamobile.eutlclassifier.EutlFixtures.leaf
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test

class ServiceHistoryTest {
    private val certificate = leaf(compliance, device)

    @Test
    fun historyIsHalfOpenAndCurrentStatusIsNeverProjectedBackwards() {
        val validator = classifier(period(until = event), period(from = event, status = withdrawn))
        assertEquals(Profile.QES_CANDIDATE, validator.classify(certificate, event.minusNanos(1)).profile)
        val result = validator.classify(certificate, event)
        assertEquals(ServiceStatus.WITHDRAWN, result.atSigning.status)
        assertEquals(ServiceStatus.GRANTED, result.atValidityStart?.status)
        assertEquals(Profile.UNDETERMINED, result.profile)
    }

    @Test
    fun aLateGrantAloneCannotEstablishQualificationAtIssuance() {
        val result = classifier(period(from = event)).classify(certificate, event)
        assertEquals(ServiceStatus.GRANTED, result.atSigning.status)
        assertEquals(ServiceStatus.OUTSIDE_COVERAGE, result.atValidityStart?.status)
        assertEquals(Profile.UNDETERMINED, result.profile)
    }

    @Test
    fun gapsOverlapsMalformedBoundsAndUnprocessedCriteriaDoNotGrantAnything() {
        val cases = listOf(
            listOf(period(until = event)) to ServiceStatus.OUTSIDE_COVERAGE,
            listOf(period(), period(from = event)) to ServiceStatus.AMBIGUOUS,
            listOf(period(from = event, until = event)) to ServiceStatus.INVALID_HISTORY,
            listOf(period(), period(from = end, until = start)) to ServiceStatus.INVALID_HISTORY,
            listOf(period(status = "$granted/")) to ServiceStatus.UNKNOWN_STATUS,
            listOf(period(qualifiers = null)) to ServiceStatus.UNKNOWN_SCOPE,
            listOf(period(qualifiers = setOf(info + "NotQualified"))) to ServiceStatus.EXCLUDED,
            listOf(period(qualifiers = setOf(info + "QCForESeal"))) to ServiceStatus.CONFLICT,
            listOf(period(qualifiers = setOf(info + "QCNoQSCD", info + "QCQSCDManagedOnBehalf"))) to
                ServiceStatus.CONFLICT,
            listOf(period(qualifiers = setOf(info + "QCForESig", info + "Unknown"))) to ServiceStatus.UNKNOWN_SCOPE,
            List(513) { period() } to ServiceStatus.INVALID_HISTORY,
        )
        cases.forEach { (periods, expected) ->
            val result = classifier(*periods.toTypedArray()).classify(certificate, event)
            assertEquals(expected, result.atSigning.status)
            assertEquals(Profile.UNDETERMINED, result.profile)
        }
    }

    @Test
    fun duplicateMatchingServicesAreNotDisambiguatedByOrder() {
        val history = ServiceHistory(certificate, EutlFixtures.issuer, caService, listOf(period()))
        val classifier = EutlClassifier { listOf(history, history) }
        assertEquals(ServiceStatus.AMBIGUOUS, classifier.classify(certificate, event).atSigning.status)
        assertEquals(Profile.UNDETERMINED, classifier.classify(certificate, event).profile)
    }

    @Test
    fun qualifiedDeviceFromMatchedScopeIsDistinguishedFromACertificateClaim() {
        val seal = leaf(compliance, qcType(2))
        val trust = period(qualifiers = setOf(info + "QCForESeal", info + "QCWithQSCD"))
        val result = EutlClassifier(source(seal, history = listOf(trust))).classify(seal, event)
        assertEquals(Profile.QSEAL_CANDIDATE, result.profile)
        assertEquals(DeviceEvidence.TRUST_LIST, result.atSigning.device)
        val uncertain = period(qualifiers = setOf(info + "QCWithQSCD", info + "QCNoQSCD"))
        val conflict = EutlClassifier(source(seal, history = listOf(uncertain))).classify(seal, event)
        assertEquals(ServiceStatus.CONFLICT, conflict.atSigning.status)
        assertEquals(Profile.UNDETERMINED, conflict.profile)
    }

    @Test
    fun randomHistoryOrderDoesNotChangeTimeLookup() {
        val random = Random(14_022)
        val history = (0 until 40).map {
            val from = start.plusSeconds(it * 10L)
            period(from, from.plusSeconds(10), if (it % 2 == 0) granted else withdrawn)
        }
        val ordered = classifier(*history.toTypedArray())
        val shuffled = classifier(*history.shuffled(random).toTypedArray())
        repeat(512) {
            val second = random.nextLong(-1, 420)
            val instant = start.plusSeconds(second)
            val expected = when {
                second !in 0..399 -> ServiceStatus.OUTSIDE_COVERAGE
                second % 20 < 10 -> ServiceStatus.GRANTED
                else -> ServiceStatus.WITHDRAWN
            }
            assertEquals(expected, ordered.classify(certificate, instant).atSigning.status)
            assertEquals(expected, shuffled.classify(certificate, instant).atSigning.status)
        }
    }

    @Test
    fun reusingSourceBuffersCannotChangeAPreviouslySelectedRecord() {
        val qualifiers = mutableSetOf(info + "NotQualified")
        val periods = mutableListOf(period(qualifiers = qualifiers))
        val verified = source(certificate, history = periods)
        val captured = verified.resolve(certificate)
        qualifiers.clear()
        periods.clear()
        periods.add(period())
        val result = EutlClassifier { captured }.classify(certificate, event)
        assertEquals(ServiceStatus.EXCLUDED, result.atSigning.status)
        assertEquals(Profile.UNDETERMINED, result.profile)
    }

    private fun classifier(vararg periods: ServicePeriod) =
        EutlClassifier(source(certificate, history = periods.toList()))
}
