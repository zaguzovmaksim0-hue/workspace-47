package dev.junta.firmamobile.afirma.servlet

import java.net.URLEncoder
import java.util.Base64
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class NativeCounterSignTargetTest {
    @Test fun omissionAndCaseVariantsUseTheOfficialScope() {
        for (format in listOf("CAdEStri", "PAdEStri", "XAdEStri")) {
            for ((input, expected) in listOf(null to "leafs", "LeAfS" to "leafs", "TREE" to "tree")) {
                val parsed = single(format, input) as AfirmaServletParseResult.Accepted
                parsed.invocation.use {
                    assertEquals(AfirmaServletOperation.COUNTERSIGN, it.operation)
                    assertEquals(expected, it.remoteOptions!!.properties["target"])
                }
                assertNotNull(NativeBatchDescriptor.parse(batch(input, format, true), true))
                assertNotNull(NativeBatchDescriptor.parse(batch(input, format, false), false))
            }
        }
    }

    @Test fun seededScopeValuesAreEitherRecognizedExactlyOrRejectedBeforeConsent() {
        val random = Random(0x15CA)
        val targets = listOf("leafs", "tree", "signers")
        repeat(480) { index ->
            val base = targets.random(random)
            val variant = base.map { if (random.nextBoolean()) it.uppercaseChar() else it }.joinToString("")
            val valid = index % 2 == 0 && base != "signers"
            val input = if (index % 2 == 0) variant else variant + random.nextInt(10_000)
            val format = listOf("CAdEStri", "PAdEStri", "XAdEStri").random(random)
            val parsed = single(format, input)
            if (valid) {
                (parsed as AfirmaServletParseResult.Accepted).invocation.use {
                    assertEquals(base, it.remoteOptions!!.properties["target"])
                }
            } else {
                assertEquals(AfirmaServletParseResult.Unsupported("countersign_target_not_supported"), parsed)
            }
            for (json in listOf(true, false)) {
                val descriptor = NativeBatchDescriptor.parse(batch(input, format, json), json)
                assertEquals("case $index, json=$json", valid, descriptor != null)
                if (descriptor != null) assertEquals(input, descriptor.items.single().extraProperties["target"])
            }
        }
    }

    @Test fun blankPluralAndWhitespaceVariantsNeverFallBackToTheDefault() {
        for (value in listOf("", "leaves", "nodes", "all", "tree ", "signer", "signers", "SIGNERS")) {
            assertEquals(AfirmaServletParseResult.Unsupported("countersign_target_not_supported"), single("CAdEStri", value))
            for (json in listOf(true, false)) assertNull(NativeBatchDescriptor.parse(batch(value, "CAdES", json), json))
        }
    }

    private fun single(format: String, target: String?): AfirmaServletParseResult {
        val fields = linkedMapOf("id" to "Target123", "stservlet" to "https://storage.example/put",
            "format" to format, "algorithm" to "SHA256withRSA", "dat" to "YWJj",
            "serverurl" to "https://service.example/tri")
        target?.let { fields["properties"] = b64("target=$it") }
        val query = fields.entries.joinToString("&") { (k, v) -> "$k=" + URLEncoder.encode(v, "UTF-8") }
        return AfirmaServletInvocationParser.parse("afirma://countersign?$query", "https://source.example/page")
    }

    private fun batch(target: String?, format: String, json: Boolean): ByteArray {
        val extra = target?.let { b64("target=$it") }
        return if (json) {
            val root = linkedMapOf<String, Any?>("algorithm" to "SHA256withRSA", "format" to format,
                "suboperation" to "COUNTERSIGN", "singlesigns" to listOf(mapOf("id" to "one", "datareference" to "YWJj")))
            extra?.let { root["extraparams"] = it }
            NativeProtocolJson.encode(root)
        } else {
            ("<signbatch algorithm='SHA256withRSA'><singlesign id='one'><datasource>YWJj</datasource>" +
                "<format>$format</format><suboperation>COUNTERSIGN</suboperation>" +
                (extra?.let { "<extraparams>$it</extraparams>" } ?: "") + "</singlesign></signbatch>").toByteArray()
        }
    }

    private fun b64(value: String) = Base64.getUrlEncoder().encodeToString(value.toByteArray())
}
