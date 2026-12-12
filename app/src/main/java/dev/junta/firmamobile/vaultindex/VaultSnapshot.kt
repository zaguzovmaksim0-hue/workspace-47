package dev.junta.firmamobile.vaultindex

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID

/**
 * Big-endian v1: version, vault UUID, count, then random document UUID + count + sorted
 * tags per record, followed by a MAC over the entire body. No term positions, original
 * spelling, document names, keys or query history. Record order preserves insertion order.
 */
internal object VaultSnapshot {
    private const val VERSION = 1
    private const val HEADER = 2 * Int.SIZE_BYTES + ID_SIZE
    private const val RECORD = ID_SIZE + Int.SIZE_BYTES
    private const val MIN_BYTES = HEADER + VaultTag.SIZE
    private const val MAX_BYTES =
        MIN_BYTES + VaultIndex.MAX_DOCUMENTS * RECORD + VaultIndex.MAX_POSTINGS * VaultTag.SIZE

    fun encode(id: UUID, records: List<VaultRecord>, tags: VaultTags): ByteArray {
        val length = HEADER + records.size * RECORD + records.sumOf { it.tags.size } * VaultTag.SIZE
        val data = ByteBuffer.allocate(length)
        data.putInt(VERSION).writeId(id).putInt(records.size)
        for (record in records) {
            data.writeId(record.id).putInt(record.tags.size)
            // Sorting avoids retaining the sequence of trigrams in the snapshot.
            record.tags.sorted().forEach { it.writeTo(data) }
        }
        val body = data.array()
        return body + tags.seal(body)
    }

    fun decode(id: UUID, encoded: ByteArray, tags: VaultTags): List<VaultRecord> {
        require(encoded.size in MIN_BYTES..MAX_BYTES)
        val split = encoded.size - VaultTag.SIZE
        val body = encoded.copyOf(split)
        val provided = encoded.copyOfRange(split, encoded.size)
        require(MessageDigest.isEqual(tags.seal(body), provided))
        val data = ByteBuffer.wrap(body)
        require(data.int == VERSION && data.readId() == id)
        val count = data.int
        require(count in 0..VaultIndex.MAX_DOCUMENTS)
        val seen = mutableSetOf<UUID>()
        var remaining = VaultIndex.MAX_POSTINGS
        val records = List(count) {
            require(data.remaining() >= RECORD)
            val handle = data.readId()
            require(seen.add(handle))
            val record = readRecord(data, handle, remaining)
            remaining -= record.tags.size
            record
        }
        require(!data.hasRemaining())
        return records
    }

    private fun readRecord(data: ByteBuffer, handle: UUID, remaining: Int): VaultRecord {
        val count = data.int
        require(count in 1..minOf(remaining, VaultTerms.METADATA_LIMIT))
        require(count * VaultTag.SIZE <= data.remaining())
        val entries = linkedSetOf<VaultTag>()
        var previous: VaultTag? = null
        repeat(count) {
            val tag = VaultTag(ByteArray(VaultTag.SIZE).also { data.get(it) })
            previous?.let { require(it < tag) }
            entries.add(tag)
            previous = tag
        }
        return VaultRecord(handle, entries)
    }

    private fun ByteBuffer.readId(): UUID = UUID(long, long).also {
        require(it.version() == RANDOM_VERSION && it.variant() == RFC_VARIANT)
    }

    private const val RANDOM_VERSION = 4
    private const val RFC_VARIANT = 2
}
