package dev.junta.firmamobile.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.SecureFlagPolicy
import dev.junta.firmamobile.R
import dev.junta.firmamobile.browser.upload.MAX_TRIM_PERCENT
import dev.junta.firmamobile.browser.upload.PageEdge
import dev.junta.firmamobile.browser.upload.PageReview
import dev.junta.firmamobile.browser.upload.SmartUploadAssistant
import dev.junta.firmamobile.browser.upload.UPLOAD_PAGE_LIMIT
import dev.junta.firmamobile.browser.upload.UploadEditor
import dev.junta.firmamobile.browser.upload.UploadLimit
import dev.junta.firmamobile.browser.upload.UploadPageReview
import dev.junta.firmamobile.browser.upload.UploadProblem
import java.text.NumberFormat
import kotlin.math.roundToInt

private val uploadAction = Modifier.fillMaxWidth().heightIn(min = 48.dp)
private val uploadStatus = Modifier.semantics { liveRegion = LiveRegionMode.Polite }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SmartUploadAssistantSheet(assistant: SmartUploadAssistant) {
    val editor = assistant.current ?: return
    val review = editor.review.current
    key(editor, review?.photo) {
        ModalBottomSheet(
            onDismissRequest = { if (review != null) editor.review.close() else editor.cancel() },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            properties = ModalBottomSheetProperties(securePolicy = SecureFlagPolicy.SecureOn),
        ) {
            FilterObscuredTouches()
            if (review != null) PageReviewPanel.Preview(review)
            Column(
                Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (review == null) {
                    Text(
                        stringResource(R.string.browser_upload_smart_title),
                        Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleLarge,
                    )
                    UploadChoices(editor)
                    UploadFeedback(editor)
                    TextButton(onClick = { editor.cancel() }, modifier = uploadAction) {
                        Text(stringResource(R.string.cancel))
                    }
                } else {
                    PageReviewPanel.Actions(editor.review, review, editor.state.pages.size)
                }
            }
        }
    }
}

@Composable
private fun UploadChoices(editor: UploadEditor) {
    val state = editor.state
    val hasPhotos = state.pages.isNotEmpty()
    if (!hasPhotos) {
        Button(editor::useFile, uploadAction, enabled = !state.busy) {
            Text(stringResource(R.string.browser_upload_smart_file))
        }
        if (editor.canCreate) Text(stringResource(R.string.browser_upload_smart_local))
    } else {
        UploadPages(editor)
    }
    if (editor.canCreate && state.pages.size < UPLOAD_PAGE_LIMIT) {
        OutlinedButton({ editor.camera.take() }, uploadAction, enabled = !state.busy) {
            val label = if (hasPhotos) R.string.browser_upload_smart_camera_more
                else R.string.browser_upload_smart_camera
            Text(stringResource(label))
        }
        OutlinedButton(editor::photos, uploadAction, enabled = !state.busy) {
            val label = if (hasPhotos) R.string.browser_upload_smart_more else R.string.browser_upload_smart_photos
            Text(stringResource(label))
        }
    }
    if (hasPhotos) {
        UploadBudget(editor)
        UploadApproval(editor)
    }
}

@Composable
private fun UploadPages(editor: UploadEditor) {
    Text(stringResource(R.string.browser_upload_smart_review))
    editor.state.pages.forEachIndexed { index, page ->
        key(page) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Image(
                    page.preview.asImageBitmap(),
                    contentDescription = stringResource(R.string.browser_upload_smart_page, index + 1),
                    modifier = Modifier.size(72.dp),
                )
                Column(Modifier.weight(1f)) {
                    OutlinedButton({ editor.review.open(page) }, uploadAction, enabled = !editor.state.busy) {
                        Text(stringResource(R.string.browser_upload_smart_edit, index + 1))
                    }
                    TextButton({ editor.camera.take(page) }, uploadAction, enabled = !editor.state.busy) {
                        Text(stringResource(R.string.browser_upload_smart_retake, index + 1))
                    }
                    TextButton({ editor.remove(page) }, uploadAction, enabled = !editor.state.busy) {
                        Text(stringResource(R.string.browser_upload_smart_remove, index + 1))
                    }
                }
            }
        }
    }
}

@Composable
private fun UploadBudget(editor: UploadEditor) {
    val state = editor.state
    Text(stringResource(R.string.browser_upload_smart_budget))
    Column(Modifier.selectableGroup()) {
        UploadLimit.entries.forEach { limit ->
            val selected = state.limit == limit
            Row(
                uploadAction.selectable(selected, enabled = !state.busy, role = Role.RadioButton) {
                    editor.select(limit)
                },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                RadioButton(selected, onClick = null, enabled = !state.busy)
                Text(stringResource(R.string.browser_upload_smart_mb, limit.megabytes))
            }
        }
    }
}

@Composable
private fun UploadApproval(editor: UploadEditor) {
    val state = editor.state
    val draft = state.draft
    if (draft == null) {
        Button(editor::prepare, uploadAction, enabled = !state.busy && state.limit != null) {
            Text(stringResource(R.string.browser_upload_smart_prepare))
        }
    } else {
        val formatted = NumberFormat.getIntegerInstance(LocalConfiguration.current.locales[0]).format(draft.bytes)
        Text(
            stringResource(R.string.browser_upload_smart_ready, formatted, state.pages.size),
            uploadStatus,
            style = MaterialTheme.typography.bodyLarge,
        )
        Button(editor::attach, uploadAction, enabled = !state.busy) {
            Text(stringResource(R.string.browser_upload_smart_attach))
        }
    }
}

@Composable
private fun UploadFeedback(editor: UploadEditor) {
    val state = editor.state
    if (state.busy) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(stringResource(R.string.browser_upload_smart_working), uploadStatus)
    }
    state.problem?.let {
        Text(uploadIssue(it), uploadStatus, color = MaterialTheme.colorScheme.error)
    }
    if (state.pages.isNotEmpty()) {
        OutlinedButton(editor::useFile, uploadAction, enabled = !state.busy) {
            Text(stringResource(R.string.browser_upload_smart_instead))
        }
    }
}

@Composable
private fun uploadIssue(problem: UploadProblem): String = when (problem) {
    UploadProblem.CameraUnavailable -> stringResource(R.string.browser_upload_smart_camera_unavailable)
    UploadProblem.CameraEmpty -> stringResource(R.string.browser_upload_smart_camera_empty)
    UploadProblem.Unreadable -> stringResource(R.string.browser_upload_smart_unreadable)
    UploadProblem.TooSmall -> stringResource(R.string.browser_upload_smart_small)
    UploadProblem.InputLimit -> stringResource(R.string.browser_upload_smart_large)
    UploadProblem.PageLimit -> stringResource(R.string.browser_upload_smart_pages, UPLOAD_PAGE_LIMIT)
    UploadProblem.PickerUnavailable -> stringResource(R.string.browser_upload_smart_picker)
    UploadProblem.SizeLimit -> stringResource(R.string.browser_upload_smart_size)
    UploadProblem.Processing -> stringResource(R.string.browser_upload_smart_failed)
    UploadProblem.Timeout -> stringResource(R.string.browser_upload_smart_timeout)
    UploadProblem.DocumentLimit -> stringResource(R.string.browser_upload_smart_quota)
}

private const val PREVIEW_HEIGHT_FRACTION = 0.32f
private const val TRIM_INTERIOR_STEPS = 4

private object PageReviewPanel {
    @Composable
    fun Preview(review: PageReview) {
        val label = stringResource(R.string.browser_upload_smart_page, review.position + 1)
        Canvas(
            Modifier.fillMaxWidth().fillMaxHeight(PREVIEW_HEIGHT_FRACTION)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .semantics { contentDescription = label },
        ) {
            drawIntoCanvas { canvas ->
                review.edits.draw(canvas.nativeCanvas, review.source, size.width, size.height)
            }
        }
    }

    @Composable
    fun Actions(tools: UploadPageReview, review: PageReview, count: Int) {
        Text(
            stringResource(R.string.browser_upload_smart_position, review.position + 1, count),
            uploadStatus.semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
        )
        if (count > 1) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val action = Modifier.weight(1f).heightIn(min = 48.dp)
                TextButton({ tools.move(review.position - 1) }, action, enabled = review.position > 0) {
                    Text(stringResource(R.string.browser_upload_smart_earlier))
                }
                TextButton({ tools.move(review.position + 1) }, action, enabled = review.position < count - 1) {
                    Text(stringResource(R.string.browser_upload_smart_later))
                }
            }
        }
        OutlinedButton(tools::turn, uploadAction) {
            Text(stringResource(R.string.browser_upload_smart_rotate))
        }
        Row(
            uploadAction.toggleable(review.edits.contrast, role = Role.Switch) { tools.toggleContrast() },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.browser_upload_smart_contrast), Modifier.weight(1f))
            Switch(review.edits.contrast, onCheckedChange = null)
        }
        Margins(tools, review)
        if (!review.readable) {
            Text(
                stringResource(R.string.browser_upload_smart_overcrop),
                uploadStatus,
                color = MaterialTheme.colorScheme.error,
            )
        }
        TextButton(tools::reset, uploadAction) { Text(stringResource(R.string.browser_upload_smart_reset)) }
        Button({ tools.apply() }, uploadAction, enabled = review.readable) {
            Text(stringResource(R.string.browser_upload_smart_apply))
        }
        TextButton(tools::close, uploadAction) { Text(stringResource(R.string.browser_upload_smart_discard)) }
    }

    @Composable
    private fun Margins(tools: UploadPageReview, review: PageReview) {
        var edge by remember(review.photo) { mutableStateOf(PageEdge.Top) }
        Text(stringResource(R.string.browser_upload_smart_trim))
        FlowRow(
            Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PageEdge.entries.forEach { side ->
                FilterChip(
                    selected = edge == side,
                    onClick = { edge = side },
                    label = { Text(edgeLabel(side)) },
                )
            }
        }
        val amount = review.edits.margins[edge]
        val label = stringResource(R.string.browser_upload_smart_edge, edgeLabel(edge), amount)
        Text(label)
        Slider(
            value = amount.toFloat(),
            onValueChange = { tools.trim(edge, it.roundToInt()) },
            valueRange = 0f..MAX_TRIM_PERCENT.toFloat(),
            steps = TRIM_INTERIOR_STEPS,
            modifier = uploadAction.semantics { contentDescription = label },
        )
    }

    @Composable
    private fun edgeLabel(edge: PageEdge): String = when (edge) {
        PageEdge.Left -> stringResource(R.string.browser_upload_smart_left)
        PageEdge.Top -> stringResource(R.string.browser_upload_smart_top)
        PageEdge.Right -> stringResource(R.string.browser_upload_smart_right)
        PageEdge.Bottom -> stringResource(R.string.browser_upload_smart_bottom)
    }
}
