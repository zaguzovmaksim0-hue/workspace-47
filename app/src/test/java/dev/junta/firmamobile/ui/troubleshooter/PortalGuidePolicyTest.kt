package dev.junta.firmamobile.ui.troubleshooter

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PortalGuidePolicyTest {
    @Test
    fun fivePracticalProblemsAndATransportFailureAreNotConfused() {
        assertEquals(5, PortalProblem.entries.size)
        assertEquals(PortalSignal.NONE, portalSignal(false, false, false))
        assertEquals(PortalSignal.ACCESS, portalSignal(true, false, false))
        assertEquals(PortalSignal.CERTIFICATE, portalSignal(false, true, false))
        assertEquals(PortalSignal.TRANSPORT, portalSignal(true, true, true))
        assertNull(PortalSignal.NONE.suggestion)
        assertEquals(PortalProblem.ACCESS, PortalSignal.ACCESS.suggestion)
        assertEquals(PortalProblem.CERTIFICATE, PortalSignal.TRANSPORT.suggestion)
        assertFalse(PortalAdvice().pickerAllowed())
        assertFalse(PortalAdvice(PortalSignal.TRANSPORT) { true }.pickerAllowed())
    }

    @Test
    fun anExplicitCurrentCertificateStepIsTheOnlyActionAndCanFireOnce() {
        val random = Random(20261212)
        var actual = 0
        var expected = 0
        val state = PortalGuideState()
        repeat(4_000) {
            val issue = PortalProblem.entries.random(random)
            val signal = PortalSignal.entries.random(random)
            val ready = random.nextBoolean()
            val stale = random.nextBoolean()
            val advice = PortalAdvice(signal) { ready }
            state.show()
            val start = requireNotNull(state.step)
            state.choose(start, issue)
            val step = requireNotNull(state.step)
            if (stale) state.show()
            if (!stale && ready && signal != PortalSignal.TRANSPORT && issue == PortalProblem.CERTIFICATE) {
                expected++
            }
            state.requestPicker(step, advice::pickerAllowed) { actual++ }
            state.requestPicker(step, advice::pickerAllowed) { actual++ }
            assertEquals(expected, actual)
            state.close()
            state.requestPicker(step, { true }) { actual++ }
            assertEquals(expected, actual)
        }
        assertTrue(actual > 0)
    }

    @Test
    fun anActivityThatBecameBusyDoesNotStartThePickerOrAnyReplacementAction() {
        var ready = true
        val advice = PortalAdvice(PortalSignal.CERTIFICATE) { ready }
        val state = PortalGuideState()
        state.show(advice.signal.suggestion)
        val first = requireNotNull(state.step)
        assertTrue(advice.pickerAllowed())
        ready = false
        state.requestPicker(first, advice::pickerAllowed) { error("Unexpected action") }
        assertTrue(requireNotNull(state.step).unavailable)
        ready = true
        state.requestPicker(first, advice::pickerAllowed) { error("Stale action") }
        state.close()
        assertNull(state.step)
    }
}
