package dev.junta.firmamobile.ui.documents

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.FilterObscuredTouches
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.cobrePress
import java.io.Closeable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val operationGate = Mutex()

/** One active operation and one pending result per modal. Never publish a stale worker result. */
internal class DocumentWork(private val scope: CoroutineScope) : Closeable {
    var busy by mutableStateOf(false)
        private set
    var notice by mutableStateOf<Int?>(null)
    private var closed = false
    private val owned = mutableListOf<Closeable>()

    fun <T> run(produce: suspend () -> T, consume: (T) -> Unit) {
        if (busy || closed) return
        busy = true
        notice = null
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var pending: T? = null
            try {
                withContext(Dispatchers.IO) {
                    operationGate.withLock {
                        currentCoroutineContext().ensureActive()
                        pending = produce()
                    }
                }
                currentCoroutineContext().ensureActive()
                check(!closed)
                val result = checkNotNull(pending)
                consume(result)
                pending = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                notice = R.string.dv_unavailable
            } catch (_: OutOfMemoryError) {
                notice = R.string.dv_unavailable
            } catch (_: StackOverflowError) {
                notice = R.string.dv_unavailable
            } finally {
                (pending as? Closeable)?.close()
                busy = false
                if (closed) release()
            }
        }
    }

    fun <T : Closeable> retain(value: T): T = value.also { owned.add(it) }

    fun release(value: Closeable?) {
        if (value != null && owned.remove(value)) value.close()
    }

    override fun close() {
        closed = true
        if (!busy) release()
    }

    private fun release() {
        owned.forEach(Closeable::close)
        owned.clear()
    }
}

@Composable
internal fun rememberDocumentWork(): DocumentWork {
    val scope = rememberCoroutineScope()
    val work = remember(scope) { DocumentWork(scope) }
    DisposableEffect(work) { onDispose(work::close) }
    return work
}

@Composable
internal fun DocumentWindow(
    title: Int,
    work: DocumentWork,
    close: () -> Unit,
    stage: Any?,
    content: @Composable () -> Unit,
) {
    Dialog(
        onDismissRequest = close,
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn, usePlatformDefaultWidth = false),
    ) {
        FilterObscuredTouches()
        Surface(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            shape = RoundedCornerShape(28.dp),
            color = Firma.surface,
            contentColor = JuntaInk,
        ) {
            val scroll = rememberScrollState()
            LaunchedEffect(stage) { scroll.scrollTo(0) }
            Column(
                Modifier.verticalScroll(scroll).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    stringResource(title),
                    Modifier.semantics { heading() },
                    style = MaterialTheme.typography.headlineSmall,
                )
                content()
                val status = if (work.busy) R.string.dv_loading else work.notice
                if (status != null) {
                    Text(
                        stringResource(status),
                        Modifier.fillMaxWidth().background(Firma.elevated, RoundedCornerShape(16.dp))
                            .padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                TextButton(onClick = close, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.close))
                }
            }
        }
    }
}

@Composable
internal fun documentButtonColors() = ButtonDefaults.buttonColors(
    containerColor = Firma.keyOrange,
    contentColor = Firma.keyOrangeInk,
)

@Composable
internal fun DocumentNote(message: String) {
    Text(
        message,
        modifier = Modifier.fillMaxWidth().background(Firma.accentSoft, RoundedCornerShape(18.dp)).padding(14.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = JuntaInk,
    )
}

private class LocalCreate(mime: String) : ActivityResultContracts.CreateDocument(mime) {
    override fun createIntent(context: Context, input: String): Intent =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

@Composable
internal fun ExportDocument(
    artifact: DocumentArtifact,
    sources: List<Uri>,
    work: DocumentWork,
    authorize: () -> Unit = {},
    saved: (Uri) -> Unit = {},
) {
    val context = LocalContext.current
    var pending by remember(artifact) { mutableStateOf(false) }
    val contract = remember(artifact) { LocalCreate(artifact.mime) }
    val launcher = rememberLauncherForActivityResult(contract) { uri ->
        if (pending && uri != null) {
            work.run(
                produce = { artifact.export(context, uri, sources, authorize) },
                consume = {
                    work.notice = R.string.dv_saved
                    saved(uri)
                },
            )
        }
        pending = false
    }
    Button(
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).cobrePress(),
        colors = documentButtonColors(),
        enabled = !pending && !work.busy,
        onClick = {
            if (!pending && !work.busy) {
                pending = true
                runCatching { launcher.launch(artifact.name) }.onFailure {
                    pending = false
                    work.notice = R.string.dv_unavailable
                }
            }
        },
    ) { Text(stringResource(R.string.dv_save)) }
}
