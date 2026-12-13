package dev.junta.firmamobile.storagehygiene

import java.io.IOException
import java.nio.file.DirectoryIteratorException
import java.nio.file.Path
import java.util.Collections

/** Logical quota includes pinned generated scratch payloads, never the general saved-documents directory. */
internal class CacheBudget(val ttlMillis: Long, val quotaBytes: Long) {
    init {
        require(ttlMillis > 0 && quotaBytes >= 0)
    }
}

internal sealed interface CacheUse {
    /** Only for a positively identified, exclusively owned, disposable app file; never infer this from its age. */
    class Idle(val lastUsedMillis: Long) : CacheUse
    data object Active : CacheUse
    data object Justificante : CacheUse
}

internal fun interface CacheOwnership {
    /**
     * Resolve against the producer's active leases, saved receipts and last-use registry.
     * Return null if unknown (including aliases outside the cache); throw IOException if the registry failed.
     */
    @Throws(IOException::class)
    fun lookup(relativePath: String): CacheUse?
}

internal sealed interface CacheReview {
    /** No partial list if traversal, metadata or the lease registry failed. */
    data object Unavailable : CacheReview
}

internal enum class ReclaimReason { EXPIRED, LRU }

internal class ReclaimCandidate internal constructor(
    internal val snapshot: CacheEntry,
    val lastUsedMillis: Long,
    val reason: ReclaimReason,
) {
    val relativePath: String get() = snapshot.relativePath
    val bytes: Long get() = snapshot.attributes.size()
}

internal class CachePlan internal constructor(
    candidates: List<ReclaimCandidate>,
    val bytesBefore: Long,
    val bytesAfter: Long,
    quotaBytes: Long,
) : CacheReview {
    val candidates: List<ReclaimCandidate> = Collections.unmodifiableList(ArrayList(candidates))

    // Logical bytes in the managed set, not a prediction of physical disk space recovered.
    val overBudgetBytes: Long = (bytesAfter - quotaBytes).coerceAtLeast(0)
}

/**
 * Read-only, blocking worker-thread audit. Supply the stable, private Context.cacheDir, never a public path.
 * The owner must pin the cache root and its ancestry against replacement while scanning. No contents are read.
 * No authority to delete is conferred: do not turn a proposal into a path-based File.delete() later.
 */
internal class StorageHygiene(private val privateCache: Path, private val budget: CacheBudget) {
    fun plan(nowMillis: Long, ownership: CacheOwnership): CacheReview {
        require(nowMillis >= 0)
        return try {
            select(CacheTree(privateCache).read(), nowMillis, ownership)
        } catch (_: IOException) {
            CacheReview.Unavailable
        } catch (_: DirectoryIteratorException) {
            CacheReview.Unavailable
        } catch (_: SecurityException) {
            CacheReview.Unavailable
        } catch (_: UnsupportedOperationException) {
            CacheReview.Unavailable
        } catch (_: ArithmeticException) {
            CacheReview.Unavailable
        }
    }

    /**
     * Rebuild the budget, locks, ownership, identity and timestamps, not just the filename.
     * For future integration hold the producers' exclusive cross-process lock from before this check
     * through any owner-performed, descriptor-relative unlink. A check alone cannot eliminate TOCTOU.
     */
    fun stillEligible(candidate: ReclaimCandidate, nowMillis: Long, ownership: CacheOwnership): Boolean {
        val fresh = plan(nowMillis, ownership) as? CachePlan ?: return false
        return fresh.candidates.any {
            it.lastUsedMillis == candidate.lastUsedMillis && candidate.snapshot.matches(it.snapshot)
        }
    }

    private fun select(entries: List<CacheEntry>, now: Long, ownership: CacheOwnership): CachePlan {
        val total = entries.fold(0L) { bytes, entry -> Math.addExact(bytes, entry.attributes.size()) }
        val eligible = entries.mapNotNull { it.propose(ownership, now, budget.ttlMillis) }
            .sortedWith(compareBy({ it.lastUsedMillis }, { it.relativePath }))
        val chosen = mutableListOf<ReclaimCandidate>()
        var remaining = total
        for (entry in eligible) {
            if (entry.reason == ReclaimReason.EXPIRED || (remaining > budget.quotaBytes && entry.bytes > 0)) {
                chosen.add(entry)
                remaining -= entry.bytes
            }
        }
        return CachePlan(chosen, total, remaining, budget.quotaBytes)
    }
}
