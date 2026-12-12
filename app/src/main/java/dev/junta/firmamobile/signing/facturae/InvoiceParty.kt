package dev.junta.firmamobile.signing.facturae

import dev.junta.firmamobile.signing.facturae.FacturaeInvoice.Centre
import dev.junta.firmamobile.signing.facturae.FacturaeInvoice.Party

private const val LOCATION = 50
private val taxId = Regex("[A-Za-z0-9-]{3,30}")
private val code = Regex("[A-Za-z0-9]{1,10}")
private val role = Regex("0[1-9]")
private val postCode = Regex("[0-9]{5}")

internal fun InvoiceFields.readParty(): Party {
    val (person, identifier) = section("TaxIdentification") {
        val kind = text("PersonTypeCode")
        expect("ResidenceTypeCode", "R")
        val id = text("TaxIdentificationNumber", InvoiceFields.NAME)
        require(id.matches(taxId))
        kind to id
    }
    val centres = if (has("AdministrativeCentres")) {
        section("AdministrativeCentres") { repeated("AdministrativeCentre") { readCentre() } }
    } else {
        emptyList()
    }
    require(centres.distinctBy(Centre::role).size == centres.size)
    val name = when (person) {
        "J" -> section("LegalEntity") {
            val full = text("CorporateName", InvoiceFields.ADDRESS)
            if (has("TradeName")) text("TradeName", InvoiceFields.NAME)
            address()
            full
        }
        "F" -> section("Individual") {
            val parts = listOfNotNull(
                text("Name", InvoiceFields.NAME),
                text("FirstSurname", InvoiceFields.NAME),
                if (has("SecondSurname")) text("SecondSurname", InvoiceFields.NAME) else null,
            )
            address()
            parts.joinToString(" ")
        }
        else -> error("Unsupported person code")
    }
    return Party(identifier, name, centres)
}

private fun InvoiceFields.readCentre(): Centre {
    val identifier = text("CentreCode")
    val type = text("RoleTypeCode")
    require(identifier.matches(code) && type.matches(role))
    if (has("Name")) text("Name", InvoiceFields.NAME)
    address()
    if (has("CentreDescription")) text("CentreDescription", InvoiceFields.DESCRIPTION)
    return Centre(type, identifier)
}

private fun InvoiceFields.address() = section("AddressInSpain") {
    text("Address", InvoiceFields.ADDRESS)
    require(text("PostCode").matches(postCode))
    text("Town", LOCATION)
    text("Province")
    expect("CountryCode", "ESP")
}
