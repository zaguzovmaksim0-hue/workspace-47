package dev.junta.firmamobile.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import dev.junta.firmamobile.browser.download.DownloadFileName
import dev.junta.firmamobile.diagnostics.ShareSolutionMessage
import dev.junta.firmamobile.signing.LocalSigningDestination
import dev.junta.firmamobile.signing.receipt.SigningReceiptData
import dev.junta.firmamobile.signing.receipt.SigningReceiptFormatter
import dev.junta.firmamobile.signing.receipt.SigningReceiptLocale
import dev.junta.firmamobile.signing.receipt.SigningReceiptPdfGenerator
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.Locale

private const val DETACHED_CMS = "application/pkcs7-signature"
private const val RECEIPT_PDF_MIME = "application/pdf"
private const val BIDI_CONTROLS = "\u061C\u200E\u200F\u202A\u202B\u202C\u202D\u202E\u2066\u2067\u2068\u2069"

internal data class LocalSigningReceiptSnapshot(
    val documentName: String,
    val sha256Hex: String,
    val signerCommonName: String,
    val issuerName: String = "",
    val certificateSerialHex: String = "",
    val signedAt: Instant? = null,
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

internal data class ReceiptWriteExclusion(
    val sourceUri: Uri? = null,
    val signatureUri: Uri? = null,
)

internal fun buildLocalSigningReceiptData(
    snapshot: LocalSigningReceiptSnapshot?,
    destination: LocalSigningDestination?,
): SigningReceiptData? {
    val verified = snapshot?.takeIf { it.signedAt != null } ?: return null
    val safeSha256 = runCatching { SigningReceiptFormatter.normalizeSha256Hex(verified.sha256Hex) }
        .getOrNull()
    val documentName = verified.documentName.ifBlank { destination?.name.orEmpty() }
    return if (safeSha256 == null || documentName.isBlank()) {
        null
    } else {
        SigningReceiptData(
            documentName = documentName,
            signedFileName = destination?.name.orEmpty().ifBlank { "$documentName.csig" },
            sha256Hex = safeSha256,
            signerCommonName = verified.signerCommonName,
            signerIdentifier = "",
            issuerName = verified.issuerName,
            certificateSerialHex = verified.certificateSerialHex,
            signedAtUtcIso = verified.signedAt.toString(),
            signatureFormat = "CAdES",
        )
    }
}

internal fun writeLocalSigningReceiptPdf(
    context: Context,
    uri: Uri,
    data: SigningReceiptData,
    locale: Locale,
    exclusion: ReceiptWriteExclusion = ReceiptWriteExclusion(),
): Boolean = runCatching {
    require(uri != exclusion.sourceUri && uri != exclusion.signatureUri)
    val receiptLocale = SigningReceiptLocale.fromLocale(locale)
    val buffer = ByteArrayOutputStream()
    SigningReceiptPdfGenerator.generate(data = data, locale = receiptLocale, outputStream = buffer)
    val pdfBytes = buffer.toByteArray()
    require(pdfBytes.isNotEmpty())
    val output = openEmptyLocalSigningOutput(context, uri, exclusion.sourceUri ?: Uri.EMPTY)
    runCatching {
        output.stream.use { out ->
            out.write(pdfBytes)
            out.flush()
        }
    }.onFailure {
        if (output.discardable) {
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
        }
    }.isSuccess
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
