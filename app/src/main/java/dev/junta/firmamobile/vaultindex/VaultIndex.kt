package dev.junta.firmamobile.vaultindex

import java.util.Collections
import java.util.UUID
import javax.crypto.SecretKey

internal class VaultAddition(val id: UUID, val index: VaultIndex)

internal class VaultRecord(val id: UUID, val tags: Set<VaultTag>)

/**
 * Immutable, offline index for metadata of an already encrypted vault. Supply a separate
 * high-entropy 256-bit HmacSHA256 key under app control, not a password or encryption key.
 * Keep the random ID to encrypted-record mapping in that vault. Run off the main thread.
 *
 * Only full blind tags and opaque references are indexed. Equality, co-occurrence, set
 * sizes, update and access patterns can still leak information. Key compromise or access
 * to a query oracle can expose low-entropy terms. This is neither encryption nor user
 * authentication; guard the key, index and caller-provided plaintext independently.
 */
internal class VaultIndex private constructor(
    val vaultId: UUID,
    private val binding: ByteArray,
    private val records: List<VaultRecord>,
) {
    val size: Int get() = records.size

    private val postings by lazy {
        val result = mutableMapOf<VaultTag, MutableSet<UUID>>()
        records.forEach { record ->
            record.tags.forEach { tag -> result.getOrPut(tag, ::linkedSetOf).add(record.id) }
        }
        result
    }

    fun add(key: SecretKey, metadata: String): VaultAddition {
        require(size < MAX_DOCUMENTS)
        val id = UUID.randomUUID()
        check(records.none { it.id == id })
        val record = VaultRecord(id, VaultTerms.index(tags(key), metadata))
        return VaultAddition(id, updated(records + record))
    }

    fun replace(key: SecretKey, id: UUID, metadata: String): VaultIndex {
        val tags = tags(key)
        require(records.any { it.id == id })
        val changed = VaultRecord(id, VaultTerms.index(tags, metadata))
        return updated(records.map { if (it.id == id) changed else it })
    }

    fun remove(key: SecretKey, id: UUID): VaultIndex {
        tags(key)
        val kept = records.filterNot { it.id == id }
        require(kept.size < size)
        return updated(kept)
    }

    /** Authenticate this blind snapshot. The application owns atomic storage, rollback protection and deletion. */
    fun encode(key: SecretKey): ByteArray = VaultSnapshot.encode(vaultId, records, tags(key))

    /** All normalized words must be present. Empty or punctuation-only input never lists the vault. */
    fun findWords(key: SecretKey, query: String): List<UUID> = lookup(VaultTerms.exact(tags(key), query))

    /**
     * Candidate IDs only: trigrams have no position and can come from different words.
     * One- and two-code-point terms require whole words. Decrypt only the candidates
     * and confirm each using [matchesFragments] before presenting a match.
     */
    fun fragmentCandidates(key: SecretKey, query: String): List<UUID> =
        lookup(VaultTerms.fragments(tags(key), query))

    private fun lookup(terms: Set<VaultTag>): List<UUID> {
        if (terms.isEmpty()) return emptyList()
        val lists = terms.map { postings[it].orEmpty() }.sortedBy { it.size }
        return Collections.unmodifiableList(lists.first().filter { id -> lists.all { id in it } })
    }

    private fun tags(key: SecretKey) = VaultTags(key, vaultId).also { it.checkBinding(binding) }

    private fun updated(next: List<VaultRecord>): VaultIndex {
        require(next.sumOf { it.tags.size } <= MAX_POSTINGS)
        return VaultIndex(vaultId, binding, next)
    }

    companion object {
        const val MAX_DOCUMENTS = 512
        const val MAX_POSTINGS = 32_768

        fun matchesFragments(metadata: String, query: String): Boolean = VaultTerms.confirms(metadata, query)

        /**
         * Obtain [expectedVaultId] independently from the unlocked vault. A valid older
         * snapshot can be replayed: bind its version to the application's protected state.
         */
        fun restore(key: SecretKey, expectedVaultId: UUID, encoded: ByteArray): VaultIndex {
            val tags = VaultTags(key, expectedVaultId)
            val records = VaultSnapshot.decode(expectedVaultId, encoded, tags)
            return VaultIndex(expectedVaultId, tags.binding(), records)
        }

        fun empty(key: SecretKey): VaultIndex {
            val id = UUID.randomUUID()
            return VaultIndex(id, VaultTags(key, id).binding(), emptyList())
        }
    }
}
