package dev.junta.firmamobile.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.junta.firmamobile.BuildConfig
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.theme.JuntaHairline
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaPaper

internal data class LegalDocument(val title: String, val asset: String)

internal fun validLegalAsset(asset: String): Boolean {
    val isTextAsset = asset.startsWith("legal/") && asset.endsWith(".txt")
    val validSegments = asset.split('/').all { it.isNotBlank() && it != "." && it != ".." }
    val noControls = asset.none { it == '\\' || it.isISOControl() }
    return isTextAsset && validSegments && noControls
}

internal fun legalTextChunks(text: String): List<String> =
    text.split("\n\n").flatMap { paragraph -> paragraph.chunked(2_000) }.filter(String::isNotBlank)

@Composable
@Suppress("FunctionNaming") // Compose UI naming convention.
internal fun LegalInformationDialog(
    modifier: Modifier = Modifier.fillMaxSize(),
    documentSource: suspend (Context, String, String) -> String = { context, asset, error ->
        readLegalDocument(context, asset, error)
    },
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val loadError = stringResource(R.string.legal_load_error)
    val privacyTitle = stringResource(R.string.legal_privacy)
    val aboutTitle = stringResource(R.string.legal_about)
    val licenseListState = rememberLazyListState()
    var section by rememberSaveable { mutableStateOf("menu") }
    var document by remember { mutableStateOf<LegalDocument?>(null) }
    val back: () -> Unit = {
        when {
            document != null -> document = null
            section != "menu" -> section = "menu"
            else -> onDismiss()
        }
    }
    val titleRes = when (section) {
        "licenses" -> R.string.legal_licenses
        "help" -> R.string.wave13_dialogs_help_title
        else -> R.string.legal_information
    }
    val title = if (document == null) stringResource(titleRes) else null
    Dialog(onDismissRequest = { back() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BackHandler { back() }
        Surface(modifier = modifier.testTag("legal-information-dialog"), color = JuntaPaper) {
            Column(Modifier.safeDrawingPadding()) {
                legalDialogHeader(
                    title = title,
                    atMenu = document == null && section == "menu",
                    onBack = { back() },
                    onDismiss = onDismiss,
                )
                val selected = document
                when {
                    selected != null -> legalDocumentReader(selected, context, loadError, documentSource)
                    section == "help" -> certificateHelpList()
                    section == "licenses" -> legalLicenseReader(context, licenseListState) { document = it }
                    else -> {
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)) {
                            legalMenuItems(
                                onHelp = { section = "help" },
                                onPrivacy = { document = LegalDocument(privacyTitle, "legal/privacy.txt") },
                                onLicenses = { section = "licenses" },
                                onAbout = { document = LegalDocument(aboutTitle, "legal/about.txt") },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** The first level closes the dialog; deeper levels go back one step, like the system back gesture. */
@Composable
private fun legalDialogHeader(title: String?, atMenu: Boolean, onBack: () -> Unit, onDismiss: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 4.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = if (atMenu) onDismiss else onBack,
            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
        ) {
            Icon(
                painter = painterResource(if (atMenu) R.drawable.ic_ui_close else R.drawable.ic_ui_arrow_back),
                contentDescription = stringResource(if (atMenu) R.string.close else R.string.legal_back),
                tint = JuntaInk,
            )
        }
        if (title != null) {
            Text(
                title,
                color = JuntaInk,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f).padding(start = 4.dp).semantics { heading() },
            )
        }
    }
    HorizontalDivider(color = JuntaHairline)
}

private fun readLegalDocument(context: Context, asset: String, loadError: String): String =
    runCatching {
        require(validLegalAsset(asset))
        context.assets.open(asset).bufferedReader(Charsets.UTF_8).use {
            val text = it.readText()
            require(text.length <= 2_000_000)
            text
        }
    }.getOrElse { loadError }

@Composable
private fun legalMenuItems(onPrivacy: () -> Unit, onLicenses: () -> Unit, onAbout: () -> Unit, onHelp: () -> Unit) {
    JuntaListPanel {
        JuntaToolRow(iconRes = R.drawable.ic_ui_lock, title = stringResource(R.string.legal_privacy),
            onClick = onPrivacy, tone = JuntaTone.MINT)
        JuntaListDivider()
        JuntaToolRow(iconRes = R.drawable.ic_ui_document, title = stringResource(R.string.legal_licenses),
            onClick = onLicenses, tone = JuntaTone.SKY)
        JuntaListDivider()
        JuntaToolRow(
            iconRes = R.drawable.ic_ui_info,
            title = stringResource(R.string.legal_about),
            onClick = onAbout,
            subtitle = stringResource(R.string.legal_version_value, BuildConfig.VERSION_NAME),
            tone = JuntaTone.SAFFRON,
        )
        JuntaListDivider()
        JuntaToolRow(iconRes = R.drawable.ic_ui_info, title = stringResource(R.string.wave13_dialogs_help_title),
            onClick = onHelp, tone = JuntaTone.SKY)
    }
}
