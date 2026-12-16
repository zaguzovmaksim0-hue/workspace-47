package dev.junta.firmamobile.ui.history

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.junta.firmamobile.R
import dev.junta.firmamobile.history.InMemoryOperationJournal
import dev.junta.firmamobile.ui.ConsentDialogLayout
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.JuntaInk

@Composable
internal fun verificationJournalDialog(journal: InMemoryOperationJournal, onDismiss: () -> Unit) {
    verificationJournalDialog(journal, JournalViewport.rememberViewport(), onDismiss)
}

@Composable
internal fun verificationJournalDialog(
    journal: InMemoryOperationJournal,
    viewport: JournalViewport,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val controller = remember(journal, scope) { VerificationJournalController(journal, scope) }
    verificationJournalDialog(controller, viewport, onDismiss)
}

@Composable
internal fun verificationJournalDialog(controller: VerificationJournalController, onDismiss: () -> Unit) {
    verificationJournalDialog(controller, JournalViewport.rememberViewport(), onDismiss)
}

@Composable
internal fun verificationJournalDialog(
    controller: VerificationJournalController,
    viewport: JournalViewport,
    onDismiss: () -> Unit,
) {
    val state by controller.state.collectAsState()
    DisposableEffect(controller) { onDispose { controller.close() } }
    state.exportTicket?.let { journalCreateDocumentPicker(controller, it) }
    val close = { controller.close(); onDismiss() }
    val configuration = LocalConfiguration.current
    val scrollHeading = ConsentDialogLayout.resolve(
        fontScale = LocalDensity.current.fontScale,
        screenWidthDp = configuration.screenWidthDp,
        screenHeightDp = configuration.screenHeightDp,
    ).scrollHeading
    val iconContent: @Composable () -> Unit = {
        Image(painterResource(R.drawable.cobre_calendar), contentDescription = null, modifier = Modifier.size(48.dp))
    }
    val titleContent: @Composable () -> Unit = {
        Text(
            stringResource(R.string.verification_journal_title),
            modifier = Modifier.fillMaxWidth().semantics { heading() },
            textAlign = TextAlign.Center,
        )
    }
    val scrollingHeader: (@Composable () -> Unit)? = if (scrollHeading) {
        { verificationJournalHeader(iconContent, titleContent) }
    } else {
        null
    }
    AlertDialog(
        modifier = Modifier.testTag("verification-journal-dialog"),
        containerColor = Firma.surface,
        titleContentColor = JuntaInk,
        shape = RoundedCornerShape(28.dp),
        onDismissRequest = close,
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        icon = if (scrollHeading) null else iconContent,
        title = if (scrollHeading) null else titleContent,
        text = {
            key(controller) {
                verificationJournalContent(
                    state,
                    onExport = { controller.beginExport() },
                    onClear = controller::clear,
                    viewport = viewport,
                    header = scrollingHeader,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = close,
                modifier = Modifier.heightIn(min = 48.dp).testTag("verification-journal-close"),
            ) { Text(stringResource(R.string.verification_journal_close)) }
        },
    )
}

@Composable
private fun verificationJournalHeader(
    iconContent: @Composable () -> Unit,
    titleContent: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        iconContent()
        ProvideTextStyle(MaterialTheme.typography.headlineSmall) { titleContent() }
    }
}
