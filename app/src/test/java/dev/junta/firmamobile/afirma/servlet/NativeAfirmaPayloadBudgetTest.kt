package dev.junta.firmamobile.afirma.servlet

import java.util.Base64
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class NativeAfirmaPayloadBudgetTest {
    @Test fun singleDocumentBoundariesApplyToLocalAndTriphaseFormats() {
        for (size in listOf(512 * KIB, 600 * KIB, 2 * MIB, 8 * MIB, 8 * MIB + 1)) {
            val payload = ByteArray(size)
            "%PDF-".toByteArray().copyInto(payload)
            val data = Base64.getUrlEncoder().encodeToString(payload)
            try {
                for (format in listOf("PAdES", "CAdES", "XAdES")) {
                    for (remote in listOf(false, true)) {
                        val properties = mapOf(
                            "format" to format, "algorithm" to "SHA256withRSA",
                            "id" to "test", "stservlet" to "https://storage.example/put", "dat" to data,
                        ) + if (remote) mapOf("serverurl" to "https://service.example/sign") else emptyMap()
                        val parsed = AfirmaServletInvocationParser.parseRetrieved(
                            AfirmaServletOperation.SIGN, "https://portal.example", properties,
                        )
                        if (size <= NativeAfirmaLimits.DOCUMENT_BYTES) {
                            assertTrue("$format remote=$remote size=$size: $parsed",
                                parsed is AfirmaServletParseResult.Accepted)
                            (parsed as AfirmaServletParseResult.Accepted).invocation.use {
                                assertEquals(size, it.dataSize)
                            }
                        } else {
                            assertTrue(parsed is AfirmaServletParseResult.Invalid)
                        }
                    }
                }
            } finally { payload.fill(0) }
        }
    }

    @Test fun batchAggregateExactBoundaryAndItemCount() {
        val maximum = NativeAfirmaLimits.BATCH_DOCUMENT_BYTES
        val sizes = listOf(600 * KIB, 2 * MIB, maximum - 600 * KIB - 2 * MIB)
        val references = sizes.map(::reference)
        assertTrue(NativeAfirmaLimits.acceptsBatchReferences(references))
        assertNotNull(NativeBatchDescriptor.parse(descriptor(references), true))
        val overflow = references.dropLast(1) + reference(sizes.last() + 1)
        assertFalse(NativeAfirmaLimits.acceptsBatchReferences(overflow))
        assertNull(NativeBatchDescriptor.parse(descriptor(overflow), true))
        assertFalse(NativeAfirmaLimits.acceptsBatchReferences(List(33) { "YQ==" }))
        assertTrue(NativeAfirmaLimits.acceptsBatchReferences(List(32) { "YQ==" }))
    }

    @Test fun seededBase64AccountingMatchesDecodedSizeAndAggregate() {
        val random = Random(0xAFF1)
        repeat(64) {
            val sizes = List(random.nextInt(1, 33)) { random.nextInt(1, 32 * KIB) }
            val references = sizes.map { size ->
                val data = random.nextBytes(size)
                try {
                    Base64.getUrlEncoder().withoutPadding().encodeToString(data)
                } finally { data.fill(0) }
            }
            assertEquals(sizes.sum().toLong(), references.sumOf(NativeAfirmaLimits::batchItemBytes))
            assertTrue(NativeAfirmaLimits.acceptsBatchReferences(references))
        }
        for (delta in -2..2) {
            val size = NativeAfirmaLimits.DOCUMENT_BYTES + delta
            val data = reference(size)
            assertEquals(delta <= 0, NativeAfirmaLimits.acceptsBatchReferences(listOf(data)))
            if (delta <= 0) {
                val decoded = BoundedBase64.decode(data, NativeAfirmaLimits.DOCUMENT_BYTES)
                try { assertEquals(size, decoded.size) } finally { decoded.fill(0) }
            } else {
                assertThrows(IllegalArgumentException::class.java) {
                    BoundedBase64.decode(data, NativeAfirmaLimits.DOCUMENT_BYTES)
                }
            }
        }
    }

    @Test fun phaseFormsKeepMetadataAndDocumentBudgetsIndependent() {
        val maximum = reference(NativeAfirmaLimits.DOCUMENT_BYTES)
        assertTrue(NativeAfirmaLimits.acceptsPhaseForm(mapOf("doc" to maximum, "op" to "pre")))
        assertTrue(NativeAfirmaLimits.acceptsPhaseForm(mapOf("doc" to maximum, "op" to "post")))
        assertFalse(NativeAfirmaLimits.acceptsPhaseForm(mapOf("doc" to maximum + "AAAA")))
        assertFalse(NativeAfirmaLimits.acceptsPhaseForm(mapOf(
            "doc" to reference(NativeAfirmaLimits.DOCUMENT_BYTES + 1),
        )))
        assertFalse(NativeAfirmaLimits.acceptsPhaseForm(mapOf("doc" to maximum, "json" to "YQ==")))
        assertFalse(NativeAfirmaLimits.acceptsPhaseForm(mapOf(
            "session" to "A".repeat(NativeAfirmaLimits.PHASE_FORM_METADATA_CHARS + 1),
        )))
    }

    @Test fun externalIntentRemainsBelowDocumentCarrierBudget() {
        val data = reference(2 * MIB)
        val uri = "afirma://sign?id=test&format=CAdES&algorithm=SHA256withRSA" +
            "&stservlet=https%3A%2F%2Fstorage.example%2Fput&dat=$data"
        assertTrue(AfirmaServletInvocationParser.parseExternal(uri) is AfirmaServletParseResult.Invalid)
    }

    private fun descriptor(references: List<String>): ByteArray = NativeProtocolJson.encodeBatchDescriptor(mapOf(
        "algorithm" to "SHA256withRSA", "format" to "CAdES",
        "singlesigns" to references.mapIndexed { index, value ->
            mapOf("id" to "doc$index", "datareference" to value)
        },
    ))

    private fun reference(size: Int): String {
        // Canonical all-zero Base64 without allocating a separate document.
        val chars = (size + 2) / 3 * 4
        val padding = (3 - size % 3) % 3
        return "A".repeat(chars - padding) + "=".repeat(padding)
    }

    private companion object {
        const val KIB = 1024
        const val MIB = 1024 * KIB
    }
}
