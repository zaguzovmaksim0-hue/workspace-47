package dev.junta.firmamobile.ui.documents

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.history.InMemoryOperationJournal
import dev.junta.firmamobile.history.OperationKind
import dev.junta.firmamobile.history.LocalOutcome
import dev.junta.firmamobile.signing.share.ShareSignAdmissionRegistry
import dev.junta.firmamobile.signing.share.ShareSignRequest
import dev.junta.firmamobile.ui.history.verificationJournalDialog
import dev.junta.firmamobile.ui.offlineverification.LocalEvidenceChoices
import dev.junta.firmamobile.ui.offlineverification.OfflineVerificationDialog
import java.time.Instant

private const val HALF_TURN = 180f

private sealed interface Panel {
    data object Verify : Panel
    data object History : Panel
    class Sign(val source: ShareSignRequest?) : Panel
    class Tool(val item: DocumentAction) : Panel
}

internal class DocumentFeedback(
    val reduceMotion: Boolean,
    val hostBusy: () -> Boolean = { false },
    val onStamp: () -> Unit,
)

@Composable
internal fun DocumentsScreen(
    unlocked: Boolean,
    journal: InMemoryOperationJournal,
    feedback: DocumentFeedback,
    certificateCard: @Composable () -> Unit,
    onUnlock: () -> Unit,
) {
    var panel by remember { mutableStateOf<Panel?>(null) }
    val slot = ShareSignAdmissionRegistry.current
    val ticket by slot.pending.collectAsStateWithLifecycle()
    val app = LocalContext.current.applicationContext as? dev.junta.firmamobile.JuntaFirmaApplication
    DisposableEffect(app) {
        val owner = Any()
        val occupied = { panel != null }
        app?.signingAdmission?.registerPortal(owner, occupied)
        onDispose { app?.signingAdmission?.unregisterPortal(owner, occupied) }
    }
    LaunchedEffect(ticket, unlocked, panel) {
        val pending = ticket ?: return@LaunchedEffect
        if (panel != null || feedback.hostBusy()) {
            slot.reject(pending)
        } else if (unlocked) {
            slot.take(pending)?.let { panel = Panel.Sign(it) }
        }
    }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp).testTag("v15-documents"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(R.string.dv_documents),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineSmall,
        )
        val description = if (unlocked) R.string.dv_sign_hint else R.string.local_signing_unlock
        DocumentCard(R.drawable.ic_ui_signature, R.string.dv_sign, description) {
            if (unlocked) panel = Panel.Sign(null) else onUnlock()
        }
        DocumentCard(R.drawable.ic_ui_verify, R.string.dv_verify, R.string.dv_verify_hint) { panel = Panel.Verify }
        certificateCard()
        DocumentCard(R.drawable.ic_ui_history, R.string.dv_journal) { panel = Panel.History }
        DocumentShelves { panel = Panel.Tool(it) }
    }
    val close = { panel = null }
    when (val active = panel) {
        is Panel.Sign -> if (unlocked) {
            SignDocumentDialog(active.source, feedback, close) {
                journal.append(OperationKind.SIGN, LocalOutcome.COMPLETED, Instant.now())
            }
        } else {
            LaunchedEffect(Unit) { close() }
        }
        is Panel.Tool -> DocumentToolWindow(active.item, close)
        Panel.Verify -> VerificationEntry(journal, close) { panel = Panel.Tool(it) }
        Panel.History -> verificationJournalDialog(journal, close)
        null -> Unit
    }
}

@Composable
private fun VerificationEntry(
    journal: InMemoryOperationJournal,
    close: () -> Unit,
    open: (DocumentAction) -> Unit,
) {
    val choices: @Composable () -> Unit = {
        var expanded by remember { mutableStateOf(false) }
        val description = stringResource(if (expanded) R.string.dv_expanded else R.string.dv_collapsed)
        TextButton(
            onClick = { expanded = !expanded },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("dv-more-checks")
                .semantics { stateDescription = description },
        ) { Text(stringResource(R.string.browser_action_more)) }
        if (expanded) ToolRows(DocumentToolRegistry.verification, open)
    }
    CompositionLocalProvider(LocalEvidenceChoices provides choices) {
        OfflineVerificationDialog(
            onTerminal = { journal.append(OperationKind.VERIFY, it, Instant.now()) },
            onDismiss = close,
        )
    }
}

@Composable
private fun ToolRows(actions: List<DocumentAction>, open: (DocumentAction) -> Unit) {
    for (action in actions) {
        TextButton(
            onClick = { open(action) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("dv-${action.name}"),
        ) {
            Text(stringResource(action.title), Modifier.fillMaxWidth().padding(start = 12.dp))
        }
    }
}

@Composable
internal fun DocumentShelves(open: (DocumentAction) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf<Int?>(null) }
    Surface(
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column {
            DocumentToolRegistry.groups.forEachIndexed { index, group ->
                if (index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                val active = expanded == index
                val description = stringResource(if (active) R.string.dv_expanded else R.string.dv_collapsed)
                TextButton(
                    onClick = { expanded = if (active) null else index },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                        .testTag("dv-shelf-$index").semantics { stateDescription = description },
                ) {
                    Text(stringResource(group.title), Modifier.weight(1f))
                    Icon(
                        painterResource(R.drawable.ic_ui_expand_more),
                        null,
                        Modifier.rotate(if (active) HALF_TURN else 0f),
                    )
                }
                if (active) ToolRows(group.actions, open)
            }
        }
    }
}

@Composable
private fun DocumentCard(icon: Int, label: Int, detail: Int? = null, onClick: () -> Unit) {
    val palette = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = palette.surface,
        border = BorderStroke(1.dp, palette.outlineVariant),
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).testTag(
            when (label) {
                R.string.dv_sign -> "open-document-sign"
                R.string.dv_verify -> "open-offline-verification"
                else -> "open-verification-journal"
            },
        ),
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(painterResource(icon), null, Modifier.size(24.dp), tint = palette.primary)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(label), style = MaterialTheme.typography.titleMedium)
                detail?.let {
                    Text(
                        stringResource(it), style = MaterialTheme.typography.bodyMedium,
                        color = palette.onSurfaceVariant,
                    )
                }
            }
            Icon(painterResource(R.drawable.ic_ui_chevron_right), null, Modifier.size(18.dp))
        }
    }
}
