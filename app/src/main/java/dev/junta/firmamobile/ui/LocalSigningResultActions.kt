package dev.junta.firmamobile.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import dev.junta.firmamobile.browser.download.DownloadFileName
import dev.junta.firmamobile.signing.LocalSigningDestination
import java.util.Locale

private const val DETACHED_CMS = "application/pkcs7-signature"
private const val BIDI_CONTROLS = "\u061C\u200E\u200F\u202A\u202B\u202C\u202D\u202E\u2066\u2067\u2068\u2069"

internal fun localSignatureShareIntent(destination: LocalSigningDestination): Intent =
    localSignatureShareIntent(destination, knownType = null)

private fun localSignatureShareIntent(destination: LocalSigningDestination, knownType: String?): Intent {
    val uri = savedDocumentUri(destination.uri)
    val label = DownloadFileName.safe(destination.name.substringAfterLast('/').substringAfterLast('\\'))
    val mime = knownType ?: when (label.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "pdf" -> "application/pdf"
        "xsig" -> "application/xml"
        else -> DETACHED_CMS
    }
    return Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData(label, arrayOf(mime), ClipData.Item(uri))
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

private fun savedDocumentUri(raw: String): Uri {
    val uri = Uri.parse(raw)
    val authority = uri.authority
    require(uri.scheme == ContentResolver.SCHEME_CONTENT && !authority.isNullOrBlank() && uri.pathSegments.isNotEmpty())
    require(authority.none { it.isWhitespace() || it in "/\\?#" })
    // Inspect one URI-encoding layer without rewriting the opaque document ID we grant.
    require(raw.none(::unsafeUriCharacter) && Uri.decode(raw).none(::unsafeUriCharacter))
    return uri
}

private fun unsafeUriCharacter(c: Char): Boolean = c.isISOControl() || c in BIDI_CONTROLS ||
    c.category == CharCategory.LINE_SEPARATOR || c.category == CharCategory.PARAGRAPH_SEPARATOR

internal fun tryShareLocalSignature(launch: () -> Unit): Boolean = try {
    launch()
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
} catch (_: IllegalArgumentException) {
    false
}

internal fun shareLocalSignature(context: Context, destination: LocalSigningDestination): Boolean =
    tryShareLocalSignature {
        // This picker writes detached CMS. Renaming it in the provider doesn't turn its bytes into a PDF or XML.
        val chooser = Intent.createChooser(localSignatureShareIntent(destination, knownType = DETACHED_CMS), null)
        context.startActivity(chooser)
    }
