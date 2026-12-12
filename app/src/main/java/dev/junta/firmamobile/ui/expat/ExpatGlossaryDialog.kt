package dev.junta.firmamobile.ui.expat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.theme.JuntaHairline
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaMutedInk
import dev.junta.firmamobile.ui.theme.JuntaPaper

/** This native view can only explain the bundled dictionary. It cannot send input to a portal. */
@Composable
internal fun ExpatGlossaryDialog(copy: PortalCopy, onDismiss: () -> Unit) {
    var language by remember { mutableStateOf(GlossaryLanguage.forDevice(copy.language)) }
    var query by remember { mutableStateOf<String?>("") }
    val state = remember { LazyListState() }
    val matches = remember(copy, query) { query?.let(copy.glossary::search).orEmpty() }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, securePolicy = SecureFlagPolicy.SecureOn),
    ) {
        Surface(Modifier.widthIn(max = 640.dp).fillMaxSize(), color = JuntaPaper) {
            Column(Modifier.safeDrawingPadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LanguageMenu(copy, language) { language = it }
                    TextButton(onClick = onDismiss, modifier = Modifier.testTag("expat-close")) {
                        Text(copy[PortalLabel.CLOSE])
                    }
                }
                GlossarySearch(copy, query) { value ->
                    query = value.takeIf { it.length <= MAX_GLOSSARY_LABEL }
                    state.requestScrollToItem(0)
                }
                GlossaryResults(copy, language, state, matches, query == "")
            }
        }
    }
}

@Composable
private fun LanguageMenu(copy: PortalCopy, language: GlossaryLanguage, onChoose: (GlossaryLanguage) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    Box {
        TextButton(
            modifier = Modifier.testTag("expat-language"),
            onClick = { focus.clearFocus(); expanded = true },
        ) {
            Icon(painterResource(R.drawable.ic_ui_globe), contentDescription = copy[PortalLabel.LANGUAGE])
            Text(language.nativeName, Modifier.padding(start = 6.dp))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            GlossaryLanguage.entries.forEach { choice ->
                DropdownMenuItem(
                    modifier = Modifier.heightIn(min = 48.dp).semantics { selected = choice == language },
                    text = { Text(choice.nativeName) },
                    onClick = { expanded = false; onChoose(choice) },
                )
            }
        }
    }
}

@Composable
private fun GlossarySearch(copy: PortalCopy, query: String?, onChange: (String) -> Unit) {
    val focus = LocalFocusManager.current
    val description = copy[PortalLabel.SEARCH]
    OutlinedTextField(
        value = query.orEmpty(),
        onValueChange = { if (it != query.orEmpty()) onChange(it) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
            .testTag("expat-search").semantics { contentDescription = description },
        placeholder = { Text(copy.glossary.entries.first().spanish) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_ui_search), contentDescription = null) },
        trailingIcon = {
            if (query != "") {
                IconButton(onClick = { onChange("") }, modifier = Modifier.testTag("expat-clear")) {
                    Icon(painterResource(R.drawable.ic_ui_close), contentDescription = copy[PortalLabel.CLEAR])
                }
            }
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
    )
}

@Composable
private fun GlossaryResults(
    copy: PortalCopy,
    language: GlossaryLanguage,
    state: LazyListState,
    matches: List<GlossaryEntry>,
    browsing: Boolean,
) {
    LazyColumn(
        modifier = Modifier.fillMaxWidth().testTag("expat-results"),
        state = state,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (browsing) {
            item("intro") {
                Text(copy[PortalLabel.TITLE], style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() })
                Text(copy[PortalLabel.SEARCH], color = JuntaInk)
                Text(copy[PortalLabel.SENSITIVE], color = JuntaMutedInk)
                Text(copy[PortalLabel.DESCRIPTION], color = JuntaMutedInk)
            }
        }
        if (matches.isEmpty()) {
            item("none") {
                Text(copy[PortalLabel.NO_MATCHES], modifier = Modifier.semantics {
                    liveRegion = LiveRegionMode.Polite
                })
            }
        }
        items(matches, key = { it.id }) { entry ->
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    entry.spanish, color = JuntaInk, style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.semantics { heading() },
                )
                Text(entry.explain(language), color = JuntaInk, style = MaterialTheme.typography.bodyLarge)
                HorizontalDivider(Modifier.padding(top = 8.dp), color = JuntaHairline)
            }
        }
    }
}
