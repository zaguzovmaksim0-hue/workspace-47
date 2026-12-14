package dev.junta.firmamobile.ui.documents

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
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
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 20.dp).testTag("v15-documents"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        DocumentHeading { panel = Panel.History }
        DocumentChoices(
            unlocked = unlocked,
            onSign = { if (unlocked) panel = Panel.Sign(null) else onUnlock() },
            onVerify = { panel = Panel.Verify },
        )
        certificateCard()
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
