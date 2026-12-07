package dev.junta.firmamobile.browser

/** Main-thread readiness of a committed HTTPS document. The document-start
 * nonce is read from the live renderer, never learned from a queued message.
 */
internal class NativeAfirmaDocumentGate<Owner : Any> {
    private data class Binding<Owner>(val owner: Owner, val epoch: Long, val id: String)

    private var generation = Any()
    private var ready: Binding<Owner>? = null
    private var previous: Binding<Owner>? = null

    fun invalidate() {
        ready?.let { previous = it }
        ready = null
        generation = Any()
    }

    fun probe(): Any = generation

    fun commit(probe: Any, owner: Owner, epoch: Long, javascriptResult: String?): Boolean {
        val id = VerifiedAfirmaFrameSource.documentIdFromJavascript(javascriptResult) ?: return false
        val current = probe === generation && previous?.let { it.owner === owner && it.id == id } != true
        if (current) ready = Binding(owner, epoch, id)
        return current
    }

    fun isReady(owner: Owner, epoch: Long): Boolean =
        ready?.let { it.owner === owner && it.epoch == epoch } == true

    fun matches(owner: Owner, epoch: Long, documentId: String?): Boolean =
        ready?.let { it.owner === owner && it.epoch == epoch && it.id == documentId } == true

    companion object {
        const val DOCUMENT_ID_PROBE = "window.FirmaMobileFrameDocumentId || null"
    }
}
