package dev.junta.firmamobile.signing.facturae

import dev.junta.firmamobile.afirma.servlet.NativeSigningXml
import java.math.BigDecimal
import org.w3c.dom.Document

/**
 * Local signing subset of https://www.facturae.gob.es/formato/ultima-version .
 * One unsigned, seller-issued, original full EUR invoice with Spanish addresses, IVA and optional
 * IRPF. Unknown fields, adjustments and unverifiable totals fail closed, never as generic XAdES.
 * This is not a check of tax IDs, directory registrations, authority or fiscal compliance.
 * Regular classes intentionally keep personal details out of generated toString/copy methods.
 */
internal class FacturaeInvoice private constructor(
    val version: String,
    val seller: Party,
    val buyer: Party,
    val invoice: Header,
    val totals: Totals,
) {
    class Party(val taxId: String, val name: String, val centres: List<Centre>)
    class Centre(val role: String, val code: String)
    class Header(val number: String, val series: String?, val date: String, val currency: String)
    class Totals(val base: String, val vat: String, val retained: String, val total: String)

    companion object {
        private const val BATCH_IDENTIFIER = 70
        private val versions = mapOf(
            "http://www.facturae.es/Facturae/2009/v3.2/Facturae" to "3.2",
            "http://www.facturae.es/Facturae/2014/v3.2.1/Facturae" to "3.2.1",
            "http://www.facturae.gob.es/formato/Versiones/Facturaev3_2_2.xml" to "3.2.2",
        )

        /** Bytes stay owned by the caller. Never surface XML parser diagnostics with source text. */
        fun inspect(bytes: ByteArray): FacturaeInvoice = try {
            inspectDocument(NativeSigningXml.parse(bytes))
        } catch (_: Exception) {
            throw IllegalArgumentException("Unsupported Facturae invoice")
        }

        internal fun inspectDocument(document: Document): FacturaeInvoice {
            val root = document.documentElement
            require(root.localName == "Facturae" && root.previousSibling == null && root.nextSibling == null)
            val version = requireNotNull(versions[root.namespaceURI])
            val attributes = root.attributes
            for (index in 0 until attributes.length) {
                val attr = attributes.item(index)
                require(attr.namespaceURI == "http://www.w3.org/2000/xmlns/")
            }
            return InvoiceFields.root(root, version) {
                val expected = section("FileHeader") { readBatch() }
                val parties = section("Parties") {
                    section("SellerParty") { readParty() } to section("BuyerParty") { readParty() }
                }
                section("Invoices") {
                    section("Invoice") {
                        FacturaeInvoice(version, parties.first, parties.second, header(), amounts(expected))
                    }
                }
            }
        }

        private fun InvoiceFields.readBatch(): BigDecimal {
            expect("SchemaVersion", version)
            expect("Modality", "I")
            expect("InvoiceIssuerType", "EM")
            return section("Batch") {
                text("BatchIdentifier", BATCH_IDENTIFIER)
                expect("InvoicesCount", "1")
                val batchTotal = amount("TotalInvoicesAmount")
                require(batchTotal.compareTo(amount("TotalOutstandingAmount")) == 0)
                require(batchTotal.compareTo(amount("TotalExecutableAmount")) == 0)
                expect("InvoiceCurrencyCode", "EUR")
                batchTotal
            }
        }

        private fun InvoiceFields.header(): Header {
            val (number, series) = section("InvoiceHeader") {
                val id = text("InvoiceNumber")
                val prefix = if (has("InvoiceSeriesCode")) text("InvoiceSeriesCode") else null
                expect("InvoiceDocumentType", "FC")
                expect("InvoiceClass", "OO")
                id to prefix
            }
            return section("InvoiceIssueData") {
                val issued = date("IssueDate")
                if (has("OperationDate")) date("OperationDate")
                val currency = text("InvoiceCurrencyCode")
                require(currency == "EUR")
                expect("TaxCurrencyCode", currency)
                require(text("LanguageName") in setOf("es", "ca", "eu", "gl", "en"))
                Header(number, series, issued, currency)
            }
        }
    }
}
