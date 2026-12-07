package dev.junta.firmamobile.afirma.external

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import dev.junta.firmamobile.JuntaFirmaApplication
import dev.junta.firmamobile.R

/** Exported trampoline for external afirma links (ADR 0006). MainActivity admits a parked delivery
 * only when it is resumed, focused, unlocked and no portal operation is active. */
class ExternalAfirmaEntryActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            if (savedInstanceState == null) {
                ExternalAfirmaEnvelope.accept(intent?.action, intent?.dataString)?.let(::deliver)
            }
        } finally {
            finish() // Theme.NoDisplay requires finishing before onResume.
        }
    }

    private fun deliver(rawUri: String) {
        val inbox = (application as JuntaFirmaApplication).externalAfirmaInbox
        val message = when (inbox.launchPending(rawUri, ::launchHome)) {
            ExternalLaunch.OPENED -> return
            ExternalLaunch.BUSY -> R.string.external_afirma_busy
            ExternalLaunch.UNAVAILABLE -> R.string.external_afirma_unavailable
        }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    // Only the app's own launcher intent is started. Never copy the incoming URI or its extras.
    private fun launchHome(): Boolean = try {
        packageManager.getLaunchIntentForPackage(packageName)?.let { launcher ->
            startActivity(launcher.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
            true
        } ?: false
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
