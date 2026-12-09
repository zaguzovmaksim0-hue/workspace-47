package dev.junta.firmamobile.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import dev.junta.firmamobile.signing.LocalSigningDestination

internal fun localSignatureShareIntent(destination: LocalSigningDestination): Intent {
    val uri = Uri.parse(destination.uri)
    require(uri.scheme == "content")
    return Intent(Intent.ACTION_SEND).apply {
        type = "application/pkcs7-signature"
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri(destination.name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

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
        val chooser = Intent.createChooser(localSignatureShareIntent(destination), null)
        context.startActivity(chooser)
    }
