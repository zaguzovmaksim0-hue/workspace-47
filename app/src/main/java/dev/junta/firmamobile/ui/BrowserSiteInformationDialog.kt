package dev.junta.firmamobile.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.theme.JuntaPaperElevated
import dev.junta.firmamobile.ui.theme.JuntaTeal

private const val COMPACT_SITE_INFO_HEIGHT_DP = 320
private const val WIDE_SITE_INFO_WIDTH_DP = 480

/** Read-only explanations; opening or closing this dialog never reloads the page
 * or grants certificate/signing authority. Consent remains in its original UI. */
@Suppress("FunctionNaming") // Compose UI naming convention.
@Composable
internal fun BrowserSiteInformationDialog(
    profileName: String?,
    host: String,
    trustLabel: String,
    copyHost: (Context, String, String) -> Boolean = ::copyPortalHost,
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
            Text(
                stringResource(R.string.browser_site_information),
                modifier = Modifier.fillMaxWidth().semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                SiteInfoIdentity(profileName, host, cleanHost, trustLabel, copyHost)
                PublicBrowsingNotice()
                Text(stringResource(R.string.wave12_portal_info_sign_in), style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = {
            SiteInfoAction(
                stringResource(R.string.close), "browser-site-information-close", onDismiss,
            )
        },
    )
}

@Composable
private fun SiteInfoIdentity(
    profileName: String?,
    host: String,
    cleanHost: String?,
    trustLabel: String,
    copyHost: (Context, String, String) -> Boolean,
) {
    val address = cleanHost ?: stringResource(R.string.browser_address_unavailable)
    val name = ConsentDisplayText.label(profileName) ?: address
    val configuration = LocalConfiguration.current
    var feedback by remember(host, profileName) { mutableStateOf(SiteInfoCopyFeedback()) }
    val recordResult: (Boolean) -> Unit = { feedback = feedback.record(it) }
    if (cleanHost != null && configuration.screenHeightDp <= COMPACT_SITE_INFO_HEIGHT_DP &&
        configuration.screenWidthDp >= WIDE_SITE_INFO_WIDTH_DP
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BrowserServiceIdentity(name, address, trustLabel, Modifier.weight(1f))
            PortalHostCopyButton(cleanHost, feedback, recordResult, copyHost, Modifier.weight(1f))
        }
    } else {
        BrowserServiceIdentity(name, address, trustLabel)
        if (cleanHost != null) PortalHostCopyButton(cleanHost, feedback, recordResult, copyHost)
    }
}

@Suppress("FunctionNaming") // Compose UI naming convention.
@Composable
private fun PortalHostCopyButton(
    host: String,
    feedback: SiteInfoCopyFeedback,
    onCopyResult: (Boolean) -> Unit,
    copyHost: (Context, String, String) -> Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val label = stringResource(R.string.wave12_portal_info_copy)
    Column(modifier) {
        SiteInfoAction(label, "browser-site-information-copy") {
            onCopyResult(copyHost(context, host, label))
        }
        Text(
            text = feedback.message?.let { feedback.displayText(stringResource(it)) }.orEmpty(),
            style = MaterialTheme.typography.bodySmall,
            minLines = 2,
            modifier = Modifier.fillMaxWidth().testTag("browser-site-information-copy-feedback")
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

@Composable
private fun SiteInfoAction(label: String, tag: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().sizeIn(minWidth = 48.dp, minHeight = 48.dp).testTag(tag),
        contentPadding = PaddingValues(horizontal = 12.dp),
    ) {
        Box(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        }
    }
}

internal data class SiteInfoCopyFeedback(val attemptId: Long = 0, val message: Int? = null) {
    // A stable polite live region must receive different text even for consecutive
    // identical outcomes. Keep the latest result readable; number subsequent attempts.
    fun displayText(localizedMessage: String): String =
        if (attemptId > 1) "$localizedMessage ($attemptId)" else localizedMessage

    fun record(success: Boolean) = SiteInfoCopyFeedback(
        attemptId = attemptId + 1,
        message = if (success) R.string.wave21_site_info_copied else R.string.wave21_site_info_copy_failed,
    )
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
