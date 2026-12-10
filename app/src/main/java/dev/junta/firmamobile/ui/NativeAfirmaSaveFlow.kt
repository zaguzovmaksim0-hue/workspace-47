package dev.junta.firmamobile.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.AfirmaDeliveryResult
import dev.junta.firmamobile.afirma.servlet.AfirmaResultTransport
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveInvocation
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveOutcome
import dev.junta.firmamobile.browser.download.BoundedDocumentCopy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

internal data class SavePickerInput(val fileName: String, val mimeType: String)

internal class AfirmaSaveDocumentContract : ActivityResultContract<SavePickerInput, Uri?>() {
    override fun createIntent(context: Context, input: SavePickerInput): Intent =
        Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType(input.mimeType).putExtra(Intent.EXTRA_TITLE, input.fileName)

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        intent?.data.takeIf { resultCode == Activity.RESULT_OK }
}

/** Activity-wide ownership. Persist only an opaque token and phase; no URI, filename,
 * origin, document or owner. The transient owner is detached on invalidation. */
internal class SavePickerLedger(private val state: MutableState<String?>) {
    private var owner by mutableStateOf<NativeAfirmaSaveFlow?>(null)
    // Transient only: process recreation restores the opaque marker, never the filename.
    var selectedName by mutableStateOf<String?>(null)
        private set
    val outstanding: Boolean get() = state.value?.startsWith("picker:") == true
    val busy: Boolean get() = state.value != null
    val interrupted: Boolean get() = state.value?.startsWith("write:") == true && owner == null
    val token: String? get() = state.value?.substringAfter(':')

    fun restore(marker: String?) {
        check(owner == null)
        state.value = marker?.takeIf { MARKER.matches(it) }
        selectedName = null
    }

    fun begin(token: String, flow: NativeAfirmaSaveFlow) {
        check(!busy)
        owner = flow
        state.value = "picker:$token"
    }

    fun received() {
        check(outstanding)
        state.value = "write:${checkNotNull(token)}"
    }

    fun deliver(uri: Uri?) {
        if (outstanding) owner?.pickerResult(uri) ?: received()
    }

    fun rememberSelection(flow: NativeAfirmaSaveFlow, name: String?) {
        if (owner === flow) selectedName = name
    }

    fun release(flow: NativeAfirmaSaveFlow) {
        if (owner === flow) owner = null
    }

    fun invalidateOwner() { owner?.invalidate() }

    fun clear() {
        owner = null
        state.value = null
        selectedName = null
    }

    fun dismissInterrupted() {
        if (interrupted) clear()
    }

    private companion object {
        val MARKER = Regex("(picker|write):[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    }
}

internal class AfirmaSavePickerHost(val ledger: SavePickerLedger, val launch: (SavePickerInput) -> Unit)
internal val LocalAfirmaSavePickerHost = staticCompositionLocalOf<AfirmaSavePickerHost?> { null }

/** Standalone browser previews/tests without an Activity host. Production uses MainActivity's stable registry. */
@Composable
internal fun rememberLocalAfirmaSavePickerHost(): AfirmaSavePickerHost {
    val state = rememberSaveable { mutableStateOf<String?>(null) }
    val ledger = remember { SavePickerLedger(state) }
    val contract = remember { AfirmaSaveDocumentContract() }
    val launcher = rememberLauncherForActivityResult(contract, onResult = ledger::deliver)
    return remember(ledger, launcher) { AfirmaSavePickerHost(ledger) { launcher.launch(it) } }
}

internal enum class SavePhase { REVIEW, PICKING, WORKING, FINISHED }

internal class SaveExecution(
    val now: () -> Long = android.os.SystemClock::elapsedRealtime,
    val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
)

/** Main-thread one-owner state. No certificate provider, signing service or key
 * exists in this path. An outstanding picker cannot be reassigned to a new request. */
@Suppress("TooManyFunctions")
internal class NativeAfirmaSaveFlow(
    private val scope: CoroutineScope,
    private val destination: AfirmaSaveDestination,
    private val ledger: SavePickerLedger,
    private val awaitForeground: suspend () -> Unit,
    private val execution: SaveExecution = SaveExecution(),
    private val foreground: () -> Boolean,
) {
    internal class Pending(
        val request: AfirmaSaveInvocation,
        val current: () -> Boolean,
        val transport: suspend () -> AfirmaResultTransport,
        val onRelease: () -> Unit,
        val born: Long,
        val token: String = UUID.randomUUID().toString(),
    ) {
        var phase by mutableStateOf(SavePhase.REVIEW)
        var outcome by mutableStateOf<AfirmaSaveOutcome?>(null)
        var delivery by mutableStateOf<AfirmaDeliveryResult?>(null)
        var selectedName by mutableStateOf<String?>(null)

        fun isLive(owner: Pending?, now: Long): Boolean =
            owner === this && current() && now - born in 0..LIFETIME_MS

        private var released = false

        fun release() {
            if (!released) {
                released = true
                request.close()
                onRelease()
            }
        }

        fun finish(ledger: SavePickerLedger) {
            if (ledger.token == token) ledger.clear()
            phase = SavePhase.FINISHED
        }
    }

    var pending by mutableStateOf<Pending?>(null)
        private set
    private var job: Job? = null
    val hasPending: Boolean get() = pending != null || ledger.busy
    fun offer(request: AfirmaSaveInvocation, current: () -> Boolean,
        onRelease: () -> Unit = {}, transport: suspend () -> AfirmaResultTransport): Boolean {
        if (hasPending || !foreground() || !current()) {
            request.close()
            return false
        }
        pending = Pending(request, current, transport, onRelease, execution.now())
        return true
    }

    fun beginPicker(expected: Pending): SavePickerInput? {
        val value = pending?.takeIf {
            !ledger.busy && it === expected && it.phase == SavePhase.REVIEW && authorized(it)
        } ?: return null
        ledger.begin(value.token, this)
        value.phase = SavePhase.PICKING
        return SavePickerInput(value.request.details.fileName, value.request.details.mimeType)
    }

    fun launchPicker(expected: Pending, launch: (SavePickerInput) -> Unit): Boolean {
        val input = beginPicker(expected) ?: return false
        try {
            launch(input)
        } catch (_: ActivityNotFoundException) {
            pickerResult(null, failed = true)
        } catch (_: SecurityException) {
            pickerResult(null, failed = true)
        } catch (_: IllegalStateException) {
            pickerResult(null, failed = true)
        }
        return pending === expected && expected.phase == SavePhase.PICKING && ledger.outstanding
    }

    fun pickerResult(uri: Uri?, failed: Boolean = false) {
        val owner = pending?.takeIf {
            ledger.outstanding && it.phase == SavePhase.PICKING && it.token == ledger.token
        } ?: return
        ledger.received()
        if (!owner.isLive(pending, execution.now())) {
            invalidate()
            return
        }
        val outcome = if (failed || uri != null) AfirmaSaveOutcome.FAILED else AfirmaSaveOutcome.CANCELLED
        complete(owner, uri, outcome, fromPicker = true)
    }

    fun cancelReview(expected: Pending) {
        pending?.takeIf { it === expected && it.phase == SavePhase.REVIEW }?.let {
            complete(it, null, AfirmaSaveOutcome.CANCELLED)
        }
    }

    fun onBackground(expectedReturn: Boolean) {
        if (!expectedReturn || pending?.phase != SavePhase.PICKING) invalidate()
    }

    fun tick() {
        pending?.takeIf { !it.isLive(pending, execution.now()) }?.let { invalidate() }
    }

    fun invalidate() {
        job?.cancel()
        job = null
        pending?.release()
        pending = null
        ledger.release(this)
    }

    private fun authorized(value: Pending): Boolean = value.isLive(pending, execution.now()) && foreground()

    private fun complete(value: Pending, uri: Uri?, withoutSave: AfirmaSaveOutcome, fromPicker: Boolean = false) {
        if (!value.isLive(pending, execution.now()) || !fromPicker && !foreground()) { invalidate(); return }
        value.phase = SavePhase.WORKING
        job = scope.launch {
            try {
                if (fromPicker) awaitForeground()
                if (!authorized(value)) { invalidate(); return@launch }
                value.outcome = if (uri == null) withoutSave else saveToDestination(value, uri)
                currentCoroutineContext().ensureActive()
                if (!authorized(value)) { invalidate(); return@launch }
                value.delivery = value.request.reply(value.transport, checkNotNull(value.outcome)) { authorized(value) }
                if (value.isLive(pending, execution.now())) value.finish(ledger)
            } catch (cancelled: CancellationException) {
                if (pending === value) invalidate()
                throw cancelled
            } catch (_: Exception) {
                if (value.isLive(pending, execution.now())) {
                    value.delivery = AfirmaDeliveryResult.UNCERTAIN
                    value.finish(ledger)
                }
            } finally { value.release() }
        }
    }

    private suspend fun saveToDestination(value: Pending, uri: Uri): AfirmaSaveOutcome {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return AfirmaSaveOutcome.FAILED
        val name = withContext(execution.ioDispatcher) { destination.displayName(uri) }
        return if (!authorized(value)) AfirmaSaveOutcome.FAILED else {
            value.selectedName = name
            ledger.rememberSelection(this, name)
            writeSavePayload(destination, value.request, uri, execution.ioDispatcher)
        }
    }

    private companion object {
        const val LIFETIME_MS = 300_000L
    }
}

private suspend fun writeSavePayload(
    destination: AfirmaSaveDestination, request: AfirmaSaveInvocation, uri: Uri, dispatcher: CoroutineDispatcher,
): AfirmaSaveOutcome {
    if (uri.scheme != ContentResolver.SCHEME_CONTENT) return AfirmaSaveOutcome.FAILED
    val bytes = request.takePayload()
    return try {
        withContext(dispatcher) {
            currentCoroutineContext().ensureActive()
            val copyJob = checkNotNull(currentCoroutineContext()[Job])
            val output = destination.open(uri) ?: error("No destination")
            output.use {
                bytes.inputStream().use { input ->
                    BoundedDocumentCopy.copy(input, it, AfirmaSaveInvocation.MAX_BYTES.toLong(),
                        bytes.size.toLong(), active = { copyJob.isActive })
                }
                currentCoroutineContext().ensureActive()
                it.flush()
            }
            currentCoroutineContext().ensureActive()
            AfirmaSaveOutcome.SAVED
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        AfirmaSaveOutcome.FAILED
    } finally { bytes.fill(0) }
}

@Composable
internal fun AfirmaSavePickerNotice(ledger: SavePickerLedger) {
    if (!ledger.interrupted) return
    AccessibleConsentDialog(
        onDismissRequest = ledger::dismissInterrupted,
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text(AnnotatedString(stringResource(R.string.document_download_title)), Modifier.fillMaxWidth()) },
        text = {
            Text(
                AnnotatedString(stringResource(R.string.afirma_save_interrupted)),
                Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
            )
            SaveSelectedName(ledger.selectedName)
        },
        confirmButton = {
            TextButton(
                onClick = ledger::dismissInterrupted,
                modifier = consentActionModifier(Modifier.testTag("afirma-save-interrupted-close")),
            ) {
                Text(AnnotatedString(stringResource(R.string.close)),
                    modifier = if (compactConsentLayout()) Modifier.fillMaxWidth() else Modifier,
                    textAlign = TextAlign.Center, softWrap = true)
            }
        },
        dismissButton = {},
    )
}

@Composable
internal fun NativeAfirmaSaveDialog(flow: NativeAfirmaSaveFlow, launch: (SavePickerInput) -> Unit) {
    val pending = flow.pending ?: return
    if (pending.phase == SavePhase.PICKING) return
    val confirmArmed = rememberConsentArmed(pending.token)
    val confirm: @Composable () -> Unit = {
        when (pending.phase) {
            SavePhase.REVIEW -> TextButton(
                onClick = { flow.launchPicker(pending, launch) },
                enabled = confirmArmed,
                modifier = consentActionModifier(Modifier.testTag("afirma-save-confirm")),
            ) {
                ConsentActionLabel(stringResource(R.string.document_download_save))
            }
            SavePhase.FINISHED -> TextButton(
                onClick = { if (flow.pending === pending) flow.invalidate() },
                modifier = consentActionModifier(Modifier.testTag("afirma-save-return")),
            ) {
                ConsentActionLabel(stringResource(R.string.wave19_save_return))
            }
            else -> Unit
        }
    }
    val dismiss: @Composable () -> Unit = {
        if (pending.phase == SavePhase.REVIEW) {
            TextButton(
                onClick = { flow.cancelReview(pending) },
                modifier = consentActionModifier(Modifier.testTag("afirma-save-cancel")),
            ) {
                ConsentActionLabel(stringResource(R.string.cancel))
            }
        }
    }
    AccessibleConsentDialog(
        onDismissRequest = {
            if (pending.phase == SavePhase.REVIEW) flow.cancelReview(pending)
            if (pending.phase == SavePhase.FINISHED && flow.pending === pending) flow.invalidate()
        },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        bodyModifier = Modifier.fillMaxWidth(),
        title = {
            Text(
                stringResource(R.string.document_download_title),
                Modifier.fillMaxWidth().semantics { heading() },
            )
        },
        text = {
            FilterObscuredTouches()
            key(pending.token, pending.phase) { SaveRequestSummary(pending) }
        },
        confirmButton = confirm,
        dismissButton = dismiss,
    )
}

@Composable
private fun SaveRequestSummary(pending: NativeAfirmaSaveFlow.Pending) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (pending.phase) {
            SavePhase.REVIEW -> SaveReview(pending)
            SavePhase.WORKING -> {
                Text(stringResource(R.string.wave19_save_working),
                    Modifier.fillMaxWidth().testTag("afirma-save-working")
                    .semantics { liveRegion = LiveRegionMode.Polite })
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().testTag("afirma-save-progress"))
            }
            SavePhase.FINISHED -> SaveFinished(pending)
            SavePhase.PICKING -> Unit
        }
    }
}

@Composable
private fun SaveReview(pending: NativeAfirmaSaveFlow.Pending) {
    val details = pending.request.details
    Text(stringResource(R.string.afirma_save_suggested_name, details.fileName), Modifier.fillMaxWidth())
    Text(stringResource(R.string.wave19_save_location), Modifier.fillMaxWidth())
    Text(stringResource(R.string.native_afirma_source, details.sourceOrigin), Modifier.fillMaxWidth())
    details.destination?.let { Text(stringResource(R.string.native_afirma_destination, it), Modifier.fillMaxWidth()) }
    Text(stringResource(R.string.afirma_save_review), Modifier.fillMaxWidth())
    var expanded by remember(pending.token) { mutableStateOf(false) }
    TextButton(
        onClick = { expanded = !expanded },
        modifier = Modifier.fillMaxWidth().testTag("afirma-save-details-toggle"),
    ) {
        ConsentActionLabel(stringResource(
            if (expanded) R.string.wave19_save_hide_details else R.string.wave19_save_show_details,
        ))
    }
    if (expanded) {
        Column(
            Modifier.fillMaxWidth().testTag("afirma-save-details"),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(stringResource(R.string.native_afirma_size, pending.request.dataSize), Modifier.fillMaxWidth())
            details.title?.let { Text(it, Modifier.fillMaxWidth(), softWrap = true) }
            details.description?.let { Text(it, Modifier.fillMaxWidth(), softWrap = true) }
        }
    }
}

@Composable
private fun SaveFinished(pending: NativeAfirmaSaveFlow.Pending) {
    Text(stringResource(R.string.wave19_save_local_heading),
        Modifier.fillMaxWidth().semantics { heading() },
        style = MaterialTheme.typography.titleMedium)
    Text(
        stringResource(saveOutcomeText(pending.outcome)),
        Modifier.fillMaxWidth().testTag("afirma-save-local-status")
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
    val name = pending.selectedName
    if (pending.outcome == AfirmaSaveOutcome.SAVED && name != null) {
        Text(stringResource(R.string.wave19_save_saved_name, name), Modifier.fillMaxWidth())
    } else if (pending.outcome != AfirmaSaveOutcome.CANCELLED || name != null) {
        SaveSelectedName(name)
    }
    Text(stringResource(R.string.wave19_save_portal_heading),
        Modifier.fillMaxWidth().semantics { heading() },
        style = MaterialTheme.typography.titleMedium)
    Text(
        stringResource(saveDeliveryText(pending.delivery, pending.request.replyEndpoint != null)),
        Modifier.fillMaxWidth().testTag("afirma-save-portal-status")
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
    Text(stringResource(R.string.wave19_save_next_step), Modifier.fillMaxWidth())
}

@Composable
private fun SaveSelectedName(name: String?) {
    Text(AnnotatedString(if (name == null) stringResource(R.string.afirma_save_selected_name_unavailable)
        else stringResource(R.string.afirma_save_selected_name, name)),
        Modifier.fillMaxWidth())
}

internal fun saveOutcomeText(outcome: AfirmaSaveOutcome?): Int = when (outcome) {
    AfirmaSaveOutcome.SAVED -> R.string.wave19_save_saved
    AfirmaSaveOutcome.CANCELLED -> R.string.afirma_save_cancelled
    AfirmaSaveOutcome.FAILED -> R.string.afirma_save_failed
    null -> R.string.wave19_save_unknown
}

internal fun saveDeliveryText(delivery: AfirmaDeliveryResult?, expectsReply: Boolean): Int = when (delivery) {
    AfirmaDeliveryResult.ACKNOWLEDGED -> R.string.native_afirma_stored
    AfirmaDeliveryResult.HANDED_TO_PAGE -> R.string.afirma_save_handed_to_page
    AfirmaDeliveryResult.NOT_SENT -> R.string.wave19_save_not_sent
    AfirmaDeliveryResult.UNCERTAIN -> R.string.wave19_save_uncertain
    AfirmaDeliveryResult.REJECTED -> R.string.native_afirma_rejected
    null -> if (expectsReply) R.string.wave19_save_uncertain else R.string.wave19_save_no_reply
}
