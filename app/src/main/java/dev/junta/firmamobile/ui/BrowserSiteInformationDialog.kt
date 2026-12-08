package dev.junta.firmamobile.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.theme.JuntaPaperElevated
import dev.junta.firmamobile.ui.theme.JuntaTeal
import kotlinx.coroutines.delay

private const val COPY_FEEDBACK_MILLIS = 2_500L

/** Read-only explanations; opening or closing this dialog never reloads the page
 * or grants certificate/signing authority. Consent remains in its original UI. */
@Suppress("FunctionNaming") // Compose UI naming convention.
@Composable
internal fun BrowserSiteInformationDialog(
    profileName: String?,
    host: String,
    trustLabel: String,
    onDismiss: () -> Unit,
) {
    val cleanHost = remember(host) { ConsentDisplayText.host(host) }
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("browser-site-information"),
        containerColor = JuntaPaperElevated,
        icon = {
            Icon(painterResource(R.drawable.ic_ui_shield), contentDescription = null, tint = JuntaTeal)
        },
        title = {
            Text(stringResource(R.string.browser_site_information), style = MaterialTheme.typography.titleLarge)
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                val address = cleanHost ?: stringResource(R.string.browser_address_unavailable)
                BrowserServiceIdentity(ConsentDisplayText.label(profileName) ?: address, address, trustLabel)
                PublicBrowsingNotice()
                Text(stringResource(R.string.wave12_portal_info_sign_in), style = MaterialTheme.typography.bodyMedium)
            }
        },
        dismissButton = { cleanHost?.let { PortalHostCopyButton(it) } },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("browser-site-information-close")) {
                Text(stringResource(R.string.close))
            }
        },
    )
}

@Suppress("FunctionNaming") // Compose UI naming convention.
@Composable
private fun PortalHostCopyButton(host: String) {
    val context = LocalContext.current
    val label = stringResource(R.string.wave12_portal_info_copy)
    var feedback by remember(host) { mutableStateOf<Int?>(null) }
    LaunchedEffect(host, feedback) {
        if (feedback != null) {
            delay(COPY_FEEDBACK_MILLIS)
            feedback = null
        }
    }
    TextButton(
        onClick = {
            feedback = if (copyPortalHost(context, host, label)) {
                R.string.wave12_portal_info_copied
            } else {
                R.string.wave12_portal_info_copy_failed
            }
        },
        modifier = Modifier.testTag("browser-site-information-copy").semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Text(feedback?.let { stringResource(it) } ?: label)
    }
}

/** Copy only the validated DNS host, never a display fallback or the navigation URL. */
internal fun copyPortalHost(context: Context, sourceHost: String, label: String): Boolean {
    val host = ConsentDisplayText.host(sourceHost) ?: return false
    return try {
        context.getSystemService(ClipboardManager::class.java)?.let { clipboard ->
            clipboard.setPrimaryClip(ClipData.newPlainText(label, host))
            true
        } ?: false
    } catch (_: SecurityException) {
        false
    }
}
