package dev.junta.firmamobile.ui

import android.content.ContentResolver
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.AfirmaDeliveryResult
import dev.junta.firmamobile.afirma.servlet.AfirmaResultTransport
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveInvocation
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveOutcome
import dev.junta.firmamobile.browser.download.BoundedDocumentCopy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class SavePhase { REVIEW, PICKING, WORKING, FINISHED }

/** Main-thread one-owner state. No certificate provider, signing service or key
 * exists in this path. An outstanding picker cannot be reassigned to a new request. */
internal class NativeAfirmaSaveFlow(
    private val scope: CoroutineScope,
    private val resolver: ContentResolver,
    private val foreground: () -> Boolean,
) {
    internal class Pending(
        val request: AfirmaSaveInvocation,
        val current: () -> Boolean,
        val transport: suspend () -> AfirmaResultTransport,
        val born: Long = android.os.SystemClock.elapsedRealtime(),
    ) {
        var phase by mutableStateOf(SavePhase.REVIEW)
        var outcome by mutableStateOf<AfirmaSaveOutcome?>(null)
        var delivery by mutableStateOf<AfirmaDeliveryResult?>(null)
    }

    var pending by mutableStateOf<Pending?>(null)
        private set
    private var pickerOutstanding = false
    private var job: Job? = null
    val hasPending: Boolean get() = pending != null || pickerOutstanding

    fun offer(request: AfirmaSaveInvocation, current: () -> Boolean,
        transport: suspend () -> AfirmaResultTransport): Boolean {
        if (hasPending || !foreground() || !current()) {
            request.close()
            return false
        }
        pending = Pending(request, current, transport)
        return true
    }

    fun beginPicker(expected: Pending): String? {
        val value = pending?.takeIf { it === expected && it.phase == SavePhase.REVIEW && authorized(it) } ?: return null
        pickerOutstanding = true
        value.phase = SavePhase.PICKING
        return value.request.details.fileName
    }

    fun pickerResult(uri: Uri?, failed: Boolean = false) {
        if (!pickerOutstanding) return
        pickerOutstanding = false
        pending?.takeIf { it.phase == SavePhase.PICKING }?.let {
            val outcome = if (failed || uri != null) AfirmaSaveOutcome.FAILED else AfirmaSaveOutcome.CANCELLED
            complete(it, uri, outcome)
        }
    }

    fun cancelReview(expected: Pending) {
        pending?.takeIf { it === expected && it.phase == SavePhase.REVIEW }?.let { complete(it, null, AfirmaSaveOutcome.CANCELLED) }
    }

    fun onBackground() {
        if (pending?.phase != SavePhase.PICKING) invalidate()
    }

    fun tick() {
        pending?.takeIf { !live(it) }?.let { invalidate() }
    }

    fun invalidate() {
        job?.cancel()
        job = null
        pending?.request?.close()
        pending = null
    }

    private fun live(value: Pending): Boolean =
        pending === value && value.current() &&
            android.os.SystemClock.elapsedRealtime() - value.born in 0..LIFETIME_MS

    private fun authorized(value: Pending): Boolean = live(value) && foreground()

    private fun complete(value: Pending, uri: Uri?, withoutSave: AfirmaSaveOutcome) {
        if (!authorized(value)) { invalidate(); return }
        value.phase = SavePhase.WORKING
        job = scope.launch {
            try {
                value.outcome = if (uri == null) withoutSave else writeSavePayload(resolver, value.request, uri)
                currentCoroutineContext().ensureActive()
                if (!authorized(value)) { invalidate(); return@launch }
                value.delivery = value.request.reply(value.transport, checkNotNull(value.outcome)) { authorized(value) }
                if (live(value)) value.phase = SavePhase.FINISHED
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (live(value)) {
                    value.delivery = AfirmaDeliveryResult.UNCERTAIN
                    value.phase = SavePhase.FINISHED
                }
            } finally { value.request.close() }
        }
    }

    private companion object {
        const val LIFETIME_MS = 300_000L
    }
}

private suspend fun writeSavePayload(
    resolver: ContentResolver, request: AfirmaSaveInvocation, uri: Uri,
): AfirmaSaveOutcome {
    if (uri.scheme != ContentResolver.SCHEME_CONTENT) return AfirmaSaveOutcome.FAILED
    val bytes = request.takePayload()
    return try {
        withContext(Dispatchers.IO) {
            currentCoroutineContext().ensureActive()
            val copyJob = checkNotNull(currentCoroutineContext()[Job])
            val output = resolver.openOutputStream(uri, "wt") ?: error("No destination")
            output.use {
                bytes.inputStream().use { input ->
                    BoundedDocumentCopy.copy(input, it, AfirmaSaveInvocation.MAX_BYTES.toLong(),
                        bytes.size.toLong(), active = { copyJob.isActive })
                }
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
internal fun NativeAfirmaSaveDialog(flow: NativeAfirmaSaveFlow, launch: (String) -> Unit) {
    val pending = flow.pending ?: return
    val details = pending.request.details
    if (pending.phase == SavePhase.PICKING) return
    AlertDialog(
        onDismissRequest = {
            if (pending.phase == SavePhase.REVIEW) flow.cancelReview(pending)
            if (pending.phase == SavePhase.FINISHED && flow.pending === pending) flow.invalidate()
        },
        title = { Text(stringResource(R.string.document_download_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.native_afirma_source, details.sourceOrigin))
                details.destination?.let { Text(stringResource(R.string.native_afirma_destination, it)) }
                Text(details.fileName)
                Text(stringResource(R.string.native_afirma_size, pending.request.dataSize))
                details.title?.let { Text(it) }
                details.description?.let { Text(it) }
                Text(stringResource(savePhaseText(pending)))
                pending.delivery?.let { Text(stringResource(saveDeliveryText(it))) }
            }
        },
        confirmButton = {
            when (pending.phase) {
                SavePhase.REVIEW -> TextButton(onClick = { flow.beginPicker(pending)?.let(launch) }) {
                    Text(stringResource(R.string.document_download_save))
                }
                SavePhase.FINISHED -> TextButton(onClick = { if (flow.pending === pending) flow.invalidate() }) {
                    Text(stringResource(R.string.close))
                }
                else -> Unit
            }
        },
        dismissButton = {
            if (pending.phase == SavePhase.REVIEW) TextButton(onClick = { flow.cancelReview(pending) }) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

private fun savePhaseText(pending: NativeAfirmaSaveFlow.Pending): Int = when (pending.phase) {
    SavePhase.REVIEW -> R.string.afirma_save_review
    SavePhase.PICKING -> R.string.document_download_picking
    SavePhase.WORKING -> R.string.document_download_copying
    SavePhase.FINISHED -> when (pending.outcome) {
        AfirmaSaveOutcome.SAVED -> R.string.document_download_saved
        AfirmaSaveOutcome.CANCELLED -> R.string.afirma_save_cancelled
        else -> R.string.afirma_save_failed
    }
}

private fun saveDeliveryText(delivery: AfirmaDeliveryResult): Int = when (delivery) {
    AfirmaDeliveryResult.ACKNOWLEDGED -> R.string.native_afirma_stored
    AfirmaDeliveryResult.NOT_SENT -> R.string.native_afirma_not_sent
    AfirmaDeliveryResult.UNCERTAIN -> R.string.native_afirma_uncertain
    AfirmaDeliveryResult.REJECTED -> R.string.native_afirma_rejected
}
