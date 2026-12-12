package dev.junta.firmamobile.ui.facturae

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentDetails
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPhase
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPrompt
import dev.junta.firmamobile.afirma.servlet.FacturaeReviewData
import dev.junta.firmamobile.afirma.servlet.FacturaeRole
import dev.junta.firmamobile.signing.facturae.FacturaeInvoice
import dev.junta.firmamobile.signing.facturae.SyntheticFacturae
import dev.junta.firmamobile.testing.createComposeRule
import dev.junta.firmamobile.ui.ConsentSignaturePolicy
import dev.junta.firmamobile.ui.theme.JuntaFirmaTheme
import java.util.UUID
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class FacturaeReviewTest {
    @get:Rule val rule = createComposeRule()

    @Test
    @Config(qualifiers = "es-w320dp-h520dp-port")
    fun exactInvoiceRecipientAmountsAndCautionAreReachableAtDoubleTextSize() {
        val invoice = FacturaeInvoice.inspect(SyntheticFacturae.invoice().encodeToByteArray())
        val review = mutableStateOf<FacturaeReviewData?>(FacturaeReviewData(invoice, FacturaeRole.THIRD))
        val token = UUID.randomUUID()
        rule.setContent {
            JuntaFirmaTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                    Column(Modifier.size(248.dp, 300.dp).verticalScroll(rememberScrollState())) {
                        ConsentSignaturePolicy(
                            AfirmaConsentPrompt(
                                token,
                                AfirmaConsentDetails(null, "https://storage.example", "sign", null, null, 10, null),
                                AfirmaConsentPhase.REVIEW, null, null, invoiceReview = review.value,
                            ),
                        )
                    }
                }
            }
        }
        listOf(
            "Facturae 3.2.2", "00007", "106.00 EUR", "NIF: SYNSELL01", "NIF: SYNBUY002",
            "SYN000001", "SYN000002", "SYN000003", "21.00 EUR", "15.00 EUR",
            "tercero", "tu NIF puede ser distinto", "factura completa",
        ).forEach { fragment ->
            rule.onNodeWithText(fragment, substring = true).performScrollTo().assertIsDisplayed()
        }
        rule.runOnIdle { review.value = null }
        rule.onNodeWithTag("facturae-review").assertDoesNotExist()
        rule.onNodeWithText("SYNSELL01", substring = true).assertDoesNotExist()
    }
}
