package dev.junta.firmamobile.ui.assistant

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.R.string as S
import dev.junta.firmamobile.ui.theme.LocalFirmaColors

private const val SEARCH_LIMIT = 96
private const val RESULTS_PAGE = 5

@Composable
internal fun TaskSearch(text: String, modifier: Modifier = Modifier, edit: (String) -> Unit) {
    val colors = LocalFirmaColors.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val label = stringResource(S.va_search)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val compact = maxWidth < 230.dp * LocalDensity.current.fontScale
        OutlinedTextField(
            value = text,
            onValueChange = { if (it.length <= SEARCH_LIMIT) edit(it) },
            singleLine = true,
            leadingIcon = { Icon(painterResource(R.drawable.ic_ui_search), null, tint = colors.accentText) },
            trailingIcon = if (text.isNotEmpty()) {
                {
                    IconButton({ edit("") }, Modifier.size(48.dp).testTag("assistant-clear")) {
                        Icon(painterResource(R.drawable.ic_ui_close), stringResource(S.va_clear))
                    }
                }
            } else {
                null
            },
            placeholder = {
                val hint = if (compact) label else stringResource(S.cobre_task_hint)
                Text(hint, style = MaterialTheme.typography.bodyMedium)
            },
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(
                onSearch = {
                    // Keyboard navigation can refocus the first field after clearFocus alone.
                    keyboard?.hide()
                    if (!focus.moveFocus(FocusDirection.Down)) focus.clearFocus(force = true)
                },
            ),
            shape = RoundedCornerShape(18.dp),
            colors = OutlinedTextFieldDefaults.colors(
                unfocusedContainerColor = colors.surface, focusedContainerColor = colors.surface,
                unfocusedBorderColor = colors.control, focusedBorderColor = colors.accentText,
                unfocusedPlaceholderColor = colors.secondary, focusedPlaceholderColor = colors.secondary,
            ),
            modifier = Modifier.fillMaxWidth().testTag("assistant-search").semantics { contentDescription = label },
        )
    }
}

@Composable
internal fun TaskMatches(
    query: String,
    tools: List<AssistantTool>,
    choose: (AssistantTool) -> Unit,
    reset: () -> Unit,
) {
    val resources = LocalResources.current
    val index = remember(tools, LocalConfiguration.current.locales) {
        AssistantSearchIndex(tools) { resources.getString(it) }
    }
    var limit by remember(query) { mutableIntStateOf(RESULTS_PAGE) }
    val matches = remember(index, query) { index.find(query) }
    if (matches.isEmpty()) {
        Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
            Muted(S.va_no_results)
            TextButton(onClick = reset, modifier = action("browse")) {
                Text(stringResource(S.va_categories))
            }
        }
    } else {
        TaskList(S.va_matches, matches.take(limit), choose)
        if (matches.size > limit) {
            TextButton(onClick = { limit += RESULTS_PAGE }, modifier = action("more")) {
                Text(stringResource(S.va_more))
            }
        }
    }
}
