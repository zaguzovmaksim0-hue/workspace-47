package dev.junta.firmamobile.ui.assistant

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.junta.firmamobile.R.string as S
import dev.junta.firmamobile.ui.FilterObscuredTouches
import dev.junta.firmamobile.ui.shell.LocalReduceMotion
import dev.junta.firmamobile.ui.theme.LocalFirmaColors
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val STEP_SIZE = 2
private const val STEP_RISE_MS = 180

/** The form's lifetime is the open dialog. A new choice invalidates its old branch immediately. */
private class Wizard(private val tool: AssistantTool) {
    private var fields by mutableStateOf(emptyMap<Int, String>())
    var page by mutableIntStateOf(0)
        private set
    var result by mutableStateOf<Report?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    private val pages get() = tool.activeFields(fields).chunked(STEP_SIZE)
    val pageCount get() = pages.size
    val current get() = pages[page]
    val complete get() = current.all { it.accepts(text(it)) }
    val last get() = page == pages.lastIndex

    fun text(field: InputField): String = fields[field.label].orEmpty()

    fun edit(field: InputField, raw: String) {
        if (!busy) fields = tool.revise(fields, field, raw)
    }

    fun back(dismiss: () -> Unit) {
        when {
            busy -> dismiss()
            result != null -> result = null
            page > 0 -> page--
            else -> dismiss()
        }
    }

    suspend fun advance() {
        if (!complete || busy || result != null) return
        if (!last) {
            page++
        } else {
            busy = true
            val snapshot = fields
            try {
                result = withContext(Dispatchers.Default) { tool.evaluate(snapshot, Instant.now()) } ?: review()
            } finally {
                busy = false
            }
        }
    }
}

@Composable
internal fun AssistantWizard(tool: AssistantTool, onDismiss: () -> Unit, portal: () -> Unit) {
    val state = remember(tool) { Wizard(tool) }
    val properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn, usePlatformDefaultWidth = false)
    Dialog(onDismissRequest = { state.back(onDismiss) }, properties = properties) {
        FilterObscuredTouches()
        Surface(
            modifier = Modifier.imePadding().padding(12.dp).widthIn(max = 520.dp).fillMaxWidth(),
            shape = RoundedCornerShape(26.dp), color = LocalFirmaColors.current.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            key(state.page, state.result) {
                Column(
                    Modifier.verticalScroll(rememberScrollState()).stepRise().padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("assistant-close"),
                    ) { Text(stringResource(S.va_close)) }
                    SectionTitle(tool.title)
                    Muted(S.va_disclaimer)
                    val report = state.result
                    if (report == null) Questions(state) else Findings(report)
                    OutlinedButton(onClick = portal, modifier = action("portal"), enabled = !state.busy) {
                        Text(stringResource(S.va_portal))
                    }
                    if (state.page > 0 || report != null) {
                        TextButton(onClick = { state.back(onDismiss) }, modifier = action("previous")) {
                            Text(stringResource(if (report != null) S.va_edit else S.va_back))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Modifier.stepRise(): Modifier {
    if (LocalReduceMotion.current) return this
    val offset = remember { Animatable(1f) }
    LaunchedEffect(offset) { offset.animateTo(0f, tween(STEP_RISE_MS)) }
    return graphicsLayer { translationY = 8.dp.toPx() * offset.value }
}

@Composable
private fun Questions(state: Wizard) {
    val scope = rememberCoroutineScope()
    val colors = LocalFirmaColors.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(state.pageCount) { index ->
            val color = if (index <= state.page) colors.accentText else colors.border
            Spacer(Modifier.weight(1f).height(5.dp).background(color, RoundedCornerShape(5.dp)))
        }
    }
    Text(
        stringResource(S.va_step, state.page + 1),
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.labelLarge, color = colors.accentText,
    )
    state.current.forEach { field ->
        key(field.label) {
            AnswerField(field, state.text(field)) { state.edit(field, it) }
        }
    }
    val label = when {
        state.busy -> S.va_preparing
        state.last -> S.va_show
        else -> S.va_continue
    }
    Button(
        onClick = { scope.launch { state.advance() } },
        enabled = state.complete && !state.busy,
        modifier = action("next"),
        colors = ButtonDefaults.buttonColors(containerColor = colors.keyOrange, contentColor = colors.keyOrangeInk),
    ) { Text(stringResource(label)) }
}

@Composable
private fun Findings(report: Report) {
    Text(
        stringResource(S.va_result),
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("assistant-result"),
        style = MaterialTheme.typography.titleLarge, color = LocalFirmaColors.current.accentText,
    )
    report.note?.let { Muted(it) }
    report.lines.forEach { line ->
        Column(
            Modifier.fillMaxWidth().background(LocalFirmaColors.current.elevated, RoundedCornerShape(16.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(stringResource(line.label), style = MaterialTheme.typography.titleSmall)
            line.localized?.let { Text(stringResource(it)) }
            if (line.content.isNotEmpty()) {
                val text = if (line.amount) {
                    stringResource(S.va_euros, line.content.replace('.', stringResource(S.va_separator).first()))
                } else {
                    line.content
                }
                Text(text, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
    report.calendar?.let { CalendarSave(it) }
}

internal fun action(tag: String): Modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("assistant-" + tag)
