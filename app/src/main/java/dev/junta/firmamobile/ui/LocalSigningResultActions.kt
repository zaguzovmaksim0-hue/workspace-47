package dev.junta.firmamobile.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import dev.junta.firmamobile.browser.download.DownloadFileName
import dev.junta.firmamobile.diagnostics.ShareSolutionMessage
import dev.junta.firmamobile.signing.LocalSigningDestination
import dev.junta.firmamobile.signing.receipt.SigningReceiptData
import dev.junta.firmamobile.signing.receipt.SigningReceiptFormatter
import dev.junta.firmamobile.signing.receipt.SigningReceiptLocale
import dev.junta.firmamobile.signing.receipt.SigningReceiptPdfGenerator
import java.time.Instant
import java.util.Locale

private const val DETACHED_CMS = "application/pkcs7-signature"
private const val RECEIPT_PDF_MIME = "application/pdf"
private const val FALLBACK_SHA256_HEX = "0000000000000000000000000000000000000000000000000000000000000000"
private const val BIDI_CONTROLS = "\u061C\u200E\u200F\u202A\u202B\u202C\u202D\u202E\u2066\u2067\u2068\u2069"

internal data class LocalSigningReceiptSnapshot(
    val documentName: String,
    val sha256Hex: String,
    val signerCommonName: String,
    val issuerName: String = "",
    val certificateSerialHex: String = "",
)

internal fun localSignatureShareIntent(destination: LocalSigningDestination): Intent =
    localSignatureShareIntent(destination, knownType = null)

private fun localSignatureShareIntent(destination: LocalSigningDestination, knownType: String?): Intent {
    val uri = savedDocumentUri(destination.uri)
    val label = DownloadFileName.safe(destination.name.substringAfterLast('/').substringAfterLast('\\'))
    val mime = knownType ?: when (label.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "pdf" -> RECEIPT_PDF_MIME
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

internal fun buildLocalSigningReceiptData(
    snapshot: LocalSigningReceiptSnapshot?,
    destination: LocalSigningDestination?,
    signedAt: Instant = Instant.now(),
): SigningReceiptData {
    val safeSha256 = snapshot?.sha256Hex
        ?.let { runCatching { SigningReceiptFormatter.normalizeSha256Hex(it) }.getOrNull() }
        ?: FALLBACK_SHA256_HEX
    val documentName = snapshot?.documentName.orEmpty().ifBlank { destination?.name.orEmpty() }
    val signedName = destination?.name.orEmpty().ifBlank { "$documentName.csig" }
    return SigningReceiptData(
        documentName = documentName,
        signedFileName = signedName,
        sha256Hex = safeSha256,
        signerCommonName = snapshot?.signerCommonName.orEmpty(),
        signerIdentifier = "",
        issuerName = snapshot?.issuerName.orEmpty(),
        certificateSerialHex = snapshot?.certificateSerialHex.orEmpty(),
        signedAtUtcIso = signedAt.toString(),
        signatureFormat = "CAdES",
    )
}

internal fun writeLocalSigningReceiptPdf(
    context: Context,
    uri: Uri,
    data: SigningReceiptData,
    locale: Locale,
): Boolean = runCatching {
    val receiptLocale = SigningReceiptLocale.fromLocale(locale)
    val stream = context.contentResolver.openOutputStream(uri) ?: return false
    stream.use { out ->
        SigningReceiptPdfGenerator.generate(data = data, locale = receiptLocale, outputStream = out)
    }
    true
}.getOrDefault(false)

internal fun shareLocalSigningReceiptPdf(context: Context, uri: Uri, fileName: String): Boolean =
    tryShareLocalSignature {
        val destination = LocalSigningDestination(uri.toString(), fileName)
        val chooser = Intent.createChooser(localSignatureShareIntent(destination, knownType = RECEIPT_PDF_MIME), null)
        context.startActivity(chooser)
    }

internal fun shareSolutionCopy(context: Context, message: ShareSolutionMessage): Boolean =
    tryShareLocalSignature {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, message.subject)
            putExtra(Intent.EXTRA_TEXT, message.body)
        }
        context.startActivity(Intent.createChooser(intent, message.actionLabel))
    }
