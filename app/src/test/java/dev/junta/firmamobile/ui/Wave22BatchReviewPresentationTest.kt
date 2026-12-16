package dev.junta.firmamobile.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentDetails
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPhase
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPrompt
import dev.junta.firmamobile.afirma.servlet.NativeBatchConsentReview
import dev.junta.firmamobile.afirma.servlet.NativeBatchDescriptor
import dev.junta.firmamobile.afirma.servlet.NativeBatchItem
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.util.UUID
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "es-rES-w320dp-h640dp-mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class Wave22BatchReviewPresentationTest {
    @get:Rule val rule = createComposeRule()

    @Test fun seededCountsPreserveOrderAndBlankIdentifiers() {
        val random = Random(2202)
        val operations = listOf("sign", "cosign", "countersign")
        repeat(40) {
            for (size in listOf(1, 2, 32)) {
                val items = List(size) { index ->
                    item(if (index == 0 || random.nextBoolean()) "" else "fixture-$index",
                        operations[random.nextInt(operations.size)])
                }
                val review = review(items, local = false)
                val expected = operations.associateWith { op -> items.count { it.operation == op } }
                    .filterValues { it > 0 }
                assertEquals(expected, batchReviewOperationCounts(review))
                assertEquals(size, batchReviewOperationCounts(review).values.sum())
                assertEquals(items.map { it.operation }, review.documents.map { it.operation })
                assertEquals(items.map { it.id }, review.documents.map { it.identifier })
                review.documents.forEach { assertNull(it.evidence) }
            }
        }
    }

    @Test fun nativeReviewAtTwoHundredPercentPagesAndResetsWithoutConsent() {
        RuntimeEnvironment.setFontScale(2f)
        val random = Random(2202)
        val small = listOf(1, 2).map { size ->
            prompt(List(size) { index -> item(if (index == 0) "" else "fixture-$index", "sign") },
                UUID(22, size.toLong()))
        }
        val large = prompt(List(32) { index ->
            item(if (index == 0) "" else "fixture-$index",
                if (index == 31) "sign" else listOf("sign", "cosign")[random.nextInt(2)])
        }, UUID(22, 32))
        val state = mutableStateOf(small.first())
        val actions = mutableListOf<String>()
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2.0f)) {
                JuntaFirmaTheme {
                    NativeAfirmaConsentDialog(state.value, { actions += "confirm" }, {},
                        { actions += "cancel" }, {})
                }
            }
        }
        for (current in small + large) {
            rule.runOnIdle { state.value = current }
            val size = current.details.batchItems!!
            rule.onNodeWithTag("native-batch-documents").assertDoesNotExist()
            rule.onNodeWithTag("native-batch-count").performScrollTo()
                .assertTextEquals("Documentos en el lote: $size")
            rule.onNodeWithTag("native-batch-operation-summary").performScrollTo().assertIsDisplayed()
            click("native-batch-documents-toggle")
            rule.onNodeWithTag("native-batch-document-0").performScrollTo().assertTextEquals("Documento 1")
            val firstPage = minOf(size, 8)
            rule.onNodeWithTag("native-batch-visible-count").performScrollTo()
                .assertTextEquals("$firstPage de $size documentos")
            if (size <= 8) {
                rule.onNodeWithTag("native-batch-documents-more").assertDoesNotExist()
            } else {
                rule.onNodeWithTag("native-batch-document-8").assertDoesNotExist()
                click("native-batch-documents-more")
                rule.onNodeWithTag("native-batch-visible-count").performScrollTo()
                    .assertTextEquals("16 de 32 documentos")
                rule.onNodeWithTag("native-batch-document-15").performScrollTo().assertIsDisplayed()
                rule.onNodeWithTag("native-batch-document-16").assertDoesNotExist()
            }
            rule.onNodeWithTag("native-afirma-cancel").assertIsDisplayed().assertIsEnabled()
        }
        // Technical evidence is complete even though only sixteen compact rows are composed.
        click("native-afirma-details-toggle")
        rule.onNodeWithTag("native-batch-document-bytes-31").performScrollTo()
            .assertTextEquals("Datos del documento en este dispositivo: 3 bytes")
        rule.onNodeWithTag("native-batch-document-sha256-31").performScrollTo()
            .assertTextContains("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                substring = true)
        rule.runOnIdle {
            assertEquals(emptyList<String>(), actions)
            state.value = large.copy(token = UUID(22, 33))
        }
        rule.onNodeWithTag("native-batch-documents").assertDoesNotExist()
        rule.onNodeWithTag("native-afirma-details").assertDoesNotExist()
        click("native-batch-documents-toggle")
        rule.onNodeWithTag("native-batch-visible-count").performScrollTo().assertTextEquals("8 de 32 documentos")
        rule.onNodeWithTag("native-batch-document-8").assertDoesNotExist()
        rule.mainClock.advanceTimeBy(CONSENT_ARM_DELAY_MS + 200)
        rule.waitForIdle()
        rule.onNodeWithTag("native-afirma-confirm").assertIsDisplayed().assertIsEnabled().performClick()
        rule.onNodeWithTag("native-afirma-cancel").assertIsDisplayed().performClick()
        rule.runOnIdle { assertEquals(listOf("confirm", "cancel"), actions) }
    }

    private fun click(tag: String) {
        rule.onNodeWithTag(tag).performScrollTo().assertIsDisplayed().performClick()
    }

    private fun item(id: String, operation: String) =
        NativeBatchItem(id, "CAdES", operation, "YWJj", emptyMap())

    private fun review(items: List<NativeBatchItem>, local: Boolean) =
        NativeBatchConsentReview.from(
            NativeBatchDescriptor(true, SigningAlgorithm.SHA256_WITH_RSA, false, items), localBatch = local,
        )

    private fun prompt(items: List<NativeBatchItem>, token: UUID) = AfirmaConsentPrompt(
        token, AfirmaConsentDetails("https://portal.example", "https://service.example",
            "batch", "CAdES", "SHA256withRSA", 128, null, batchItems = items.size,
            batchReview = review(items, local = true)),
        AfirmaConsentPhase.REVIEW, "Demo", null,
    )
}
