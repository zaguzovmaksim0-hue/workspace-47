package dev.junta.firmamobile.signing.facturae

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FacturaeInvoiceTest {
    @Test fun acceptsEachMatchedVersionAndPreservesExactReviewedFields() {
        SyntheticFacturae.schemas.keys.forEach { version ->
            val bytes = SyntheticFacturae.invoice(version).encodeToByteArray()
            val snapshot = bytes.copyOf()
            val review = FacturaeInvoice.inspect(bytes)
            assertTrue(bytes.contentEquals(snapshot))
            assertEquals(version, review.version)
            assertEquals("SYNSELL01", review.seller.taxId)
            assertEquals("SYNBUY002", review.buyer.taxId)
            assertEquals("TEST SYNBUY002", review.buyer.name)
            assertEquals(listOf("01", "02", "03"), review.buyer.centres.map { it.role })
            assertEquals(listOf("SYN000001", "SYN000002", "SYN000003"), review.buyer.centres.map { it.code })
            assertEquals("00007", review.invoice.number)
            assertEquals("TEST", review.invoice.series)
            assertEquals("2024-02-29", review.invoice.date)
            assertEquals("100.00", review.totals.base)
            assertEquals("21.00", review.totals.vat)
            assertEquals("15.00", review.totals.retained)
            assertEquals("106.00", review.totals.total)
            assertEquals("EUR", review.invoice.currency)
            assertFalse(listOf(review, review.seller, review.buyer, review.buyer.centres).toString().contains("SYN"))
        }
    }

    @Test fun noWithholdingNoDirectoryAndNoSeriesAreNotInvented() {
        val source = SyntheticFacturae.invoice(withholding = false)
            .replace(Regex("<AdministrativeCentres>[\\s\\S]*?</AdministrativeCentres>"), "")
            .replace("<InvoiceSeriesCode>TEST</InvoiceSeriesCode>", "")
        val review = FacturaeInvoice.inspect(source.encodeToByteArray())
        assertTrue(review.buyer.centres.isEmpty())
        assertNull(review.invoice.series)
        assertEquals("0.00", review.totals.retained)
        assertEquals("121.00", review.totals.total)
    }

    @Test fun confinesVersionAndDecimalsToTheActualInvoiceSchema() {
        SyntheticFacturae.schemas.keys.forEach { actual ->
            SyntheticFacturae.schemas.keys.filterNot { it == actual }.forEach { other ->
                reject(SyntheticFacturae.invoice(actual).replace(">$actual<", ">$other<"))
            }
        }
        reject(SyntheticFacturae.invoice("3.2").replace("50.000000", "50.00"))
        val later = SyntheticFacturae.invoice("3.2.1").replace("50.000000", "50.00")
            .replace("<InvoiceTotal>106.00", "<InvoiceTotal>106.00000000")
        assertEquals("106.00000000", FacturaeInvoice.inspect(later.encodeToByteArray()).totals.total)
        reject(later.replace("106.00000000", "106.000000000"))
    }

    @Test fun refusesPartialOrAmbiguousInvoicesWithoutEchoingData() {
        val source = SyntheticFacturae.invoice()
        val edits = listOf(
            "<InvoicesCount>1" to "<InvoicesCount>2",
            "<InvoiceIssuerType>EM" to "<InvoiceIssuerType>RE",
            "<InvoiceClass>OO" to "<InvoiceClass>OR",
            "<Invoices>" to "<Invoices><Invoice/>",
            "<Parties>" to "<Parties>not a field",
            "<BuyerParty>" to "<BuyerParty xmlns=\"urn:other\">",
            "<BuyerParty>" to "<BuyerParty><TaxIdentification/>",
            "<SellerParty>" to "<SellerParty id=\"unreviewed\">",
            "</fe:Facturae>" to "<Extensions/></fe:Facturae>",
            "</fe:Facturae>" to "<Signature/></fe:Facturae>",
            "SYNBUY002" to "SYN\u202EBUY002",
            "<RoleTypeCode>02" to "<RoleTypeCode>01",
            "<ItemDescription>" to "<ItemDescription><Name/>",
            "2024-02-29" to "2023-02-29",
            ">EUR<" to ">USD<",
            "<TaxTypeCode>04" to "<TaxTypeCode>05",
            "<TaxRate>21.00" to "<TaxRate>25.00",
            "<Quantity>2" to "<Quantity>1",
            "<TotalTaxOutputs>21.00" to "<TotalTaxOutputs>20.00",
            "<InvoiceTotal>106.00" to "<InvoiceTotal>107.00",
            "<TotalAmount>106.00" to "<TotalAmount>105.00",
            "<GrossAmount>100.000000" to "<GrossAmount>100.100000",
        )
        edits.forEach { (before, after) ->
            assertTrue(source.contains(before))
            reject(source.replaceFirst(before, after))
        }
        reject("<!DOCTYPE Facturae>$source")
        reject("<?display ignored?>$source")
        reject("<root>$source</root>")
        reject(source.replace("SYNBUY002", "A".repeat(2_097_153)))
    }

    @Test fun individualAndRepeatedLinesReconcileBeforeReview() {
        val source = SyntheticFacturae.invoice()
            .replaceFirst("<PersonTypeCode>J", "<PersonTypeCode>F")
            .replaceFirst(
                "<LegalEntity><CorporateName>TEST SYNSELL01</CorporateName>",
                "<Individual><Name>Test</Name><FirstSurname>Person</FirstSurname>",
            )
            .replaceFirst("</LegalEntity>", "</Individual>")
        val line = source.substringAfter("<Items>").substringBefore("</Items>")
        val half = line.replace("100.00", "50.00")
            .replace("<Quantity>2", "<Quantity>1")
            .replace("<TotalAmount>15.00", "<TotalAmount>7.50")
            .replace("<TotalAmount>21.00", "<TotalAmount>10.50")
        val split = source.replace(line, half + half)
        val review = FacturaeInvoice.inspect(split.encodeToByteArray())
        assertEquals("Test Person", review.seller.name)
        assertEquals("106.00", review.totals.total)
        reject(split.replace(half + half, half))
        reject(split.replaceFirst("<TotalAmount>7.50", "<TotalAmount>7.51"))
    }

    @Test fun seededChangesToExactTotalsCannotCrossTheReviewBoundary() {
        val random = Random(33991)
        val source = SyntheticFacturae.invoice()
        repeat(64) {
            val cents = random.nextInt(1, 100).toString().padStart(2, '0')
            reject(source.replace("<InvoiceTotal>106.00", "<InvoiceTotal>106.$cents"))
        }
    }

    private fun reject(source: String) {
        val failure = assertThrows(IllegalArgumentException::class.java) {
            FacturaeInvoice.inspect(source.encodeToByteArray())
        }
        assertFalse(failure.toString().contains("SYN"))
        assertNull(failure.cause)
    }
}
