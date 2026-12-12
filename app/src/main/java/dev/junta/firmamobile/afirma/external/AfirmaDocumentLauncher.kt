package dev.junta.firmamobile.afirma.external

import android.content.Context
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import dev.junta.firmamobile.afirma.servlet.AfirmaFileInput
import dev.junta.firmamobile.afirma.servlet.AfirmaFileTransfer
import dev.junta.firmamobile.afirma.servlet.FileChoice
import dev.junta.firmamobile.afirma.servlet.OpenChoice
import java.io.Closeable
import java.util.UUID

/** The host supplies an epoch-bound return lease only for an app-owned browser document. */
internal fun interface AfirmaFileDeparture {
    fun launch(action: () -> Unit): () -> Unit
}

internal val LocalAfirmaFileDeparture = staticCompositionLocalOf<AfirmaFileDeparture?> { null }

@Composable
internal fun rememberDocumentLauncher(operation: Any, browser: Boolean): AfirmaDocumentLauncher {
    val context = LocalContext.current.applicationContext
    val registry = LocalActivityResultRegistryOwner.current?.activityResultRegistry
    val departure = if (browser) LocalAfirmaFileDeparture.current else null
    // A fresh ticket owns a unique registration. Recomposition never re-launches a lost request.
    val launcher = remember(operation, registry) {
        AfirmaDocumentLauncher(context, registry.takeIf { !browser || departure != null }, departure)
    }
    DisposableEffect(launcher) { onDispose { launcher.close() } }
    return launcher
}

internal class AfirmaDocumentLauncher(
    private val app: Context,
    private val registry: ActivityResultRegistry?,
    private val departure: AfirmaFileDeparture?,
) : Closeable {
    private class Active {
        var registration: ActivityResultLauncher<Unit>? = null
        var finish: (() -> Unit)? = null
    }

    private var active: Active? = null
    private var closed = false

    fun open(input: AfirmaFileInput, token: UUID) {
        if (closed || active != null || !input.launch(token)) return
        start(token, AfirmaOpenDocument(app), OpenChoice.Failed) { input.deliver(token, it) }
    }

    fun create(output: AfirmaFileTransfer, token: UUID) {
        if (closed || active != null || !output.launch(token)) return
        start(token, AfirmaCreateDocument(app, output.output), FileChoice.Failed) { output.deliver(token, it) }
    }

    private fun <T> start(
        token: UUID,
        contract: ActivityResultContract<Unit, T>,
        failed: T,
        deliver: (T) -> Unit,
    ) {
        val mine = Active()
        active = mine
        try {
            val registration = checkNotNull(registry).register("afirma-document-$token", contract) { value ->
                if (release(mine)) deliver(value)
            }
            mine.registration = registration
            if (departure == null) {
                registration.launch(Unit)
            } else {
                val finish = departure.launch { registration.launch(Unit) }
                if (active === mine) mine.finish = finish else finish()
            }
        } catch (_: RuntimeException) {
            if (release(mine)) deliver(failed)
        }
    }

    private fun release(mine: Active): Boolean {
        if (active !== mine) return false
        active = null
        mine.registration?.unregister()
        mine.finish?.invoke()
        return true
    }

    override fun close() {
        closed = true
        active?.let(::release)
    }
}
