package dev.junta.firmamobile.signing.facturae

/** No real NIF, address, invoice or directory code. Common subset of the three official XSDs. */
internal object SyntheticFacturae {
    val schemas = mapOf(
        "3.2" to "http://www.facturae.es/Facturae/2009/v3.2/Facturae",
        "3.2.1" to "http://www.facturae.es/Facturae/2014/v3.2.1/Facturae",
        "3.2.2" to "http://www.facturae.gob.es/formato/Versiones/Facturaev3_2_2.xml",
    )

    fun invoice(version: String = "3.2.2", withholding: Boolean = true): String {
        val total = if (withholding) "106.00" else "121.00"
        val retained = if (withholding) "15.00" else "0.00"
        val irpf = if (withholding) "<TaxesWithheld>${tax("04", "15.00")}</TaxesWithheld>" else ""
        val iva = "<TaxesOutputs>${tax("01", "21.00")}</TaxesOutputs>"
        return """
            <fe:Facturae xmlns:fe="${schemas.getValue(version)}">
              <FileHeader>
                <SchemaVersion>$version</SchemaVersion><Modality>I</Modality><InvoiceIssuerType>EM</InvoiceIssuerType>
                <Batch>
                  <BatchIdentifier>TEST-BATCH</BatchIdentifier><InvoicesCount>1</InvoicesCount>
                  <TotalInvoicesAmount>${amount(total)}</TotalInvoicesAmount>
                  <TotalOutstandingAmount>${amount(total)}</TotalOutstandingAmount>
                  <TotalExecutableAmount>${amount(total)}</TotalExecutableAmount>
                  <InvoiceCurrencyCode>EUR</InvoiceCurrencyCode>
                </Batch>
              </FileHeader>
              <Parties>
                <SellerParty>${party("SYNSELL01", "")}</SellerParty>
                <BuyerParty>${party("SYNBUY002", centres())}</BuyerParty>
              </Parties>
              <Invoices><Invoice>
                <InvoiceHeader>
                  <InvoiceNumber>00007</InvoiceNumber><InvoiceSeriesCode>TEST</InvoiceSeriesCode>
                  <InvoiceDocumentType>FC</InvoiceDocumentType><InvoiceClass>OO</InvoiceClass>
                </InvoiceHeader>
                <InvoiceIssueData>
                  <IssueDate>2024-02-29</IssueDate><InvoiceCurrencyCode>EUR</InvoiceCurrencyCode>
                  <TaxCurrencyCode>EUR</TaxCurrencyCode><LanguageName>es</LanguageName>
                </InvoiceIssueData>
                $iva
                $irpf
                <InvoiceTotals>
                  <TotalGrossAmount>100.00</TotalGrossAmount>
                  <TotalGrossAmountBeforeTaxes>100.00</TotalGrossAmountBeforeTaxes>
                  <TotalTaxOutputs>21.00</TotalTaxOutputs><TotalTaxesWithheld>$retained</TotalTaxesWithheld>
                  <InvoiceTotal>$total</InvoiceTotal><TotalOutstandingAmount>$total</TotalOutstandingAmount>
                  <TotalExecutableAmount>$total</TotalExecutableAmount>
                </InvoiceTotals>
                <Items><InvoiceLine>
                  <ItemDescription>Prueba sintética &amp; local</ItemDescription><Quantity>2</Quantity>
                  <UnitPriceWithoutTax>50.000000</UnitPriceWithoutTax><TotalCost>100.000000</TotalCost>
                  <GrossAmount>100.000000</GrossAmount>
                  $irpf
                  $iva
                </InvoiceLine></Items>
              </Invoice></Invoices>
            </fe:Facturae>
        """.trimIndent()
    }

    private fun amount(value: String) = "<TotalAmount>$value</TotalAmount>"

    private fun tax(code: String, rate: String) = """
        <Tax><TaxTypeCode>$code</TaxTypeCode><TaxRate>$rate</TaxRate>
          <TaxableBase>${amount("100.00")}</TaxableBase><TaxAmount>${amount(rate)}</TaxAmount>
        </Tax>
    """.trimIndent()

    private fun party(id: String, centres: String) = """
        <TaxIdentification>
          <PersonTypeCode>J</PersonTypeCode><ResidenceTypeCode>R</ResidenceTypeCode>
          <TaxIdentificationNumber>$id</TaxIdentificationNumber>
        </TaxIdentification>
        $centres
        <LegalEntity><CorporateName>TEST $id</CorporateName>${address()}</LegalEntity>
    """.trimIndent()

    private fun address() = """
        <AddressInSpain><Address>TEST</Address><PostCode>00000</PostCode>
          <Town>TEST</Town><Province>TEST</Province><CountryCode>ESP</CountryCode>
        </AddressInSpain>
    """.trimIndent()

    private fun centres() = listOf("01", "02", "03").joinToString(
        separator = "", prefix = "<AdministrativeCentres>", postfix = "</AdministrativeCentres>",
    ) { code ->
        "<AdministrativeCentre><CentreCode>SYN0000$code</CentreCode><RoleTypeCode>$code</RoleTypeCode>" +
            address() + "</AdministrativeCentre>"
    }
}
