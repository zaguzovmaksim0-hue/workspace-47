package dev.junta.firmamobile.proofledger

import java.io.IOException
import java.io.InputStream
import java.util.Collections

/**
 * Immutable local snapshot. Append on a worker thread and keep the returned version; concurrent
 * writers must serialize or compare their previous checkpoint before replacing the authoritative head.
 * Time is caller-observed Unix milliseconds, not a trusted timestamp. Sequence defines order.
 */
internal class ProofLedger private constructor(records: List<ProofEntry>) {
    val entries: List<ProofEntry> = Collections.unmodifiableList(records)
    val checkpoint: ProofCheckpoint = entries.lastOrNull()?.let { ProofCheckpoint(entries.size, it.hash) }
        ?: ProofCheckpoint.EMPTY

    /** Owns and closes file on all paths. A read or close failure does not publish a new head. */
    @Throws(IOException::class)
    fun append(kind: ProofKind, observedAtMillis: Long, file: InputStream): ProofLedger {
        val content = file.use {
            check(entries.size < MAX_ENTRIES)
            require(observedAtMillis in 0..ProofEntry.LAST_MILLIS)
            ProofContent.read(it)
        }
        return ProofLedger(entries + ProofEntry(kind, observedAtMillis, content, checkpoint))
    }

    /** UTF-8 NDJSON, one LF per record, no BOM. Treat hashes as sensitive, not as anonymized data. */
    fun toUtf8(): ByteArray = buildString {
        entries.forEach { append(it.canonicalLine()).append('\n') }
    }.toByteArray(Charsets.UTF_8)

    private fun compare(expected: ProofCheckpoint?): ProofCheck = when {
        expected == null -> ProofCheck.Unanchored
        entries.size < expected.count -> ProofCheck.Shorter
        expected.count > 0 && entries[expected.count - 1].hash != expected.headHash -> ProofCheck.HeadMismatch
        entries.size > expected.count -> ProofCheck.ExtraEntries
        else -> ProofCheck.Match(this)
    }

    companion object {
        const val MAX_ENTRIES = 4_096
        const val MAX_SNAPSHOT_BYTES = MAX_ENTRIES * ProofWire.MAX_LINE_CHARS

        fun empty(): ProofLedger = ProofLedger(emptyList())

        /**
         * Require a valid detached MAC before checking the snapshot. Never downgrade to unsigned verification.
         * A valid MAC on an older checkpoint does not prove freshness: retain the latest anchor independently.
         */
        fun verifyAuthenticated(snapshot: ByteArray, expected: ProofCheckpointMac?, key: ByteArray): ProofCheck {
            if (expected == null || !expected.verifies(key)) return ProofCheck.Invalid
            return verify(snapshot, expected.checkpoint)
        }

        /**
         * Check links on a worker thread. This method does not authenticate [expected]; supply it only
         * from independently trusted storage, not from the same untrusted source as the snapshot.
         */
        fun verify(snapshot: ByteArray, expected: ProofCheckpoint? = null): ProofCheck {
            if (snapshot.size > MAX_SNAPSHOT_BYTES) return ProofCheck.TooLarge
            // Malformed UTF-8 decodes to U+FFFD, which is not in the closed v1 alphabet.
            val text = snapshot.decodeToString()
            return if (text.count { it == '\n' } > MAX_ENTRIES) {
                ProofCheck.TooLarge
            } else {
                ProofWire.read(text)?.let { ProofLedger(it).compare(expected) } ?: ProofCheck.Invalid
            }
        }
    }
}

/**
 * Read only the closed v1 wire profile emitted by ProofLedger. Reconstruct all links, sequence
 * numbers and hashes, including the first link, rather than accepting them from the input.
 * Exact canonical comparison also rejects equivalent JSON with different spelling or ordering.
 */
private object ProofWire {
    const val MAX_LINE_CHARS = 384

    private val pattern = Regex(
        """\{"entry":\{"action":"(presentación|justificante)","bytes":([0-9]{1,8}),""" +
            """"fileHash":"([a-f0-9]{64})","prevHash":"[a-f0-9]{64}","sequence":[0-9]{1,4},""" +
            """"timeMs":([0-9]{1,15}),"v":1\},"hash":"[a-f0-9]{64}"\}"""
    )

    fun read(text: String): List<ProofEntry>? {
        val records = ArrayList<ProofEntry>()
        var previous = ProofCheckpoint.EMPTY
        var start = 0
        while (start < text.length) {
            val end = text.indexOf('\n', start)
            val line = if (end - start in 1..MAX_LINE_CHARS) text.substring(start, end) else ""
            val record = parse(line, previous) ?: return null
            records.add(record)
            previous = ProofCheckpoint(record.sequence, record.hash)
            start = end + 1
        }
        return records
    }

    private fun parse(line: String, previous: ProofCheckpoint): ProofEntry? {
        val match = pattern.matchEntire(line) ?: return null
        val (action, size, hash) = match.destructured
        val kind = ProofKind.entries.single { it.wire == action }
        val byteCount = size.toInt()
        val time = match.groupValues.last().toLong()
        return if (byteCount in 1..ProofContent.MAX_FILE_BYTES && time in 0..ProofEntry.LAST_MILLIS) {
            ProofEntry(kind, time, ProofContent(byteCount, hash), previous).takeIf { it.canonicalLine() == line }
        } else {
            null
        }
    }
}
