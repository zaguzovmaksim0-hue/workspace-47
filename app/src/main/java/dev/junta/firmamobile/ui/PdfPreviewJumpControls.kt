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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import dev.junta.firmamobile.R

private const val UNTRACKED_PAGE = -1
private const val PAGE_JUMP_DRAFT_LIMIT = 64

private val pageJumpDraftSaver = Saver<String, String>(
    save = { pdfPageJumpSavedDraft(it) },
    restore = { pdfPageJumpSavedDraft(it) },
)

/** Apply the same limit during editing and restoration. A long valid page can lose
 * leading zeroes; an invalid one must never turn into an actionable numeric prefix. */
internal fun pdfPageJumpSavedDraft(raw: String): String = when {
    raw.length <= PAGE_JUMP_DRAFT_LIMIT -> raw
    raw.isBlank() -> ""
    raw.all { it in '0'..'9' } ->
        raw.toIntOrNull()?.toString() ?: truncatedJumpDraft(raw)
    else -> truncatedJumpDraft(raw)
}

private fun truncatedJumpDraft(raw: String): String {
    val end = PAGE_JUMP_DRAFT_LIMIT - 1
    return raw.take(if (raw[end - 1].isHighSurrogate()) end - 1 else end) + "…"
}

@Composable
internal fun PdfPreviewJumpControls(
    pageCount: Int,
    page: Int = UNTRACKED_PAGE,
    onJump: (String) -> Boolean,
) {
    if (pageCount <= 1) return
    // The focus return survives a page move. The draft belongs only to this page and count,
    // including on saved-state restoration, where rememberSaveable inputs alone aren't checked.
    var restorePage by remember(pageCount) { mutableStateOf<Int?>(null) }
    val triggerFocus = remember(pageCount) { FocusRequester() }
    key(pageCount, page) {
        var expanded by rememberSaveable { mutableStateOf(false) }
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
                    .fillMaxWidth()
                    .focusRequester(triggerFocus)
                    .focusProperties { canFocus = true }
                    .testTag("pdf-preview-jump"),
            ) {
                JumpActionLabel(stringResource(R.string.pdf_preview_jump_open))
            }
            LaunchedEffect(page, restorePage) {
                if (restorePage == page) triggerFocus.requestFocus()
                restorePage = null
            }
        }
    }
}

@Composable
private fun PageJumpInput(pageCount: Int, onJump: (String) -> Boolean, onClose: (String?) -> Unit) {
    var input by rememberSaveable(stateSaver = pageJumpDraftSaver) { mutableStateOf("") }
    var invalid by rememberSaveable { mutableStateOf(false) }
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
            onValueChange = { input = pdfPageJumpSavedDraft(it); invalid = false },
            modifier = Modifier.fillMaxWidth().focusRequester(inputFocus).testTag("pdf-preview-jump-input"),
            label = { Text(stringResource(R.string.pdf_preview_jump_number), Modifier.fillMaxWidth()) },
            singleLine = true,
            isError = invalid,
            supportingText = if (invalid) {
                {
                    Text(
                        stringResource(R.string.pdf_preview_jump_invalid, pageCount),
                        Modifier.fillMaxWidth().testTag("pdf-preview-jump-error")
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            } else null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
        )
        TextButton(onClick = submit, modifier = Modifier.fillMaxWidth().testTag("pdf-preview-jump-go")) {
            JumpActionLabel(stringResource(R.string.pdf_preview_jump_go))
        }
        TextButton(
            onClick = { close(null) },
            modifier = Modifier.fillMaxWidth().testTag("pdf-preview-jump-cancel"),
        ) {
            JumpActionLabel(stringResource(R.string.pdf_preview_jump_cancel))
        }
    }
    LaunchedEffect(Unit) {
        inputFocus.requestFocus()
    }
}

@Composable
private fun JumpActionLabel(label: String) {
    Text(label, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
}
