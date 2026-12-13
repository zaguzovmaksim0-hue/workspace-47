package dev.junta.firmamobile.docfiling

import java.text.Normalizer
import java.util.Locale

/**
 * In-memory reservations for a single archive, in caller order. Supply the existing relative
 * entry names, not absolute paths. This never probes a filesystem or renames an original.
 * If other processes can write, use [DocumentFiling.createNew] at the point of actual storage.
 */
internal class FilingBatch(existing: Iterable<String> = emptyList()) {
    private val occupied = HashSet<String>()
    private val nextVersion = HashMap<String, Int>()

    init {
        existing.forEachIndexed { index, path ->
            require(index < MAX_ENTRIES)
            occupied.add(entryKey(path))
        }
    }

    /** Returns null rather than reusing a path if the entry or version budget is exhausted. */
    @Synchronized
    fun reserve(plan: DocumentFiling): DocumentFiling.Destination? {
        if (occupied.size >= MAX_ENTRIES) return null
        val base = entryKey(plan.preview().relativePath)
        val first = nextVersion[base] ?: 1
        return plan.allocate(first) { candidate ->
            if (occupied.add(entryKey(candidate.relativePath))) EntryCreation.CREATED else EntryCreation.OCCUPIED
        }?.also { nextVersion[base] = it.version + 1 }
    }

    override fun toString() = "FilingBatch([redacted])"

    private companion object {
        const val MAX_ENTRIES = 4096
        const val MAX_PATH_CHARS = 512

        // Conservative comparison for archives moved between case-sensitive and insensitive volumes.
        fun entryKey(path: String): String {
            require(path.length in 1..MAX_PATH_CHARS)
            val text = Normalizer.normalize(path, Normalizer.Form.NFKC)
            require(text.length <= MAX_PATH_CHARS)
            val segments = text.replace('\\', '/').split('/')
            return segments.joinToString("/") { it.trimEnd(' ', '.') }.uppercase(Locale.ROOT)
        }
    }
}
