package dev.junta.firmamobile.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import java.net.URI

private const val HTTPS_DEFAULT_PORT = 443

/** Only presentation: the controller-provided endpoint remains authoritative.
 * Keep non-default ports and non-HTTPS schemes distinguishable. Never parse a
 * filename, use raw request parameters, or substitute the page for the recipient. */
internal fun consentEndpointSummary(endpoint: String): String {
    val uri = runCatching { URI(endpoint) }.getOrNull() ?: return endpoint
    val host = uri.host
    return when {
        host == null || uri.scheme != "https" || uri.rawUserInfo != null -> endpoint
        uri.port == -1 || uri.port == HTTPS_DEFAULT_PORT -> host
        else -> "$host:" + uri.port
    }
}

@Composable
internal fun SigningSummaryCard(content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            content()
        }
    }
}

@Composable
internal fun SigningTechnicalDetails(
    requestKey: Any,
    toggleTag: String,
    detailsTag: String,
    content: @Composable () -> Unit,
) {
    var expanded by remember(requestKey) { mutableStateOf(false) }
    val description = stringResource(
        if (expanded) R.string.native_consent_expanded else R.string.native_consent_collapsed,
    )
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column {
            TextButton(
                onClick = { expanded = !expanded },
                modifier = consentActionModifier(
                    Modifier.fillMaxWidth().testTag(toggleTag).semantics { stateDescription = description },
                ),
            ) {
                Text(stringResource(
                    if (expanded) R.string.native_consent_hide_details else R.string.native_consent_show_details,
                ))
            }
            if (expanded) {
                Column(
                    Modifier.fillMaxWidth().padding(12.dp).testTag(detailsTag),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) { content() }
            }
        }
    }
}
