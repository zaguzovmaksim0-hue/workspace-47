package dev.junta.firmamobile.afirma.servlet

import java.security.MessageDigest
import dev.junta.firmamobile.signing.SigningAlgorithm
import java.util.Collections

internal data class NativeCounterSignScope(val target: NativeCounterSignTarget, val targetCount: Int? = null) {
    init { require(target != NativeCounterSignTarget.SIGNERS && (targetCount == null || targetCount > 0)) }
}

/** Display-only snapshot of this prepared request. Never retains references or document bytes. */
internal class NativeBatchConsentReview private constructor(val documents: List<Document>) {
    class Document internal constructor(val identifier: String, val evidence: Evidence?, val operation: String,
        val counterSignScope: NativeCounterSignScope? = null)
    class Evidence internal constructor(val bytes: Int, val sha256: String)

    companion object {
        private const val MAX_DOCUMENTS = NativeAfirmaLimits.BATCH_ITEMS
        private const val MAX_IDENTIFIER_CODE_POINTS = 120
        private const val MAX_DOCUMENT_BYTES = NativeAfirmaLimits.DOCUMENT_BYTES

        fun from(batch: NativeBatchDescriptor, localBatch: Boolean): NativeBatchConsentReview {
            require(batch.items.size in 1..MAX_DOCUMENTS)
            val labels = NativeBatchDisplayText.uniqueDocumentLabels(
                batch.items.map { it.id }, MAX_IDENTIFIER_CODE_POINTS,
            )
            val documents = batch.items.mapIndexed { index, item ->
                Document(labels[index],
                    evidence(item, localBatch), item.operation,
                    counterSignScope(item, batch.algorithm, localBatch))
            }
            return NativeBatchConsentReview(Collections.unmodifiableList(documents))
        }

        fun counterSignScope(item: NativeBatchItem, algorithm: SigningAlgorithm,
            localBatch: Boolean): NativeCounterSignScope? {
            if (item.operation != "countersign") return null
            val target = requireNotNull(NativeCounterSignTarget.supported(
                item.extraProperties[NativeCounterSignTarget.PROPERTY]))
            val count = if (localBatch) localCounterCount(item, algorithm, target) else null
            return NativeCounterSignScope(target, count)
        }

        private fun localCounterCount(item: NativeBatchItem, algorithm: SigningAlgorithm,
            target: NativeCounterSignTarget): Int? = runCatching {
            require(item.format.equals("CAdES", true))
            val properties = item.extraProperties - NativeCounterSignTarget.PROPERTY
            val options = AfirmaServletInvocationParser.cadesOptions(properties, false, algorithm)
            val bytes = AfirmaServletInvocationParser.strictBase64(item.dataReference, MAX_DOCUMENT_BYTES)
            try {
                NativeCadesCounterSignEngine().preflight(bytes, algorithm,
                    NativeCounterSignOptions(target, options.detached.takeIf { "mode" in properties }, options.policy))
            } finally { bytes.fill(0) }
        }.getOrNull()

        private fun evidence(item: NativeBatchItem, localBatch: Boolean): Evidence? {
            // A service reference, provided digest or existing signature is not original content.
            // Do not resolve references, hash descriptors/PRE, or guess from the byte count.
            if (!localBatch || item.operation != "sign" ||
                item.extraProperties.containsKey(NativePrecalculatedHash.PROPERTY)
            ) return null
            val bytes = runCatching {
                AfirmaServletInvocationParser.strictBase64(item.dataReference, MAX_DOCUMENT_BYTES)
            }.getOrNull()?.takeIf { it.isNotEmpty() }
            return bytes?.let { content ->
                try {
                    Evidence(content.size, MessageDigest.getInstance("SHA-256").digest(content)
                        .joinToString("") { "%02x".format(it) })
                } finally {
                    content.fill(0)
                }
            }
        }
    }
}
