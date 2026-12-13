package dev.junta.firmamobile.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.SecureFlagPolicy
import dev.junta.firmamobile.R
import dev.junta.firmamobile.history.OperationJournalSnapshot
import dev.junta.firmamobile.ui.FilterObscuredTouches

internal val actionLine = Modifier.fillMaxWidth().heightIn(min = 48.dp)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MaintenanceAndDiagnosticsSheet(
    onDismiss: () -> Unit,
    journal: OperationJournalSnapshot? = null,
    busy: Boolean = true,
) {
    var selected by remember { mutableStateOf<SettingsToolRegistry?>(null) }
    val back: () -> Unit = { if (selected == null) onDismiss() else selected = null }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        properties = ModalBottomSheetProperties(securePolicy = SecureFlagPolicy.SecureOn),
    ) {
        FilterObscuredTouches()
        key(selected) {
            Column(
                Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp).testTag("v15-maintenance"),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    stringResource(selected?.title ?: R.string.v15_cert_tools),
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.headlineSmall,
                )
                when (selected) {
                    null -> SettingsToolRegistry.entries.forEach { tool -> ToolRow(tool) { selected = tool } }
                    SettingsToolRegistry.DEVICE -> DeviceReview()
                    SettingsToolRegistry.PRACTICE -> FirstSignaturePractice()
                    SettingsToolRegistry.TEMPORARY -> TemporaryStorage()
                    SettingsToolRegistry.BACKUP -> BackupReview()
                    SettingsToolRegistry.HELP -> SupportPanel(journal, busy)
                }
                TextButton(onClick = back, modifier = actionLine.testTag("v15-maintenance-back")) {
                    Text(stringResource(if (selected == null) R.string.close else R.string.v15_cert_back))
                }
            }
        }
    }
}

@Composable
private fun ToolRow(tool: SettingsToolRegistry, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = actionLine.testTag("v15-tool-${tool.name}"),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(tool.icon), null, tint = MaterialTheme.colorScheme.primary)
            Text(stringResource(tool.title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            val arrow = painterResource(R.drawable.ic_ui_chevron_right)
            Icon(arrow, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
