package dev.junta.firmamobile.browser

import java.lang.ref.WeakReference

/** Main-thread readiness of a committed HTTPS document. Only the most recent probe can bind a
 * nonce. Pending probes preserve confirmation; only invalidation or a rejected latest response
 * revokes it. Duplicate commit callbacks cannot change a binding without navigation invalidation.
 */
internal class NativeAfirmaDocumentGate<Owner : Any> {
    private class Binding<Owner>(val owner: Owner, val epoch: Long, val id: String)
    private class Retired<Owner : Any>(owner: Owner, val id: String) {
        val owner = WeakReference(owner)
    }

    private var pendingProbe: Any? = null
    private var confirmed = false
    private var ready: Binding<Owner>? = null
    private var previous: Retired<Owner>? = null

    fun invalidate() {
        ready?.let { previous = Retired(it.owner, it.id) }
        ready = null
        pendingProbe = null
        confirmed = false
    }

    fun probe(): Any = Any().also {
        pendingProbe = it
    }

    fun commit(probe: Any, owner: Owner, epoch: Long, javascriptResult: String?): Boolean {
        if (probe !== pendingProbe) return false
        pendingProbe = null
        val id = VerifiedAfirmaFrameSource.documentIdFromJavascript(javascriptResult)
        return if (id == null) {
            confirmed = false
            false
        } else confirmBinding(owner, epoch, id)
    }

    private fun confirmBinding(owner: Owner, epoch: Long, id: String): Boolean {
        val retired = previous?.let { it.owner.get() === owner && it.id == id } == true
        val sameBinding = ready?.let { it.owner === owner && it.epoch == epoch && it.id == id } != false
        confirmed = epoch >= 0 && !retired && sameBinding
        if (confirmed) ready = Binding(owner, epoch, id)
        return confirmed
    }

    fun isReady(owner: Owner, epoch: Long): Boolean =
        confirmed && ready?.let { it.owner === owner && it.epoch == epoch } == true

    fun matches(owner: Owner, epoch: Long, documentId: String?): Boolean =
        isReady(owner, epoch) && ready?.id == documentId

    companion object {
        const val DOCUMENT_ID_PROBE = "window.FirmaMobileFrameDocumentId || null"
    }
}
