package dev.junta.firmamobile.browser

import android.content.Intent
import android.net.Uri
import dev.junta.firmamobile.afirma.AfirmaUriParser
import dev.junta.firmamobile.profile.ExactOrigin
import java.net.URI

/** Reconstructs the minimal external intent; never executes a page-supplied Intent. */
object ExternalHandoff {
    enum class Kind { BROWSER, AUTOFIRMA }

    data class Request(
        val kind: Kind,
        val uri: Uri,
        val navigationEpoch: Long,
        val sourceHost: String?,
    )

    fun intentFor(request: Request): Intent? {
        val raw = request.uri.toString()
        val allowed = when (request.kind) {
            Kind.BROWSER -> allowsBrowserDestination(raw, request.sourceHost)
            Kind.AUTOFIRMA -> allowsOfficialOperation(raw)
        }
        if (!allowed) return null
        val intent = Intent(Intent.ACTION_VIEW, request.uri).addCategory(Intent.CATEGORY_BROWSABLE)
        // The official protocol is never forwarded to an arbitrary handler.
        if (request.kind == Kind.AUTOFIRMA) intent.setPackage(JuntaNavigationPolicy.AUTOFIRMA_PACKAGE)
        return intent
    }

    /** In a browser handoff the UI displays the destination host. Validate the entire
     * original authority against the same public HTTPS policy as the browser. */
    internal fun allowsBrowserDestination(raw: String, displayedHost: String?): Boolean {
        val target = PublicBrowserAddress.parse(raw) ?: return false
        return target.host.equals(displayedHost, ignoreCase = true) &&
            runCatching { ExactOrigin.parse("https://${target.host}") }.isSuccess
    }

    private fun allowsOfficialOperation(raw: String): Boolean {
        val checked = raw.takeIf { it.length in 1..AfirmaUriParser.MAX_URI_CHARS && it.none(Char::isISOControl) }
        val target = checked?.let { runCatching { URI(it) }.getOrNull() } ?: return false
        val directOperation = target.host?.lowercase() in OPERATIONS && target.rawAuthority == target.host
        val validPath = target.rawPath.orEmpty() in setOf("", "/") && !target.rawQuery.isNullOrBlank()
        return target.scheme.equals("afirma", ignoreCase = true) && directOperation && validPath &&
            target.rawFragment == null
    }

    private val OPERATIONS = setOf("sign", "selectcert", "websocket")
}
