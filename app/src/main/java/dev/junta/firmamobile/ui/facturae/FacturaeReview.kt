package dev.junta.firmamobile.ui.facturae

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.FacturaeReviewData
import dev.junta.firmamobile.signing.facturae.FacturaeInvoice

/** The secure parent owns scrolling and consent. Nothing here survives a closed review. */
@Composable
internal fun FacturaeReview(review: FacturaeReviewData) {
    val invoice = review.invoice
    val header = invoice.invoice
    val totals = invoice.totals
    Column(
        modifier = Modifier.fillMaxWidth().testTag("facturae-review"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(R.string.invoice_review_heading, invoice.version),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
        )
        Text(stringResource(R.string.invoice_review_line, header.number, header.date))
        header.series?.let { Text(stringResource(R.string.invoice_review_series, it)) }
        Text(
            stringResource(R.string.invoice_review_total, totals.total, header.currency),
            style = MaterialTheme.typography.titleLarge,
        )
        InvoiceParty(invoice.seller, seller = true)
        InvoiceParty(invoice.buyer, seller = false)
        Text(stringResource(R.string.invoice_review_base, totals.base, header.currency))
        Text(stringResource(R.string.invoice_review_vat, totals.vat, header.currency))
        Text(stringResource(R.string.invoice_review_retained, totals.retained, header.currency))
        Text(
            stringResource(R.string.invoice_review_role, review.role.wire),
            style = MaterialTheme.typography.titleSmall,
        )
        Text(stringResource(R.string.invoice_review_authority))
        if (review.sendOnConfirm) {
            Text(stringResource(R.string.invoice_review_return), style = MaterialTheme.typography.titleSmall)
        }
    }
}

@Composable
private fun InvoiceParty(party: FacturaeInvoice.Party, seller: Boolean) {
    val label = if (seller) R.string.invoice_review_seller else R.string.invoice_review_buyer
    Text(stringResource(label, party.name, party.taxId), style = MaterialTheme.typography.titleSmall)
    if (!seller && party.centres.isEmpty()) Text(stringResource(R.string.invoice_review_no_centre))
    party.centres.forEach { centre ->
        Text(
            stringResource(R.string.invoice_review_centre, party.taxId, centre.role, centre.code),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
