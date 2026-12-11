package dev.junta.firmamobile.signing.share

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Process
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.annotation.VisibleForTesting
import dev.junta.firmamobile.R

/**
 * Exported Theme.NoDisplay trampoline for Android Share Sheet ([Intent.ACTION_SEND] only).
 * Explicitly rejects [Intent.ACTION_SEND_MULTIPLE] (even with a single URI), validates the
 * `content://` scheme and read URI grant before admission, queues the parsed request in
 * [ShareSignAdmissionRegistry], and opens MainActivity via the app's own launcher intent carrying
 * only a read-only [ClipData] grant for the single validated `content://` URI so the temporary
 * read grant survives trampoline [finish] without forwarding untrusted extras or auto-signing.
 */
class ShareSignEntryActivity : Activity() {
    private class ValidatedShare(val request: ShareSignRequest, val uri: Uri)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            if (savedInstanceState == null) {
                val validated = validateIncomingIntent(intent)
                if (validated == null) {
                    showRejectionToast(R.string.external_afirma_rejected)
                } else {
                    deliver(validated)
                }
            }
        } finally {
            finish() // Theme.NoDisplay requires finishing before onResume.
        }
    }

    private fun validateIncomingIntent(incoming: Intent?): ValidatedShare? {
        val parsed = incoming
            ?.takeIf { it.action == Intent.ACTION_SEND }
            ?.let { ShareSignIntentParser.parse(intent = it, unverifiedSourceLabel = referrer?.host) }
        val uri = parsed?.takeIf { !it.isMultiple }?.uris?.singleOrNull()?.let(Uri::parse)
        val policyOk = parsed != null &&
            ShareSignPolicy.validate(parsed, ShareSignAdmissionRegistry.current.limits, packageName) == null
        val grantOk = uri != null && hasValidContentReadGrant(uri)
        return if (policyOk && grantOk) {
            ValidatedShare(checkNotNull(parsed), checkNotNull(uri))
        } else {
            null
        }
    }

    private fun hasValidContentReadGrant(uri: Uri): Boolean {
        val isContentScheme = uri.scheme?.equals(CONTENT_SCHEME, ignoreCase = true) == true
        val hasGrant = uriReadGrantCheckerForTest?.invoke(uri) ?: (
            checkUriPermission(
                uri,
                Process.myPid(),
                Process.myUid(),
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            ) == PackageManager.PERMISSION_GRANTED
        )
        return isContentScheme && hasGrant
    }

    private fun deliver(validated: ValidatedShare) {
        val outcome = ShareSignAdmissionRegistry.current.launchPending(validated.request) {
            launchHome(validated.uri)
        }
        val message = when (outcome) {
            ShareSignLaunchResult.OPENED -> return
            ShareSignLaunchResult.BUSY -> R.string.external_afirma_busy
            ShareSignLaunchResult.REJECTED -> R.string.external_afirma_rejected
            ShareSignLaunchResult.UNAVAILABLE -> R.string.external_afirma_unavailable
        }
        showRejectionToast(message)
    }

    // Only the app's own launcher intent is started, carrying solely a read-only ClipData grant
    // for the single validated content:// URI so the grant survives trampoline finish().
    private fun launchHome(validatedUri: Uri): Boolean = try {
        packageManager.getLaunchIntentForPackage(packageName)?.let { launcher ->
            startActivity(buildLauncherIntent(launcher, validatedUri))
            true
        } ?: false
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }

    private fun showRejectionToast(@StringRes messageRes: Int) {
        Toast.makeText(this, messageRes, Toast.LENGTH_LONG).show()
    }

    companion object {
        private const val CONTENT_SCHEME = "content"

        @VisibleForTesting
        @Volatile
        internal var uriReadGrantCheckerForTest: ((Uri) -> Boolean)? = null

        internal fun buildLauncherIntent(launcher: Intent, validatedUri: Uri): Intent {
            require(validatedUri.scheme?.equals(CONTENT_SCHEME, ignoreCase = true) == true) {
                "Only content:// URIs may receive a forwarded read grant."
            }
            return launcher.apply {
                clipData = ClipData.newRawUri(null, validatedUri)
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED or
                        Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
        }
    }
}
