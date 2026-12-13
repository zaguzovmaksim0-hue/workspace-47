package dev.junta.firmamobile.scaleaudit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ScaleAuditTest {
    private val phone = ScaleFrame(PxBounds(0f, 0f, 320f, 640f), density = 1f, fontScale = 2f)
    private val button = PxBounds(0f, 0f, 320f, 64f)
    private val sign = "signing-confirmation-confirm"
    private val cancel = "signing-confirmation-cancel"

    @Test fun wrappedLabelUsesActualLineEdgesNotFontScaleTimesTextWidth() {
        val lines = listOf(PxBounds(-0f, 0f, 320f, 30f), PxBounds(32f, 30f, 300f, 64f))
        val text = MeasuredText(lines, hasVisualOverflow = true)
        val action = ScaleElement(sign, button, target = button, text = text)
        val report = ScaleAudit.inspect(phone, listOf(action), setOf(sign))
        assertTrue(report.frame.isCompactAtLargeText)
        assertTrue(report.violations.isEmpty())
        assertTrue(report.failedActions.isEmpty())
        assertEquals(listOf(sign), report.overflowHints)
        val standard = ScaleAudit.inspect(phone.copy(fontScale = 1f), listOf(action))
        assertFalse(standard.frame.isCompactAtLargeText)
        assertEquals(report.violations, standard.violations)
    }

    @Test fun aHiddenOnePixelLineAndPartiallyLostLinesAreNotRoundingHints() {
        val lines = listOf(
            PxBounds(8f, 0f, 320.25f, 30f),
            PxBounds(0f, 30f, 320f, 64.5f),
            PxBounds(0f, 64f, 288f, 65f),
        )
        val text = MeasuredText(lines, hasVisualOverflow = true)
        val action = ScaleElement(sign, button, target = button, text = text)
        val result = ScaleAudit.inspect(phone, listOf(action), setOf(sign))
        assertEquals(
            listOf(
                Cut(sign, Area.TEXT, hidden = false, lineIndex = 0),
                Cut(sign, Area.TEXT, hidden = false, lineIndex = 1),
                Cut(sign, Area.TEXT, hidden = true, lineIndex = 2),
            ),
            result.violations,
        )
        assertTrue(result.overflowHints.isEmpty())
        assertEquals(setOf(sign), result.failedActions)
    }

    @Test fun ellipsisOrOmittedTailIsLossEvenIfEverySuppliedLineFits() {
        for ((ellipsis, omitted) in listOf(true to false, false to true, true to true)) {
            val text = MeasuredText(listOf(button), ellipsized = ellipsis, omittedTail = omitted)
            val action = ScaleElement(sign, button, target = button, text = text)
            val report = ScaleAudit.inspect(phone, listOf(action), setOf(sign))
            assertEquals(listOf(Truncated(sign, ellipsis, omitted)), report.violations)
            assertEquals(setOf(sign), report.failedActions)
        }
    }

    @Test fun aMissingLabelIsNotMistakenForACleanLayout() {
        val action = ScaleElement(sign, button, target = button, text = MeasuredText(emptyList()))
        val report = ScaleAudit.inspect(phone, listOf(action), setOf(sign))
        assertEquals(listOf(Cut(sign, Area.TEXT, hidden = true)), report.violations)
        assertEquals(setOf(sign), report.failedActions)
    }

    @Test fun aRequiredActionNeedsAnActualHitTargetNotJustATag() {
        val report = ScaleAudit.inspect(phone, listOf(ScaleElement(sign, button)), setOf(sign, cancel))
        assertEquals(setOf(UnavailableAction(sign), UnavailableAction(cancel)), report.violations.toSet())
        assertEquals(setOf(sign, cancel), report.failedActions)
    }

    @Test fun landscapeViewportAndAncestorClipBothConstrainAnExpandedHitTarget() {
        val landscape = phone.copy(viewport = PxBounds(0f, 0f, 640f, 360f))
        val icon = PxBounds(20f, 326f, 44f, 350f)
        val action = ScaleElement(
            sign, icon,
            target = PxBounds(8f, 314f, 56f, 362f),
            ancestorClip = PxBounds(10f, 0f, 640f, 400f),
        )
        val report = ScaleAudit.inspect(landscape, listOf(action), setOf(sign))
        assertEquals(
            listOf(Cut(sign, Area.TOUCH, hidden = false), SmallTarget(sign, 46.0, 46.0)),
            report.violations,
        )
        assertEquals(setOf(sign), report.failedActions)
        assertFalse(report.frame.isCompactAtLargeText)
    }

    @Test fun densitySetsBothMinimumDimensionsEvenWhenTheIconIsSmaller() {
        for (density in listOf(0.75f, 1f, 1.25f, 2f, 2.625f, 3f)) {
            val viewport = PxBounds(0f, 0f, 320f * density, 640f * density)
            val frame = phone.copy(viewport = viewport, density = density)
            val min = 48f * density
            val icon = PxBounds(4f, 4f, 28f, 28f)
            val action = ScaleElement(sign, icon, target = PxBounds(0f, 0f, min, min))
            val report = ScaleAudit.inspect(frame, listOf(action))
            assertTrue(report.frame.isCompactAtLargeText)
            assertTrue(report.violations.isEmpty())
            for (short in listOf(PxBounds(0f, 0f, min - 0.25f, min), PxBounds(0f, 0f, min, min - 0.25f))) {
                val small = ScaleAudit.inspect(frame, listOf(action.copy(target = short)))
                assertTrue(small.violations.single() is SmallTarget)
            }
        }
    }

    @Test fun nativeFloatDpBoundaryIsStableAtNonstandardAndroidDensities() {
        for (dpi in 120..640) {
            val density = dpi / 160f
            val min = 48f * density
            val frame = phone.copy(density = density)
            val target = PxBounds(0f, 0f, min, min)
            val action = ScaleElement(sign, target, target = target)
            val exact = ScaleAudit.inspect(frame, listOf(action))
            assertTrue("dpi=$dpi: $exact", exact.violations.isEmpty())
            val smaller = action.copy(target = target.copy(right = Math.nextDown(min)))
            val report = ScaleAudit.inspect(frame, listOf(smaller))
            assertTrue("dpi=$dpi: $report", report.violations.single() is SmallTarget)
        }
    }

    @Test fun expandedTargetsConflictEvenWhenPaintAndNeighbourEdgesDoNot() {
        val first = ScaleElement("a", PxBounds(0f, 0f, 36f, 48f), target = PxBounds(0f, 0f, 48f, 48f))
        val second = ScaleElement("b", PxBounds(52f, 0f, 88f, 48f), target = PxBounds(40f, 0f, 88f, 48f))
        val adjacent = ScaleElement("c", PxBounds(88f, 0f, 144f, 48f), target = PxBounds(88f, 0f, 144f, 48f))
        val elements = listOf(second, first, adjacent)
        val report = ScaleAudit.inspect(phone, elements, setOf("b", "c"))
        assertEquals(listOf(Overlap("a", "b", Area.TOUCH)), report.violations)
        assertEquals(setOf("b"), report.failedActions)
        assertEquals(report, ScaleAudit.inspect(phone, elements.reversed(), setOf("c", "b")))
    }

    @Test fun zeroSizedElementsAndFullyHiddenTargetsCannotEscapeDetection() {
        val empty = PxBounds(0f, -0f, -0f, 48f)
        val action = ScaleElement(sign, empty, target = PxBounds(320f, 0f, 368f, 48f))
        val report = ScaleAudit.inspect(phone, listOf(action), setOf(sign))
        assertTrue(report.violations.contains(Cut(sign, Area.VISUAL, hidden = true)))
        assertTrue(report.violations.contains(Cut(sign, Area.TOUCH, hidden = true)))
        assertEquals(setOf(sign), report.failedActions)
    }

    @Test fun invalidMeasurementsAreRejectedInsteadOfProducingFalsePasses() {
        for (bad in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, -1f, 0f)) {
            assertThrows(IllegalArgumentException::class.java) { phone.copy(density = bad) }
            assertThrows(IllegalArgumentException::class.java) { phone.copy(fontScale = bad) }
        }
        assertThrows(IllegalArgumentException::class.java) { PxBounds(0f, Float.NaN, 1f, 1f) }
        assertThrows(IllegalArgumentException::class.java) { PxBounds(0f, 0f, 1f, Float.POSITIVE_INFINITY) }
        assertThrows(IllegalArgumentException::class.java) { PxBounds(9f, 0f, 8f, 4f) }
        assertThrows(IllegalArgumentException::class.java) { phone.copy(viewport = PxBounds(0f, 0f, 0f, 2f)) }
        val item = ScaleElement(sign, button)
        assertThrows(IllegalArgumentException::class.java) { ScaleAudit.inspect(phone, listOf(item, item)) }
        assertThrows(IllegalArgumentException::class.java) { ScaleAudit.inspect(phone, emptyList()) }
    }
}
