package dev.junta.firmamobile.security

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.time.Instant

internal class QaDiagnosticFileSink(
    private val file: File,
    private val maxBytes: Int = DEFAULT_MAX_BYTES,
    private val replaceFile: (File, File) -> Boolean = { source, target -> source.renameTo(target) },
) : SanitizedLogSink {
    private var needsErase = true

    init {
        require(maxBytes in MIN_MAX_BYTES..MAX_MAX_BYTES)
        tryErase()
    }

    @Synchronized
    override fun emit(record: String) {
        val incoming = record.length + 1
        if (!isSafeRecord(record) || incoming > maxBytes || !tryErase()) return
        if (file.length() > maxBytes - incoming) {
            runCatching {
                val tail = boundedTail(minOf(maxBytes / 2, maxBytes - incoming))
                rotateAtomically(tail, record)
            }
        } else {
            runCatching {
                FileOutputStream(file, true).use { out ->
                    out.write(record.toByteArray(StandardCharsets.US_ASCII))
                    out.write(NEWLINE)
                }
            }.onFailure { needsErase = true }
        }
    }

    private fun rotateAtomically(tail: String, record: String) {
        val temp = File(file.parentFile, "${file.name}.tmp")
        var replaced = false
        try {
            FileOutputStream(temp).use { out ->
                tail.lineSequence().filter(::isSafeRecord).forEach { line ->
                    out.write(line.toByteArray(StandardCharsets.US_ASCII))
                    out.write(NEWLINE)
                }
                out.write(record.toByteArray(StandardCharsets.US_ASCII))
                out.write(NEWLINE)
                out.flush()
                out.fd.sync()
            }
            replaced = replaceFile(temp, file)
            if (!replaced) throw IOException("Failed to replace diagnostic log")
        } finally {
            if (!replaced) temp.delete()
        }
    }

    // Read a bounded suffix, not the whole file even if a stale journal is unexpectedly large.
    // Discard both the possibly partial first line and any unterminated final line.
    private fun boundedTail(limit: Int): String = RandomAccessFile(file, "r").use { input ->
        val size = input.length()
        val bytes = ByteArray(minOf(limit.toLong(), size).toInt())
        val offset = size - bytes.size
        input.seek(offset)
        input.readFully(bytes)
        val text = bytes.toString(StandardCharsets.US_ASCII)
        val complete = if (offset > 0) text.substringAfter('\n', "") else text
        complete.substringBeforeLast('\n', "")
    }

    @Synchronized
    override fun clear() {
        needsErase = true
        tryErase()
    }

    // An I/O error cannot crash the browser or turn an unsuccessful clear into an append to stale data.
    private fun tryErase(): Boolean {
        if (needsErase) {
            needsErase = runCatching {
                file.parentFile?.mkdirs()
                file.outputStream().use { }
            }.isFailure
        }
        return !needsErase
    }

    private fun isSafeRecord(record: String): Boolean {
        if (record.length !in 1..MAX_RECORD_BYTES || record.any { it.code !in ASCII_SPACE..ASCII_TILDE }) return false
        val fields = record.split(' ', limit = MAX_FIELDS + 1)
        val firstKey = fields.first().substringBefore('=')
        if (fields.size > MAX_FIELDS || firstKey !in HEADER_FIELDS) return false
        val seen = mutableMapOf<String, String>()
        val valid = fields.all { field ->
            val key = field.substringBefore('=')
            val value = field.substringAfter('=', "")
            seen.put(key, value) == null && value.isNotEmpty() && validField(key, value)
        }
        return valid && "event" in seen && hasPublishedPathMetadata(seen)
    }

    private fun hasPublishedPathMetadata(fields: Map<String, String>): Boolean {
        val length = fields["path_length"]?.toIntOrNull()
        val fingerprint = fields["path_sha256_8"]
        return when {
            fingerprint == null -> length == null
            fingerprint == "omitted" -> length == 0
            length == null -> false
            else -> DiagnosticFields.isPublishedRoute(fields["host"], length, fingerprint)
        }
    }

    private fun validField(key: String, value: String): Boolean = when (key) {
        "timestamp" -> runCatching { Instant.parse(value).toString() == value }.getOrDefault(false)
        "event" -> value in ALLOWED_EVENTS
        "host", "origin" -> DiagnosticFields.host(value) == value
        "main_frame" -> value == "true" || value == "false"
        "path_length" -> value.canonicalNumber(MAX_PATH_LENGTH)
        "path_sha256_8" -> value == "omitted" || HASH.matches(value)
        // Optional QA sequence marker, not a free-form string.
        "marker" -> value.canonicalNumber(MAX_MARKER)
        in TOKEN_FIELDS -> DiagnosticFields.token(key, value) == value
        else -> false
    }

    private fun String.canonicalNumber(max: Int): Boolean =
        toIntOrNull()?.let { it in 0..max && it.toString() == this } == true

    companion object {
        const val FILE_NAME = "qa-navigation.log"
        const val MAX_RECORD_BYTES = 4_096
        const val DEFAULT_MAX_BYTES = 65_536
        private const val MIN_MAX_BYTES = 128
        private const val MAX_MAX_BYTES = 1_048_576
        private const val MAX_PATH_LENGTH = 1_048_576
        private const val MAX_MARKER = 255
        private const val MAX_FIELDS = 12
        private const val ASCII_SPACE = 0x20
        private const val ASCII_TILDE = 0x7e
        private const val NEWLINE = 10
        private val HEADER_FIELDS = setOf("timestamp", "event")
        private val HASH = Regex("[0-9a-f]{8}")
        private val TOKEN_FIELDS = setOf("stage", "method", "scheme", "reason", "algorithm", "format", "error")
        private val ALLOWED_EVENTS = setOf(
            DiagnosticEventCode.EXTERNAL_NAVIGATION.name,
            DiagnosticEventCode.PLAY_STORE_FALLBACK_INTERCEPTED.name,
            DiagnosticEventCode.NAVIGATION_BLOCKED.name,
            DiagnosticEventCode.WEB_MESSAGE_REJECTED.name,
            DiagnosticEventCode.WEB_MESSAGE_FEATURE_UNAVAILABLE.name,
            DiagnosticEventCode.DOCUMENT_START_SCRIPT_UNAVAILABLE.name,
            DiagnosticEventCode.SSL_ERROR_CANCELLED.name,
            DiagnosticEventCode.SAFE_BROWSING_BLOCKED.name,
            DiagnosticEventCode.NETWORK_ERROR.name,
            DiagnosticEventCode.BLANK_DOCUMENT.name,
            DiagnosticEventCode.MINIAPPLET_BRIDGE.name,
            DiagnosticEventCode.NAVIGATION_ALLOWED.name,
            DiagnosticEventCode.NETWORK_REQUEST.name,
            DiagnosticEventCode.PAGE_STARTED.name,
            DiagnosticEventCode.PAGE_FINISHED.name,
            DiagnosticEventCode.PORTAL_CALLBACK.name,
        )
    }
}
