package dev.junta.firmamobile.piishield

import java.io.IOException
import java.io.Reader
import java.nio.CharBuffer
import java.util.Collections

enum class PiiKind { DNI, NIE, IBAN, PHONE, EMAIL }

/** Half-open UTF-16 offsets into the exact input, suitable for Compose text annotations. */
data class PiiFinding(val kind: PiiKind, val start: Int, val endExclusive: Int)

sealed interface PiiReview {
    /**
     * Only recognized spans are masked; surrounding prose may still be personal. For display, not logs
     * or automatic sending. No findings means no match in this profile, not proof of anonymity.
     */
    class Complete internal constructor(
        val maskedPreview: String,
        findings: List<PiiFinding>,
    ) : PiiReview {
        val findings: List<PiiFinding> = Collections.unmodifiableList(ArrayList(findings))

        override fun toString() = "PiiReview.Complete(count=${findings.size})"
    }

    data object Cancelled : PiiReview
    data object Unreadable : PiiReview
    data object TooLong : PiiReview
    data object TooManyFindings : PiiReview
}

/** Bounded review of one outgoing message. No transmission, logging or retention between calls. */
object PiiShield {
    const val MAX_UNITS = 65_536
    const val MAX_FINDINGS = 512
    // Numeric local parts can also match an identity or phone pattern before the mailbox is complete.
    internal const val MAX_CANDIDATES = MAX_FINDINGS * 2
    private const val CHUNK = 2_048

    fun inspect(text: String, cancelled: () -> Boolean = { false }): PiiReview =
        if (text.length > MAX_UNITS) PiiReview.TooLong else review(text, cancelled)

    /**
     * Caller owns the reader. Up to MAX_UNITS + 1 UTF-16 units are read, including one EOF probe.
     * No fragment is exposed before EOF. Cancellation is cooperative between bounded reads and scan steps;
     * blocking input must be read off the UI thread and interrupted by the caller if needed.
     */
    fun inspect(reader: Reader, cancelled: () -> Boolean = { false }): PiiReview {
        val buffer = CharArray(MAX_UNITS + 1)
        return try {
            readMessage(reader, buffer, cancelled)
        } catch (_: IOException) {
            PiiReview.Unreadable
        } catch (_: SecurityException) {
            PiiReview.Unreadable
        } finally {
            buffer.fill('\u0000')
        }
    }

    private fun readMessage(reader: Reader, buffer: CharArray, cancelled: () -> Boolean): PiiReview {
        var size = 0
        var result: PiiReview? = null
        while (result == null && size < buffer.size) {
            if (cancelled()) return PiiReview.Cancelled
            val requested = minOf(CHUNK, buffer.size - size)
            when (val count = reader.read(buffer, size, requested)) {
                -1 -> result = review(CharBuffer.wrap(buffer, 0, size), cancelled)
                in 1..requested -> size += count
                else -> result = PiiReview.Unreadable
            }
        }
        return result ?: PiiReview.TooLong
    }

    private fun review(text: CharSequence, cancelled: () -> Boolean): PiiReview {
        if (cancelled()) return PiiReview.Cancelled
        // Only length-preserving folds: the user sees the original text outside each span.
        val scratch = CharArray(text.length) { text[it].scanChar() }
        return try {
            val matches = PiiScanner(CharBuffer.wrap(scratch)).collect(cancelled)
            when {
                matches == null || cancelled() -> PiiReview.Cancelled
                matches.size > MAX_CANDIDATES -> PiiReview.TooManyFindings
                else -> preview(text, scratch, matches)
            }
        } finally {
            scratch.fill('\u0000')
        }
    }

    private fun preview(source: CharSequence, scratch: CharArray, hits: List<PiiFinding>): PiiReview {
        for (index in scratch.indices) scratch[index] = source[index]
        // A numeric mailbox is one address. Preserve partially overlapping findings and mask their union.
        var covered = 0
        val ordered = hits.sortedWith(compareBy<PiiFinding> { it.start }.thenByDescending { it.endExclusive })
        val findings = ordered.filter {
            val extends = it.endExclusive > covered
            if (extends) {
                scratch.fill('•', it.start, it.endExclusive)
                covered = it.endExclusive
            }
            extends
        }
        return if (findings.size > MAX_FINDINGS) PiiReview.TooManyFindings
        else PiiReview.Complete(String(scratch), findings)
    }
}
