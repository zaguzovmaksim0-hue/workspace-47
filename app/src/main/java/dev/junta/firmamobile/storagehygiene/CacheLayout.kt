package dev.junta.firmamobile.storagehygiene

import java.util.Locale

// File.createTempFile and Files.createTempFile use a decimal suffix. Do not guess other producers' names.
private const val SERIAL = "[0-9]{1,20}"
private const val UUID_V4 = "[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}"
private const val UPLOAD = "smart-upload/(work|capture)"
private const val REQUEST = "$UUID_V4/$UUID_V4"

private val temporaryFiles = listOf(
    Regex("pdf-preview-$SERIAL[.]tmp"),
    Regex("expediente-$SERIAL[.]part"),
    Regex("browser-documents/document-$SERIAL[.]part"),
    Regex("$UPLOAD/$REQUEST/page-$SERIAL[.]jpg"),
    Regex("smart-upload/work/$REQUEST/draft-$SERIAL[.]pdf"),
    Regex("smart-upload/work/$REQUEST/input-$SERIAL[.]bin"),
    Regex("smart-upload/work/$REQUEST/raster-$SERIAL[.]jpg"),
)

// Explicit, bounded depth. In particular, never descend into smart-upload/pdf, SAF or saved justificantes.
private val uploadDirectories = Regex("$UPLOAD(/$UUID_V4){0,2}")

internal fun temporaryFile(relative: String): Boolean = temporaryFiles.any { it.matches(relative) }

internal fun scratchDirectory(relative: String): Boolean =
    relative == "browser-documents" || relative == "smart-upload" || uploadDirectories.matches(relative)

/** Even an old, unreadable or symlinked marker is protective. Never try to acquire or expire a lock. */
internal class DirectoryLocks(names: Collection<String>) {
    private val protected = names.mapNotNull(::targetOf).toHashSet()
    private val wholeDirectory = "" in protected ||
        !names.filter { targetOf(it) == null }.flatMapTo(hashSetOf(), ::aliases).containsAll(protected)

    fun protects(name: String): Boolean = wholeDirectory || aliases(name).any { it in protected }

    private fun aliases(name: String): List<String> {
        val lower = name.lowercase(Locale.ROOT)
        return listOf(lower, lower.substringBeforeLast('.'))
    }

    private fun targetOf(name: String): String? {
        val lower = name.lowercase(Locale.ROOT)
        return when {
            lower == "lock" || lower == ".lock" || lower == "lck" || lower == ".lck" -> ""
            lower.endsWith(".lock") || lower.endsWith(".lck") -> lower.removePrefix(".").substringBeforeLast('.')
            else -> null
        }
    }
}
