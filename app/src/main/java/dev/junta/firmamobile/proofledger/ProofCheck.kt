package dev.junta.firmamobile.proofledger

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

/** Store separately in trusted storage for the intended ledger, never inside its snapshot. */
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
