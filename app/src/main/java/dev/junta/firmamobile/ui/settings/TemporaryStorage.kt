package dev.junta.firmamobile.ui.settings

import android.text.format.Formatter
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import dev.junta.firmamobile.R
import dev.junta.firmamobile.storagehygiene.CachePlan
import dev.junta.firmamobile.storagehygiene.CacheReview
import dev.junta.firmamobile.storagehygiene.cleanOrphanedPreviews
import dev.junta.firmamobile.storagehygiene.reviewTemporaryStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun TemporaryStorage() {
    val context = LocalContext.current
    var plan by remember { mutableStateOf<CacheReview?>(null) }
    var clean by remember { mutableStateOf(false) }
    LaunchedEffect(clean) {
        plan = withContext(Dispatchers.IO) {
            if (clean) cleanOrphanedPreviews(context.cacheDir) else reviewTemporaryStorage(context.cacheDir)
        }
    }
    val reported = when (val snapshot = plan) {
        null -> stringResource(R.string.v15_cert_working)
        CacheReview.Unavailable -> stringResource(R.string.v15_cert_storage_locked)
        is CachePlan -> {
            val size = Formatter.formatShortFileSize(context, snapshot.bytesBefore)
            stringResource(if (clean) R.string.v15_cert_after else R.string.v15_cert_before, size)
        }
    }
    Text(
        reported,
        Modifier.maintenanceNote().semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.titleMedium,
    )
    Text(stringResource(R.string.v15_cert_storage_scope))
    if (!clean && plan is CachePlan) {
        OutlinedButton({ plan = null; clean = true }, actionLine) { Text(stringResource(R.string.v15_cert_clean)) }
    }
}
