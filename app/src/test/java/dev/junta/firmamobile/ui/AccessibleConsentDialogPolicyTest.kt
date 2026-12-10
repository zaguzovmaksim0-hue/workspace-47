package dev.junta.firmamobile.ui

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessibleConsentDialogPolicyTest {
    @Test fun shortLandscapeScrollsHeadingAndFillsReviewWithoutStackingActions() {
        val layout = ConsentDialogLayout.resolve(fontScale = 1.0f, screenWidthDp = 844, screenHeightDp = 390)
        assertFalse(layout.compact)
        assertTrue(layout.scrollHeading)
        assertTrue(layout.fillReviewWidth)
    }

    @Test fun exactThresholdBoundariesMatchCompactAndShortConsentPolicy() {
        assertEquals(
            ConsentDialogLayout(compact = true, scrollHeading = true, fillReviewWidth = true),
            ConsentDialogLayout.resolve(fontScale = 1.5f, screenWidthDp = 600, screenHeightDp = 900),
        )
        assertEquals(
            ConsentDialogLayout(compact = false, scrollHeading = false, fillReviewWidth = false),
            ConsentDialogLayout.resolve(fontScale = 1.49f, screenWidthDp = 361, screenHeightDp = 481),
        )
        assertEquals(
            ConsentDialogLayout(compact = true, scrollHeading = true, fillReviewWidth = true),
            ConsentDialogLayout.resolve(fontScale = 1.0f, screenWidthDp = 360, screenHeightDp = 900),
        )
        assertEquals(
            ConsentDialogLayout(compact = false, scrollHeading = true, fillReviewWidth = true),
            ConsentDialogLayout.resolve(fontScale = 1.0f, screenWidthDp = 361, screenHeightDp = 480),
        )
    }

    @Test fun invalidConsentLayoutCombinationsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            ConsentDialogLayout(compact = true, scrollHeading = false, fillReviewWidth = true)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ConsentDialogLayout(compact = false, scrollHeading = true, fillReviewWidth = false)
        }
    }

    @Test fun seededConsentLayoutIsMonotoneAndPreservesImplicationChain() {
        val random = Random(0xC05E)
        repeat(1_200) {
            val fontScale = random.nextDouble(0.85, 2.25).toFloat()
            val widthDp = random.nextInt(240, 1_200)
            val heightDp = random.nextInt(240, 1_200)
            val layout = ConsentDialogLayout.resolve(fontScale, widthDp, heightDp)
            if (layout.compact) assertTrue(layout.scrollHeading)
            if (layout.scrollHeading) assertTrue(layout.fillReviewWidth)
            val tighter = ConsentDialogLayout.resolve(fontScale + 0.1f, widthDp - 1, heightDp - 1)
            if (layout.compact) assertTrue(tighter.compact)
            if (layout.scrollHeading) assertTrue(tighter.scrollHeading)
            if (layout.fillReviewWidth) assertTrue(tighter.fillReviewWidth)
        }
    }
}
