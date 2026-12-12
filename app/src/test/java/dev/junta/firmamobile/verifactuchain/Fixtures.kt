package dev.junta.firmamobile.verifactuchain

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

// Published AEAT and Ministerio del Interior example identifiers. No private data.
internal object Fixtures {
    val madrid: ZoneId = ZoneId.of("Europe/Madrid")
    val winter: Instant = Instant.parse("2026-01-12T11:22:33.987Z")
    val clock: Clock = Clock.fixed(winter, madrid)
    val issuer = Taxpayer("89890001K", "Emisión & Prueba")
    val recipient = Taxpayer("12345678Z", "Cliente <A>")
    val system = BillingSystem(
        producer = issuer,
        name = "Taller de prueba",
        code = "A5",
        version = "1.2",
        installation = "Puesto-01",
        usage = SystemUsage(verifactuOnly = true, multiCapable = false, shared = false),
    )
    val profile = BillingProfile(issuer, system)
    val id = InvoiceId(issuer.nif, "A/0001", LocalDate.now(clock))
    val full = Alta(
        id, InvoiceType.F1, recipient, "Prueba & <nota> á \"3\" '4' ]]>",
        VatLine("EUR", "100", VatRate.STANDARD, "21.0", "121.00"),
    )
    val simple = Alta(
        id.copy(serial = "S/0001"), InvoiceType.F2, null, "Prueba simplificada",
        VatLine("EUR", "10.05", VatRate.REDUCED, "1.01", "11.06"),
    )

    fun chain(at: Clock = clock) = VeriFactuChain(profile, at)
}
