package dev.junta.firmamobile.supportbundle

import dev.junta.firmamobile.piishield.PiiReview
import dev.junta.firmamobile.piishield.PiiShield
import java.math.BigInteger
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SupportPrivacyTest {
    @Test
    fun sensitiveDetailsSuppressTheSignalRatherThanSharingAScrubbedLine() {
        val syntheticAccount = "0".repeat(20)
        val control = 98 - (syntheticAccount + "142800").toBigInteger().mod(BigInteger.valueOf(97)).toInt()
        val details = listOf(
            "0".repeat(8) + "T",
            "X" + "0".repeat(7) + "T",
            "ES" + control.toString().padStart(2, '0') + syntheticAccount,
            "+34 610 " + "000 000",
            "prueba@example.invalid",
            "0".repeat(12) + "X" + "A".repeat(9),
        )
        onlyOmissions(details.map { "event=SSL_ERROR_CANCELLED detail=$it" })
    }

    @Test
    fun credentialLabelsAreCaseIndependentAndOnlySyntheticValuesAreUsed() {
        val labels = listOf(
            "Authorization", "CoOKie", "API_KEY", "access_token", "client_secret", "PASSWORD", "pin", "sessionId",
        )
        val generated = List(8) { "demo" }.joinToString(".")
        val lines = labels.map { "event=NETWORK_ERROR $it=$generated" }
        onlyOmissions(lines + "event=NETWORK_ERROR detail=Bearer $generated")
    }

    @Test
    fun malformedHeadersMultipleEventsAndOrdinaryBrowsingAreNotReported() {
        onlyOmissions(
            listOf(
                "", "event=PAGE_STARTED", "event=PAGE_FINISHED", "event=NEW_CODE hidden=private",
                "message=event=NETWORK_ERROR", "event=NETWORK_ERROR_DETAIL", "event=NETWORK_ERROR#fragment",
                "event=NETWORK_ERROR event=BLANK_DOCUMENT", "event=NETWORK_ERROR\nsecond log",
                "event=NETWORK_ERROR host=texto\u202E", "event=NETWORK_ERROR host=ab\u0000cd",
            ),
        )
    }

    @Test
    fun incompletePiiReviewDoesNotFallBackToAnUnscannedRecord() {
        val repeated = ("0".repeat(8) + "T ").repeat(PiiShield.MAX_FINDINGS + 1)
        val record = "event=NETWORK_ERROR detail=$repeated"
        assertTrue(record.length <= SupportBundle.MAX_RECORD_UNITS)
        assertEquals(PiiReview.TooManyFindings, PiiShield.inspect(record))
        onlyOmissions(listOf(record))
    }

    @Test
    fun unrecognisedFreeTextPathsHashesAndMarkupHaveNoOutputChannel() {
        val line = "event=BLANK_DOCUMENT"
        val metadata = listOf(
            "host=site.invalid", "path_sha256_8=abcdefff", "detail=[privado](https://example.invalid/route)",
            "recurso=/private/archivo.pdf", "unknown=\"private-name\"",
        )
        val expected = SupportBundle.generate(records = listOf(line))
        for (field in metadata) {
            val candidate = SupportBundle.generate(records = listOf("$line $field"))
            assertEquals(expected.json, candidate.json)
            assertEquals(expected.markdown, candidate.markdown)
        }
    }

    @Test
    fun seededChangingValuesCannotAffectEitherFormatAndOmissionsAreCountedPerRecord() {
        val random = Random(49_202_612)
        val letters = "TRWAGMYFPDXBNJZSQVHLCKE"
        repeat(300) {
            val count = random.nextInt(1, 12)
            val kept = random.nextInt(1, 12)
            val privateRows = List(count) {
                val digits = random.nextInt(100_000_000)
                val id = digits.toString().padStart(8, '0') + letters[digits % letters.length]
                "event=BLANK_DOCUMENT detail=$id account=$id"
            }
            val ordinary = List(kept) {
                val name = buildString { repeat(40) { append("chkmqvwx".random(random)) } }
                "event=NETWORK_ERROR context=$name"
            }
            val report = SupportBundle.generate(records = (privateRows + ordinary).shuffled(random))
            val expected = """{"schemaVersion":1,"browserEvents":{"NETWORK_ERROR":$kept},"omittedRecords":$count}"""
            assertEquals(expected + "\n", report.json)
            assertEquals(
                "# Firma Mobile · Informe de soporte\n\n## Navegador\n\n" +
                    "- Error de red ($kept)\n- Registros omitidos: $count\n",
                report.markdown,
            )
        }
    }

    private fun onlyOmissions(lines: List<String>) {
        val report = SupportBundle.generate(records = lines)
        assertEquals("{\"schemaVersion\":1,\"browserEvents\":{},\"omittedRecords\":${lines.size}}\n", report.json)
        assertEquals(
            "# Firma Mobile · Informe de soporte\n\n## Navegador\n\n- Registros omitidos: ${lines.size}\n",
            report.markdown,
        )
    }
}
