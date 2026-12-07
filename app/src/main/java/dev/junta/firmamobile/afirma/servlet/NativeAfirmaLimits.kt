package dev.junta.firmamobile.afirma.servlet

/**
 * End-to-end budgets for universal document signing. Profile adapters and
 * PRE protocol metadata keep narrower reviewed limits. Large Android external
 * intents remain separately capped because Binder is not a document channel.
 */
internal object NativeAfirmaLimits {
    private const val MIB = 1024 * 1024
    const val DOCUMENT_BYTES = 8 * MIB
    const val PDF_INPUT_BYTES = DOCUMENT_BYTES
    const val CADES_OUTPUT_BYTES = 10 * MIB
    const val XADES_OUTPUT_BYTES = 11 * MIB
    // Nested Base64 and the unchanged URI/retrieval carriers impose tighter
    // effective batch limits. Never retain more than one decoded item at a time.
    const val BATCH_ITEMS = 32
    const val BATCH_DOCUMENT_BYTES = 8 * MIB
    const val BATCH_DESCRIPTOR_BYTES = 12 * MIB
    const val DOCUMENT_BASE64_CHARS = (DOCUMENT_BYTES + 2) / 3 * 4
    const val BATCH_RESULT_BYTES = 11 * MIB + MIB / 2
    const val BATCH_SIGNATURE_CHARS = BATCH_RESULT_BYTES - 128 * 1024
    const val PHASE_METADATA_BYTES = 2 * MIB
    const val PHASE_FORM_METADATA_CHARS = 4 * MIB
    const val BATCH_BASE64_CHARS = (BATCH_DESCRIPTOR_BYTES + 2) / 3 * 4
    const val PHASE_FORM_CHARS = BATCH_BASE64_CHARS + PHASE_FORM_METADATA_CHARS
    const val PHASE_POST_WIRE_BYTES = 16 * MIB

    private const val BASE64_BITS = 6
    private const val BYTE_BITS = 8

    fun resultBytes(format: String): Int = when (format) {
        "pades" -> PDF_OUTPUT_BYTES
        "CAdES" -> CADES_OUTPUT_BYTES
        "XAdES" -> XADES_OUTPUT_BYTES
        else -> error("Unknown remote format")
    }

    fun batchItemBytes(reference: String): Long {
        require(reference.length in 1..DOCUMENT_BASE64_CHARS)
        // Count Base64 data sextets without decoding or allocating. Opaque
        // service references use the same encoded-length budget; never fetched here.
        val padding = when {
            reference.endsWith("==") -> 2
            reference.endsWith("=") -> 1
            else -> 0
        }
        return ((reference.length - padding).toLong() * BASE64_BITS / BYTE_BITS).also {
            require(it <= DOCUMENT_BYTES)
        }
    }

    fun acceptsPhaseForm(form: Map<String, String>): Boolean {
        val documents = form.filterKeys { it in setOf("doc", "json", "xml") }
        if (documents.size > 1) return false
        val document = documents.entries.singleOrNull()
        val limit = if (document?.key == "doc") DOCUMENT_BASE64_CHARS else BATCH_BASE64_CHARS
        return (document == null || document.value.length <= limit) &&
            (document?.key != "doc" || acceptsBatchReferences(listOf(document.value))) &&
            form.values.sumOf { it.length.toLong() } <= PHASE_FORM_CHARS &&
            form.filterKeys { it !in documents }.values.sumOf { it.length.toLong() } <= PHASE_FORM_METADATA_CHARS
    }

    fun acceptsBatchReferences(references: List<String>): Boolean = runCatching {
        references.size in 1..BATCH_ITEMS &&
            references.sumOf(::batchItemBytes) <= BATCH_DOCUMENT_BYTES
    }.getOrDefault(false)
    const val PDF_OUTPUT_BYTES = 10 * 1024 * 1024
    const val URI_CHARS = 16 * 1024 * 1024
    const val CONFIGURATION_BYTES = 12 * 1024 * 1024
    // Includes Base64, AES padding, DES framing and protocol envelope overhead.
    const val RETRIEVAL_WIRE_BYTES = 17 * 1024 * 1024
    const val RESULT_CHARS = 16 * 1024 * 1024
    const val RELAY_MESSAGE_BYTES = RETRIEVAL_WIRE_BYTES + 64 * 1024
}
