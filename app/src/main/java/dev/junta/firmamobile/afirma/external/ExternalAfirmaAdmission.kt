package dev.junta.firmamobile.afirma.external

/** Only the action and data string of an incoming VIEW are read; extras, clip data and selectors never are. */
internal object ExternalAfirmaEnvelope {
    const val ACTION_VIEW = "android.intent.action.VIEW"
    private const val PREFIX = "afirma://"
    private const val MAX_URI_CHARS = 1_048_576
    private val operation = Regex("[A-Za-z][A-Za-z0-9_-]{0,63}/?")
    private val brokenEscape = Regex("%(?![0-9A-Fa-f]{2})")

    // This is a transport envelope, not an operation allowlist. The receiver can
    // still give its existing distinct explanations for unsupported operations.
    fun accept(action: String?, data: String?): String? = data?.takeIf {
        action == ACTION_VIEW && isBoundedFrame(it) && !brokenEscape.containsMatchIn(it)
    }

    fun isBoundedFrame(data: String): Boolean {
        if (data.length > MAX_URI_CHARS || !data.startsWith(PREFIX, ignoreCase = true)) return false
        val end = data.indexOf('?').let { if (it >= 0) it else data.length }
        return end - PREFIX.length <= MAX_OPERATION_SEGMENT &&
            operation.matches(data.substring(PREFIX.length, end)) &&
            data.none { it == '#' || it == '\\' || it.isWhitespace() || Character.isISOControl(it) }
    }

    private const val MAX_OPERATION_SEGMENT = 65
}

internal sealed interface ExternalAfirmaDelivery {
    data object None : ExternalAfirmaDelivery
    data object Stale : ExternalAfirmaDelivery
    class Fresh(val rawUri: String) : ExternalAfirmaDelivery {
        override fun toString(): String = "Fresh"
    }
}

internal enum class ExternalLaunch { BUSY, OPENED, UNAVAILABLE }

/** A failed task launch withdraws only its own slot. Equal URI text is not an ownership token. */
internal class ExternalAfirmaInbox(
    private val ttlNanos: Long,
    private val nowNanos: () -> Long,
) {
    private class Slot(val uri: String, val receivedAt: Long)
    private var pending: Slot? = null

    init { require(ttlNanos > 0) }

    fun put(uri: String): Boolean = reserve(uri) != null

    fun launchPending(uri: String, launch: () -> Boolean): ExternalLaunch {
        val slot = reserve(uri) ?: return ExternalLaunch.BUSY
        var opened = false
        try {
            opened = launch()
            return if (opened) ExternalLaunch.OPENED else ExternalLaunch.UNAVAILABLE
        } finally {
            if (!opened) synchronized(this) { if (pending === slot) pending = null }
        }
    }

    @Synchronized private fun reserve(uri: String): Slot? {
        val now = nowNanos()
        return if (ExternalAfirmaEnvelope.isBoundedFrame(uri) && pending?.let { fresh(it, now) } != true) {
            Slot(uri, now).also { pending = it }
        } else null
    }

    @Synchronized fun take(): ExternalAfirmaDelivery {
        val slot = pending ?: return ExternalAfirmaDelivery.None
        pending = null
        return if (fresh(slot, nowNanos())) ExternalAfirmaDelivery.Fresh(slot.uri) else ExternalAfirmaDelivery.Stale
    }

    @Synchronized fun hasPending(): Boolean = pending != null

    private fun fresh(slot: Slot, now: Long): Boolean =
        now >= slot.receivedAt && now - slot.receivedAt in 0 until ttlNanos
}

/** Process-wide signing admission, confined to the main thread. A change to the set of portals
 * during the busy check invalidates the observation. Nested callbacks cannot acquire an owner. */
internal class SigningAdmission {
    private val portals = LinkedHashMap<Any, () -> Boolean>()
    private var externalOwner: Any? = null
    private var checking = false
    private var version = 0L

    val externalActive: Boolean get() = externalOwner != null

    fun registerPortal(owner: Any, busy: () -> Boolean) {
        portals[owner] = busy
        version++
    }

    fun unregisterPortal(owner: Any, busy: () -> Boolean) {
        if (portals[owner] === busy) {
            portals.remove(owner)
            version++
        }
    }

    fun portalBusy(): Boolean {
        if (checking) return true
        checking = true
        return try {
            val before = version
            portals.values.toList().any { runCatching(it).getOrDefault(true) } || version != before
        } finally {
            checking = false
        }
    }

    fun tryAcquireExternal(owner: Any): Boolean {
        if (externalOwner != null || portalBusy()) return false
        externalOwner = owner
        return true
    }

    fun releaseExternal(owner: Any) { if (externalOwner === owner) externalOwner = null }
}
