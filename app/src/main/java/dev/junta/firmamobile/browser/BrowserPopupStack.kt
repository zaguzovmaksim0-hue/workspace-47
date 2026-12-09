package dev.junta.firmamobile.browser

import java.util.UUID

internal const val MAX_POPUP_DEPTH = 3

internal enum class PopupBackAction { IGNORE, HISTORY, CLOSE_WINDOW, EXIT_ROOT }

internal enum class PopupBlockReason {
    DEPTH_LIMIT_REACHED, OPERATION_IN_PROGRESS, OWNER_NOT_ACTIVE, MISSING_VALID_OWNER_URL, LEASE_UNAVAILABLE,
}

/**
 * UI-thread-owned chain. The root is represented by null and is never removed.
 * Removing an ancestor retires its dependent descendants before restoring the
 * nearest surviving owner. State is retired before callbacks can reenter.
 */
internal class BrowserPopupStack {
    private class Entry(val token: UUID, val release: (Boolean) -> Unit)
    private val entries = mutableListOf<Entry>()
    val externalReturn = PopupExternalReturnCycle()
    private var retiring = false
    @Volatile private var topToken: UUID? = null

    val tokens: List<UUID> get() = entries.map { it.token }

    fun isTop(owner: UUID?): Boolean = topToken == owner

    fun canPush(owner: UUID?): Boolean = blockReason(owner) == null

    /** Explain admission without reserving a window or changing the stack. */
    fun blockReason(
        owner: UUID?,
        foregroundOwner: Boolean = true,
        operationInProgress: Boolean = false,
    ): PopupBlockReason? = when {
        !foregroundOwner || !isTop(owner) -> PopupBlockReason.OWNER_NOT_ACTIVE
        entries.size >= MAX_POPUP_DEPTH -> PopupBlockReason.DEPTH_LIMIT_REACHED
        retiring || operationInProgress -> PopupBlockReason.OPERATION_IN_PROGRESS
        else -> null
    }

    fun backAction(owner: UUID?, hasHistory: Boolean): PopupBackAction = when {
        !isTop(owner) || retiring -> PopupBackAction.IGNORE
        hasHistory -> PopupBackAction.HISTORY
        owner != null -> PopupBackAction.CLOSE_WINDOW
        else -> PopupBackAction.EXIT_ROOT
    }

    fun push(owner: UUID?, token: UUID, release: (Boolean) -> Unit): Boolean {
        if (!canPush(owner) || entries.any { it.token == token }) return false
        entries.add(Entry(token, release))
        topToken = token
        return true
    }

    fun remove(token: UUID, restoreOwner: Boolean = true): Boolean {
        val index = entries.indexOfFirst { it.token == token }
        if (index < 0 || retiring) return false
        retireFrom(index, restoreOwner)
        return true
    }

    fun clear(restoreOwner: Boolean = true) {
        if (!retiring) retireFrom(0, restoreOwner)
    }

    private fun retireFrom(index: Int, restoreOwner: Boolean) {
        val retired = entries.subList(index, entries.size).toList().asReversed()
        entries.subList(index, entries.size).clear()
        topToken = entries.lastOrNull()?.token
        retiring = true
        var failure: Throwable? = null
        try {
            retired.forEachIndexed { position, entry ->
                val result = runCatching { entry.release(restoreOwner && position == retired.lastIndex) }
                if (failure == null) failure = result.exceptionOrNull()
            }
        } finally {
            retiring = false
        }
        failure?.let { throw it }
    }
}


/** Run every independent cleanup stage even if an earlier callback fails. */
internal fun runPopupCleanup(vararg stages: () -> Unit) = runPopupCleanup(stages.asList())

internal fun runPopupCleanup(stages: List<() -> Unit>) {
    var failure: Throwable? = null
    stages.forEach { stage ->
        val error = runCatching(stage).exceptionOrNull()
        if (failure == null) failure = error
    }
    failure?.let { throw it }
}

/** A late completion cannot release preservation acquired by a newer clear. */
internal class PopupClearGeneration {
    private var generation = 0L
    var preserving: Boolean = false
        private set

    fun begin(): Long {
        check(generation != Long.MAX_VALUE)
        preserving = true
        return ++generation
    }

    fun completeCurrent(): Boolean = complete(generation)

    fun complete(expected: Long): Boolean {
        if (generation != expected || !preserving) return false
        preserving = false
        return true
    }
}


/** A document-start shim is installed only where exactly one reviewed adapter owns the origin. */
internal data class PopupAdapterBinding(val bridgeName: String, val origins: Set<String>)

internal fun <Profile> uniquePopupAdapterOrigins(rules: Map<Profile, Set<String>>): Map<Profile, Set<String>> {
    val counts = rules.values.flatten().groupingBy { it }.eachCount()
    return rules.mapValues { (_, origins) -> origins.filterTo(linkedSetOf()) { counts[it] == 1 } }
        .filterValues { it.isNotEmpty() }
}
