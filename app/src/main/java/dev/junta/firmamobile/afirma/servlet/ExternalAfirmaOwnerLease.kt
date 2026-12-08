package dev.junta.firmamobile.afirma.servlet

/** Main-thread, delivery-scoped lease. A window transition can be reconciled
 * later, but no effect is authorized while neither owned window has focus.
 * Revocation is sticky; a fresh delivery must acquire a new generation. */
internal class ExternalAfirmaOwnerLease(
    private val eligible: () -> Boolean,
    private val activityFocused: () -> Boolean,
) {
    private val dialogs = mutableMapOf<Any, () -> Boolean>()
    private var identityRefreshPending = false
    private var sequence = 0L
    private var transitionSequence = 0L
    var transition: Long? = null
        private set
    private var targetWindow: Any? = null
    var generation: Long? = null
        private set

    fun acquire(): Boolean {
        if (generation != null || !eligible() || !activityFocused()) return false
        generation = ++sequence
        return true
    }

    fun expectDialog(): Long? {
        if (generation == null) return null
        targetWindow = null
        return (++transitionSequence).also { transition = it }
    }

    fun register(expected: Long, window: Any, focused: () -> Boolean) {
        if (generation != expected || window in dialogs) return
        dialogs[window] = focused
        if (transition != null && targetWindow == null) targetWindow = window
        windowChanged(expected, window)
    }

    fun windowChanged(expected: Long, window: Any) {
        if (generation == expected && targetWindow === window && dialogs[window]?.invoke() == true) {
            transition = null
            targetWindow = null
        }
    }

    fun unregister(expected: Long, window: Any) {
        if (generation == expected) {
            dialogs.remove(window)
            if (targetWindow === window) targetWindow = null
        }
    }

    fun ownsFocusedDialog(expected: Long, window: Any): Boolean =
        generation == expected && eligible() && dialogs[window]?.invoke() == true

    fun endTransition(expected: Long): Boolean {
        if (transition != expected) return false
        transition = null
        targetWindow = null
        return if (!valid()) revoke() else false
    }

    fun valid(): Boolean = generation != null && eligible() &&
        (activityFocused() || dialogs.values.any { it() })

    /** Coalesce review refreshes until actual ownership returns; never queue consent or transport. */
    fun refreshIdentityWhenOwned(requested: Boolean = false, refresh: () -> Unit) {
        if (generation == null) return
        if (requested) identityRefreshPending = true
        if (identityRefreshPending && valid()) {
            identityRefreshPending = false
            refresh()
        }
    }

    fun revoke(): Boolean {
        if (generation == null) return false
        generation = null
        identityRefreshPending = false
        dialogs.clear()
        transition = null
        targetWindow = null
        return true
    }
}
