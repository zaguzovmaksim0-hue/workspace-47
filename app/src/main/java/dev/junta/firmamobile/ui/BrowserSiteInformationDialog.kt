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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.theme.JuntaPaperElevated
import dev.junta.firmamobile.ui.theme.JuntaTeal

private const val COMPACT_SITE_INFO_HEIGHT_DP = 320
private const val WIDE_SITE_INFO_WIDTH_DP = 480
private const val SAVED_FEEDBACK_FIELDS = 2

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
    AccessibleConsentDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("browser-site-information"),
        containerColor = JuntaPaperElevated,
        icon = {
            Icon(painterResource(R.drawable.ic_ui_shield), contentDescription = null, tint = JuntaTeal)
        },
        title = {
            Text(
                AnnotatedString(stringResource(R.string.browser_site_information)),
                modifier = Modifier.fillMaxWidth().semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
            )
        },
        text = {
            SiteInfoIdentity(profileName, host, cleanHost, trustLabel, copyHost)
            PublicBrowsingNotice()
            Text(
                AnnotatedString(stringResource(R.string.wave12_portal_info_sign_in)),
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            SiteInfoAction(
                stringResource(R.string.close), "browser-site-information-close", onDismiss,
            )
        },
        dismissButton = {},
        bodyModifier = Modifier.fillMaxWidth(),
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
    // Only this portal's last explicit copy is restored; never replay a clipboard write.
    var feedback by key(host, profileName) {
        rememberSaveable(stateSaver = CopyFeedbackSaver) { mutableStateOf(SiteInfoCopyFeedback()) }
    }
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
            text = AnnotatedString(feedback.message?.let { feedback.displayText(stringResource(it)) }.orEmpty()),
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
            Text(AnnotatedString(label), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        }
    }
}

// Persist the outcome, not a localized string, resource ID or clipboard contents.
internal val CopyFeedbackSaver = listSaver<SiteInfoCopyFeedback, Any>(
    save = { state ->
        state.message?.let { listOf(state.attemptId, it == R.string.wave21_site_info_copied) }.orEmpty()
    },
    restore = { saved ->
        val attemptId = (saved.getOrNull(0) as? Long)?.takeIf { it > 0L }
        val copied = saved.getOrNull(1) as? Boolean
        if (saved.size == SAVED_FEEDBACK_FIELDS && attemptId != null && copied != null) {
            SiteInfoCopyFeedback(attemptId, copyMessageId(copied))
        } else {
            SiteInfoCopyFeedback()
        }
    },
)

private fun copyMessageId(success: Boolean) =
    if (success) R.string.wave21_site_info_copied else R.string.wave21_site_info_copy_failed

internal data class SiteInfoCopyFeedback(val attemptId: Long = 0, val message: Int? = null) {
    init {
        require(attemptId >= 0L) { "Copy feedback attemptId must be non-negative" }
        if (attemptId == 0L) {
            require(message == null) { "Initial copy feedback must not carry a message" }
        } else {
            require(message == R.string.wave21_site_info_copied || message == R.string.wave21_site_info_copy_failed) {
                "Recorded copy feedback must use a valid copy outcome resource"
            }
        }
    }

    // A stable polite live region must receive different text even for consecutive
    // identical outcomes. Keep the latest result readable; number subsequent attempts.
    fun displayText(localizedMessage: String): String =
        if (attemptId > 1) "$localizedMessage ($attemptId)" else localizedMessage

    fun record(success: Boolean) = SiteInfoCopyFeedback(
        attemptId = attemptId + 1,
        message = copyMessageId(success),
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
