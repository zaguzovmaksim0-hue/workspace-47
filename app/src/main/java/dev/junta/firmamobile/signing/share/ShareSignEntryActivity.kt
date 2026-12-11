package dev.junta.firmamobile.signing.share

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import dev.junta.firmamobile.R

/**
 * Exported Theme.NoDisplay trampoline for Android Share Sheet (ACTION_SEND / ACTION_SEND_MULTIPLE).
 * Mirrors [dev.junta.firmamobile.afirma.external.ExternalAfirmaEntryActivity]: queues the parsed
 * request in [ShareSignAdmissionRegistry] and opens MainActivity via the app's own launcher intent
 * without forwarding untrusted extras, calling ContentResolver on the UI thread, or auto-signing.
 */
class ShareSignEntryActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            if (savedInstanceState == null) {
                val parsed = ShareSignIntentParser.parse(
                    intent = intent,
                    unverifiedSourceLabel = referrer?.host,
                )
                if (parsed == null || parsed.uris.size != 1) {
                    Toast.makeText(this, R.string.external_afirma_rejected, Toast.LENGTH_LONG).show()
                } else {
                    deliver(parsed)
                }
            }
        } finally {
            finish() // Theme.NoDisplay requires finishing before onResume.
        }
    }

    private fun deliver(request: ShareSignRequest) {
        val message = when (ShareSignAdmissionRegistry.current.launchPending(request, ::launchHome)) {
            ShareSignLaunchResult.OPENED -> return
            ShareSignLaunchResult.BUSY -> R.string.external_afirma_busy
            ShareSignLaunchResult.REJECTED -> R.string.external_afirma_rejected
            ShareSignLaunchResult.UNAVAILABLE -> R.string.external_afirma_unavailable
        }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    // Only the app's own launcher intent is started. Never copy incoming URIs or extras.
    private fun launchHome(): Boolean = try {
        packageManager.getLaunchIntentForPackage(packageName)?.let { launcher ->
            startActivity(
                launcher.addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED,
                ),
            )
            true
        } ?: false
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
