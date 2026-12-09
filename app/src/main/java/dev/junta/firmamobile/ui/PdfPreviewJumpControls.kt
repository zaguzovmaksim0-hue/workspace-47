package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import dev.junta.firmamobile.R

private const val UNTRACKED_PAGE = -1

@Composable
internal fun PdfPreviewJumpControls(
    pageCount: Int,
    page: Int = UNTRACKED_PAGE,
    onJump: (String) -> Boolean,
) {
    if (pageCount <= 1) return
    // A page change discards the editor, while the document owns the pending focus return.
    var expanded by remember(page) { mutableStateOf(false) }
    var restorePage by remember { mutableStateOf<Int?>(null) }
    val triggerFocus = remember { FocusRequester() }
    if (expanded) {
        PageJumpInput(
            pageCount = pageCount,
            onJump = onJump,
            onClose = { submitted ->
                restorePage = if (page == UNTRACKED_PAGE) page else submitted?.toIntOrNull()?.minus(1) ?: page
                expanded = false
            },
        )
    } else {
        TextButton(
            onClick = {
                restorePage = null
                expanded = true
            },
            modifier = Modifier
                .focusRequester(triggerFocus)
                .focusProperties { canFocus = true }
                .testTag("pdf-preview-jump"),
        ) {
            Text(stringResource(R.string.pdf_preview_jump_open))
        }
        LaunchedEffect(page, restorePage) {
            if (restorePage == page) triggerFocus.requestFocus()
            restorePage = null
        }
    }
}

@Composable
private fun PageJumpInput(pageCount: Int, onJump: (String) -> Boolean, onClose: (String?) -> Unit) {
    var input by remember { mutableStateOf("") }
    var invalid by remember { mutableStateOf(false) }
    val inputFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val close: (String?) -> Unit = { submitted ->
        keyboard?.hide()
        focus.clearFocus()
        onClose(submitted)
    }
    val submit: () -> Unit = {
        if (onJump(input)) close(input) else invalid = true
    }
    Column(Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = input,
            onValueChange = { input = it; invalid = false },
            modifier = Modifier.fillMaxWidth().focusRequester(inputFocus).testTag("pdf-preview-jump-input"),
            label = { Text(stringResource(R.string.pdf_preview_jump_number)) },
            singleLine = true,
            isError = invalid,
            supportingText = if (invalid) {
                {
                    Text(
                        stringResource(R.string.pdf_preview_jump_invalid, pageCount),
                        Modifier.testTag("pdf-preview-jump-error"),
                    )
                }
            } else null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
        )
        TextButton(onClick = submit, modifier = Modifier.fillMaxWidth().testTag("pdf-preview-jump-go")) {
            Text(stringResource(R.string.pdf_preview_jump_go))
        }
        TextButton(
            onClick = { close(null) },
            modifier = Modifier.fillMaxWidth().testTag("pdf-preview-jump-cancel"),
        ) {
            Text(stringResource(R.string.pdf_preview_jump_cancel))
        }
    }
    LaunchedEffect(Unit) {
        inputFocus.requestFocus()
    }
}
