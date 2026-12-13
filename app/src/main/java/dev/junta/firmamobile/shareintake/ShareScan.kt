package dev.junta.firmamobile.shareintake

import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

internal class ReadBudget(itemBytes: Int, batchBytes: Int, val reported: Long?) {
    private val overflow = if (itemBytes <= batchBytes) ShareIssue.ITEM_LIMIT else ShareIssue.BATCH_LIMIT
    val limit = minOf(itemBytes, batchBytes)

    init {
        checkIntake(limit > 0, overflow)
        if (reported != null) {
            checkIntake(reported >= 0, ShareIssue.SIZE_CHANGED)
            checkIntake(reported <= limit, overflow)
        }
    }

    fun verify(size: Int) {
        checkIntake(size <= limit, overflow)
        checkIntake(size > 0, ShareIssue.EMPTY)
        checkIntake(reported == null || size.toLong() == reported, ShareIssue.SIZE_CHANGED)
    }
}

internal class DocumentScan(val kind: ShareKind, val size: Int, private val fingerprint: ByteArray) {
    fun matches(bytes: ByteArray): Boolean =
        MessageDigest.isEqual(fingerprint, MessageDigest.getInstance("SHA-256").digest(bytes))
}

internal class SharedDocument(
    private val uri: String,
    val name: String,
    private val scan: DocumentScan,
) {
    val size: Int get() = scan.size
    val kind: ShareKind get() = scan.kind

    /**
     * Only after confirmation, on an I/O worker. A mutable provider must not be able to swap
     * the document between review and use. Never pass the URI on to a viewer or signing flow.
     * The caller owns the returned snapshot. A null response requires a new selection.
     */
    fun readConfirmed(resolver: ShareResolver): ByteArray? = try {
        val snapshot = ByteArray(size)
        var accepted = false
        try {
            val budget = ReadBudget(size, size, size.toLong())
            readBounded(uri, resolver, budget) { bytes, count, offset ->
                bytes.copyInto(snapshot, offset, 0, count)
            }
            accepted = scan.matches(snapshot)
            snapshot.takeIf { accepted }
        } finally {
            if (!accepted) snapshot.fill(0)
        }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}

private const val WINDOW = 128
private const val SCRATCH_BYTES = 32 * 1024
private const val BYTE_MASK = 255

internal fun scanDocument(uri: String, resolver: ShareResolver, budget: ReadBudget): DocumentScan {
    val prefix = ByteArray(WINDOW)
    val suffix = ByteArray(WINDOW)
    val hash = MessageDigest.getInstance("SHA-256")
    return try {
        val size = readBounded(uri, resolver, budget) { bytes, count, offset ->
            hash.update(bytes, 0, count)
            if (offset < WINDOW) bytes.copyInto(prefix, offset, 0, minOf(count, WINDOW - offset))
            val keep = minOf(WINDOW, count)
            suffix.copyInto(suffix, 0, keep, WINDOW)
            bytes.copyInto(suffix, WINDOW - keep, count - keep, count)
        }
        DocumentScan(sniffFormat(prefix, suffix, size), size, hash.digest())
    } finally {
        prefix.fill(0)
        suffix.fill(0)
    }
}

/** Measure actual bytes even without metadata. One extra byte distinguishes exact size from overflow. */
private fun readBounded(
    uri: String,
    resolver: ShareResolver,
    budget: ReadBudget,
    consume: (ByteArray, Int, Int) -> Unit,
): Int = withGrant(uri, resolver).use { input ->
    val scratch = ByteArray(minOf(budget.limit + 1, SCRATCH_BYTES))
    try {
        input.measure(scratch, budget, consume)
    } finally {
        scratch.fill(0)
    }
}

private fun InputStream.measure(
    scratch: ByteArray,
    budget: ReadBudget,
    consume: (ByteArray, Int, Int) -> Unit,
): Int {
    var total = 0
    val ceiling = budget.reported?.toInt() ?: budget.limit
    while (total <= ceiling) {
        val count = readProgress(scratch, minOf(scratch.size, ceiling + 1 - total))
        if (count == -1) break
        if (total + count > ceiling) budget.verify(total + count)
        consume(scratch, count, total)
        total += count
    }
    budget.verify(total)
    return total
}

private fun withGrant(uri: String, resolver: ShareResolver): InputStream {
    checkIntake(resolver.hasReadGrant(uri), ShareIssue.READ_DENIED)
    return resolver.open(uri) ?: throw IntakeException(ShareIssue.UNREADABLE)
}

private fun InputStream.readProgress(buffer: ByteArray, length: Int): Int {
    val count = read(buffer, 0, length)
    checkIntake(count in -1..length, ShareIssue.UNREADABLE)
    if (count != 0) return count
    val byte = read()
    checkIntake(byte in -1..BYTE_MASK, ShareIssue.UNREADABLE)
    if (byte >= 0) buffer[0] = byte.toByte()
    return if (byte < 0) -1 else 1
}
