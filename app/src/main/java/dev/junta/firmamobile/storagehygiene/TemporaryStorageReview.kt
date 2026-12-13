package dev.junta.firmamobile.storagehygiene

import dev.junta.firmamobile.ui.pruneOrphanedPdfPreviewTempFiles
import java.io.File

private const val SCRATCH_TTL_MILLIS = 86_400_000L
private const val SCRATCH_LIMIT_BYTES = 64L * 1_024L * 1_024L

/** Count scratch bytes only. Unknown producer leases remain pinned even over budget. */
internal fun reviewTemporaryStorage(cacheDir: File): CacheReview {
    val policy = StorageHygiene(cacheDir.toPath(), CacheBudget(SCRATCH_TTL_MILLIS, SCRATCH_LIMIT_BYTES))
    return policy.plan(System.currentTimeMillis().coerceAtLeast(0), CacheOwnership { null })
}

/**
 * Delegate only after an explicit tap. No candidate paths are unlinked by this adapter: the owning
 * preview producer checks active leases under its process-wide monitor. Don't run its broad name
 * filter when a lock, alias, symlink or unexpected preview name prevents a complete inventory.
 */
internal fun cleanOrphanedPreviews(cacheDir: File): CacheReview = runCatching {
    check(reviewTemporaryStorage(cacheDir) is CachePlan)
    val inventory = CacheTree(cacheDir.toPath()).read().mapTo(mutableSetOf()) { it.relativePath }
    val names = checkNotNull(cacheDir.list()).toList()
    val locks = DirectoryLocks(names)
    val previews = names.filter { it.startsWith("pdf-preview-") && it.endsWith(".tmp") }
    check(previews.all { it in inventory && !locks.protects(it) })
    if (previews.isNotEmpty()) pruneOrphanedPdfPreviewTempFiles(cacheDir)
    reviewTemporaryStorage(cacheDir)
}.getOrDefault(CacheReview.Unavailable)
