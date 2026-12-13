package dev.junta.firmamobile.paperqr

import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InvoiceQrTest {
    private val url = "https://www2.agenciatributaria.gob.es/wlpl/TIKE-CONT/ValidarQR"
    private val issuer = dni(89_890_001)
    private val query = "nif=$issuer&numserie=12345678%26G33&fecha=01-09-2024&importe=241.4"

    @Test
    fun aeatProductionProfileIsParsedAsEvidenceNotAnAction() {
        val invoice = inspectPaperCode("$url?$query") as PaperReading.Invoice
        assertEquals(InvoiceSystem.VERI_FACTU, invoice.system)
        assertEquals("0.5.0", invoice.profileVersion)
        assertTrue(invoice.revealIssuerNif() == issuer)
        assertTrue(invoice.revealSerial() == "12345678&G33")
        assertEquals(LocalDate.of(2024, 9, 1), invoice.issued)
        assertEquals(BigDecimal("241.40"), invoice.total)
        assertEquals("Invoice(VERI_FACTU, redacted)", invoice.toString())
    }

    @Test
    fun nonReportingInvoiceIsNotPresentedAsVerifactu() {
        val organization = "B" + "0".repeat(8)
        val serial = "R%2F4%20A%2B%25"
        val fields = "fecha=29-02-2028&importe=-999999999999.99&numserie=$serial&nif=$organization"
        val other = url.replace("www2", "WWW2") + "NoVerifactu"
        val invoice = inspectPaperCode("$other?$fields") as PaperReading.Invoice
        assertEquals(InvoiceSystem.NO_VERI_FACTU, invoice.system)
        assertEquals(BigDecimal("-999999999999.99"), invoice.total)
        assertTrue(invoice.revealSerial() == "R/4 A+%")
        assertTrue(invoice.revealIssuerNif() == organization)
    }

    @Test
    fun nieCheckDigitAndTotalBoundariesAreNotGuessed() {
        val foreignNif = "X" + dni(123).drop(1)
        val fields = query.replace(issuer, foreignNif)
        val parsed = inspectPaperCode("$url?" + fields.replace("241.4", "0")) as PaperReading.Invoice
        assertTrue(parsed.revealIssuerNif() == foreignNif)
        assertEquals(BigDecimal("0.00"), parsed.total)
        assertBlocked("$url?" + fields.replace(foreignNif, foreignNif.dropLast(1) + "I"))
    }

    @Test
    fun noTestHostCredentialsLookalikesPortFragmentsOrRedirects() {
        val authority = "www2.agenciatributaria.gob.es"
        listOf(
            url.replace(authority, "prewww2.aeat.es"),
            url.replace(authority, "$authority.example.org"),
            url.replace(authority, "x.$authority"),
            url.replace(authority, "example.org@$authority"),
            url.replace(authority, "$authority@example.org"),
            url.replace(authority, "$authority:443"),
            url.replace(authority, "$authority."),
            url.replace("www2.", "www2%2e"),
            url.replace("gob.es", "g\u043eb.es"),
            url.replace("https", "http"),
            url.replace("/ValidarQR", "/./ValidarQR"),
            url.replace("/ValidarQR", "/validarqr"),
            "$url/",
        ).forEach { assertBlocked("$it?$query") }
        listOf("#", "#section", "&formato=json", "&idioma=es", "&next=example.org", "&").forEach {
            assertBlocked("$url?$query$it")
        }
    }

    @Test
    fun requiresExactlyFourLiteralFieldsWithOneValueEach() {
        val parts = query.split('&')
        parts.indices.forEach { index ->
            val subset = parts.filterIndexed { i, _ -> i != index }
            assertBlocked("$url?" + subset.joinToString("&"))
            assertBlocked("$url?" + (subset + subset.first()).joinToString("&"))
            assertBlocked("$url?" + (parts + parts[index]).joinToString("&"))
        }
        listOf("", "?", "?$query?", "?$query=", "?" + query.replace("nif=", "%6Eif=")).forEach {
            assertBlocked(url + it)
        }
    }

    @Test
    fun rejectsAmbiguousMalformedAndOverlongSerialNumbers() {
        listOf(
            "", "%20", "x%20", "%20x", "%", "%F", "%GG", "%0a", "%7f", "%80", "%FF", "%C3%A9",
            "%22", "%27", "%3C", "%3e", "%3D", "a=b", "%2526", "A&B", "A+B", "https%3A%2F%2Fexample.org",
            "A".repeat(61), "%30".repeat(61),
        ).forEach { assertBlocked(invoiceUrl(it)) }
        val longest = inspectPaperCode(invoiceUrl("%41".repeat(60))) as PaperReading.Invoice
        assertTrue(longest.revealSerial() == "A".repeat(60))
    }

    @Test
    fun noNumericRecoveryOrLenientCalendarRollover() {
        listOf("", "1e5", ".25", "01.", "1.001", "--2", "3,21", "1000000000000", "1 2", "+8").forEach {
            assertBlocked("$url?" + query.replace("241.4", it))
        }
        listOf("1-01-2027", "00-01-2027", "29-02-2026", "31-04-2026", "01-01-0000", "2030-01-01").forEach {
            assertBlocked("$url?" + query.replace("01-09-2024", it))
        }
        listOf("", issuer.dropLast(1), issuer.dropLast(1) + "Z", "B" + "1".repeat(8), "x".repeat(9)).forEach {
            assertBlocked("$url?" + query.replace(issuer, it))
        }
    }

    @Test
    fun deterministicRoundTripWithShuffledFieldsAndMutation() {
        val random = Random(460023)
        val formatter = DateTimeFormatter.ofPattern("dd-MM-uuuu", Locale.ROOT)
        repeat(500) { step ->
            val date = LocalDate.of(2025, 1, 1).plusDays(random.nextLong(5000L))
            val amount = BigDecimal.valueOf(random.nextLong(-1000000L, 1000000L), 2)
            val nif = dni(random.nextInt(100_000_000))
            val parts = listOf(
                "nif=$nif", "fecha=" + formatter.format(date), "numserie=X%26%20$step", "importe=$amount",
            ).shuffled(random)
            val text = "$url?" + parts.joinToString("&")
            val invoice = inspectPaperCode(text) as PaperReading.Invoice
            assertEquals(date, invoice.issued)
            assertEquals(amount, invoice.total)
            assertTrue(invoice.revealIssuerNif() == nif && invoice.revealSerial() == "X& $step")
            assertBlocked(text + "&" + parts.random(random))
            assertBlocked(text.replace("www2.", "www" + random.nextInt(3, 100) + "."))
        }
    }

    private fun invoiceUrl(serial: String) = "$url?" + query.replace("12345678%26G33", serial)

    private fun dni(number: Int): String = number.toString().padStart(8, '0') + "TRWAGMYFPDXBNJZSQVHLCKE"[number % 23]

    private fun assertBlocked(raw: String) = assertTrue(inspectPaperCode(raw) is PaperReading.Blocked)
}
