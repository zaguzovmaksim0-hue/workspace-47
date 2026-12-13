package dev.junta.firmamobile.proofledger

import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** No outcome authenticates the source of a file, asserts delivery or validates its signature. */
internal sealed interface ProofCheck {
    /** Exact match to the supplied checkpoint, only as trustworthy as its independent custody. */
    class Match(val ledger: ProofLedger) : ProofCheck

    /** Links agree. A truncated or fully recomputed history could pass this check. */
    data object Unanchored : ProofCheck

    /** Fewer records than expected; not necessarily a prefix of the original. */
    data object Shorter : ProofCheck

    /** The expected prefix matches but additional records have no independent anchor. */
    data object ExtraEntries : ProofCheck

    data object HeadMismatch : ProofCheck
    data object Invalid : ProofCheck
    data object TooLarge : ProofCheck
}

/** Unsigned head. Use only a separately trusted copy, or authenticate it with [ProofCheckpointMac]. */
internal data class ProofCheckpoint(val count: Int, val headHash: String) {
    init {
        require(count in 0..ProofLedger.MAX_ENTRIES && headHash.isProofHash())
        require(count != 0 || headHash == EMPTY_HASH)
    }

    override fun toString(): String = "ProofCheckpoint(count=$count)"

    companion object {
        private val EMPTY_HASH = proofHash("empty")
        val EMPTY = ProofCheckpoint(0, EMPTY_HASH)
    }
}

/**
 * Detached HMAC-SHA256. Constructing this envelope from storage does not verify it.
 * Use a dedicated, random key per ledger; callers own the key bytes and their cleanup.
 * A shared-key MAC authenticates a head, not its age, the file's author or receipt by an authority.
 * Keep the latest trusted checkpoint separately to detect replay of an older valid snapshot and MAC.
 */
internal class ProofCheckpointMac(val checkpoint: ProofCheckpoint, tag: ByteArray) {
    init {
        require(tag.size == TAG_BYTES)
    }

    private val code = tag.copyOf()

    fun tagBytes(): ByteArray = code.copyOf()

    fun verifies(key: ByteArray): Boolean =
        key.size >= MIN_KEY_BYTES && MessageDigest.isEqual(compute(checkpoint, key), code)

    override fun toString(): String = "ProofCheckpointMac(count=${checkpoint.count})"

    companion object {
        private const val MIN_KEY_BYTES = 32
        private const val TAG_BYTES = 32
        private const val ALGORITHM = "HmacSHA256"
        private const val DOMAIN = "dev.junta.firmamobile.proofledger/v1/checkpoint\u0000"

        /** Sign the current head of an immutable ledger, never an externally supplied count/hash pair. */
        fun sign(ledger: ProofLedger, key: ByteArray): ProofCheckpointMac =
            ProofCheckpointMac(ledger.checkpoint, compute(ledger.checkpoint, key))

        private fun compute(head: ProofCheckpoint, key: ByteArray): ByteArray {
            require(key.size >= MIN_KEY_BYTES)
            val mac = Mac.getInstance(ALGORITHM)
            mac.init(SecretKeySpec(key, ALGORITHM))
            // Domain + NUL + canonical unsigned decimal count + NUL + 64 lowercase hex digits.
            val canonical = "$DOMAIN${head.count}\u0000${head.headHash}"
            return mac.doFinal(canonical.toByteArray(Charsets.US_ASCII))
        }
    }
}
