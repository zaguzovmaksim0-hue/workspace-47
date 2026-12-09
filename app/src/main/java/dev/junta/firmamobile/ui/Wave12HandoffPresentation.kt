package dev.junta.firmamobile.ui

import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Resolve only the explicitly requested package. An unknown scheme is not an app identity. */
@Composable
internal fun requestedAppLabel(packageName: String?): String? {
    if (packageName == null) return null
    val context = LocalContext.current.applicationContext
    var label by remember(context, packageName) { mutableStateOf<String?>(null) }
    LaunchedEffect(context, packageName) {
        label = withContext(Dispatchers.IO) {
            val manager = context.packageManager
            try {
                manager.getApplicationLabel(manager.getApplicationInfo(packageName, 0)).toString()
            } catch (_: PackageManager.NameNotFoundException) {
                null
            } catch (_: SecurityException) {
                null
            }
        }
    }
    return label
}

/** One read-only disclosure; the collapsed body occupies no space and is not announced by TalkBack. */
@Composable
internal fun HandoffTechnicalDetails(text: String) {
    var expanded by remember(text) { mutableStateOf(false) }
    Column {
        TextButton(
            onClick = { expanded = !expanded },
            modifier = Modifier.heightIn(min = 48.dp).testTag("handoff-details-toggle"),
        ) {
            Text(stringResource(if (expanded) R.string.wave12_handoff_hide else R.string.wave12_handoff_details))
        }
        val body = if (expanded) Modifier else Modifier.height(0.dp).clipToBounds()
            .semantics { hideFromAccessibility() }
        Text(
            text, modifier = Modifier.fillMaxWidth().then(body),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
