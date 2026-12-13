package dev.junta.firmamobile.ui.documents

import android.content.Context
import android.net.Uri
import dev.junta.firmamobile.certificate.BoundedClearingAccumulator
import dev.junta.firmamobile.signing.share.allowedSource
import dev.junta.firmamobile.ui.localSigningMetadata
import dev.junta.firmamobile.ui.openEmptyLocalSigningOutput
import java.io.Closeable
import java.io.InputStream
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal const val FILE_LIMIT = 12_000_000
private const val BATCH_LIMIT = 24_000_000

/** These snapshots never enter a Bundle, the journal or a log. A selection is all-or-nothing. */
internal class DocumentFile(val uri: Uri, val name: String, val bytes: ByteArray) : Closeable {
    override fun close() = bytes.fill(0)
}

internal class DocumentArtifact(val name: String, val mime: String, val bytes: ByteArray) : Closeable {
    override fun close() = bytes.fill(0)
}

internal class ToolReport(
    val summary: String,
    val output: DocumentArtifact? = null,
    val acknowledgements: JointReview? = null,
) : Closeable {
    override fun close() {
        output?.close()
    }
}

internal suspend fun selectFiles(
    context: Context,
    uris: List<Uri>,
    slots: IntRange,
    namesOnly: Boolean = false,
): List<DocumentFile> {
    require(uris.size in slots && uris.distinct().size == uris.size)
    val selected = mutableListOf<DocumentFile>()
    var remaining = BATCH_LIMIT
    var accepted = false
    try {
        for (uri in uris) {
            require(allowedSource(uri, context.packageName))
            val metadata = localSigningMetadata(context, uri, "documento")
            if (namesOnly) {
                selected += DocumentFile(uri, metadata.name, ByteArray(0))
                continue
            }
            val maximum = minOf(remaining, FILE_LIMIT)
            require(maximum > 0)
            require(metadata.size == null || metadata.size in 1..maximum.toLong())
            val source = checkNotNull(context.contentResolver.openInputStream(uri))
            val bytes = readBounded(source, maximum)
            selected += DocumentFile(uri, metadata.name, bytes)
            require(metadata.size == null || metadata.size == bytes.size.toLong())
            remaining -= bytes.size
        }
        accepted = true
        return selected
    } finally {
        if (!accepted) selected.forEach(DocumentFile::close)
    }
}

internal suspend fun readBounded(input: InputStream, maximum: Int): ByteArray {
    val accumulator = BoundedClearingAccumulator(maximum)
    val scratch = ByteArray(DEFAULT_BUFFER_SIZE)
    return try {
        input.use { copyBounded(it, maximum, accumulator, scratch) }
        accumulator.toByteArray()
    } finally {
        accumulator.clear()
        scratch.fill(0)
    }
}

/** No truncation, including aliases. Never delete an external destination on ambiguous failure. */
internal suspend fun DocumentArtifact.export(
    context: Context,
    destination: Uri,
    sources: Collection<Uri>,
    authorize: () -> Unit = {},
) {
    require(allowedSource(destination, context.packageName) && destination !in sources)
    currentCoroutineContext().ensureActive()
    authorize()
    openEmptyLocalSigningOutput(context, destination, sources.firstOrNull() ?: Uri.EMPTY).stream.use {
        currentCoroutineContext().ensureActive()
        authorize()
        it.write(bytes)
        it.flush()
    }
    val readback = readBounded(checkNotNull(context.contentResolver.openInputStream(destination)), bytes.size)
    try {
        check(MessageDigest.isEqual(readback, bytes))
        authorize()
    } finally {
        readback.fill(0)
    }
}

private suspend fun copyBounded(
    input: InputStream,
    maximum: Int,
    accumulator: BoundedClearingAccumulator,
    scratch: ByteArray,
) {
    var remaining = maximum
    while (true) {
        currentCoroutineContext().ensureActive()
        val count = input.read(scratch, 0, minOf(remaining + 1, scratch.size))
        if (count < 0) break
        require(count in 1..remaining)
        accumulator.write(scratch, 0, count)
        remaining -= count
    }
    require(remaining < maximum)
}
