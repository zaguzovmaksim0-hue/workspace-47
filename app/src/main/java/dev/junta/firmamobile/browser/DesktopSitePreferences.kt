package dev.junta.firmamobile.browser

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.ProfileId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** One remembered owner; null means no initial navigation is allowed yet. */
internal class DesktopModeStartup(initialMode: Boolean?) {
    var mode by mutableStateOf(initialMode)
        private set
    val ready: Boolean get() = mode != null

    suspend fun prepare(read: suspend () -> Boolean) {
        if (!ready) {
            val savedMode = read()
            currentCoroutineContext().ensureActive()
            // An explicit toggle supersedes the pending read.
            if (!ready) mode = savedMode
        }
    }

    fun toggle(): Boolean = (mode != true).also { mode = it }
}

/**
 * Process-wide FIFO: an accepted toggle outlives the screen and a subsequent
 * recreation reads after it. No SharedPreferences access is performed by callers.
 */
internal class DesktopModeIo(scope: CoroutineScope) {
    private val operations = Channel<() -> Unit>(Channel.UNLIMITED)

    init {
        scope.launch {
            for (operation in operations) operation()
        }
    }

    suspend fun read(operation: () -> Boolean): Boolean {
        val reply = CompletableDeferred<Boolean>()
        try {
            operations.send {
                if (reply.isActive) {
                    reply.complete(runCatching(operation).getOrDefault(false))
                }
            }
            return reply.await()
        } finally {
            // Skip queued reads once their composition has gone away.
            // An already-running SharedPreferences read cannot be interrupted.
            reply.cancel()
        }
    }

    fun write(operation: () -> Unit) {
        operations.trySend {
            // A failed preference write must not strand later queued reads.
            runCatching(operation)
            Unit
        }.getOrThrow()
    }
}

private val desktopModeIo by lazy {
    DesktopModeIo(CoroutineScope(SupervisorJob() + Dispatchers.IO))
}

private fun Context.desktopStorage() =
    applicationContext.getSharedPreferences("desktop_site_v1", Context.MODE_PRIVATE)

/** Browser presentation only; never stores addresses or navigation state. */
internal class DesktopSitePreferences(
    private val readMode: (String) -> Boolean,
    private val writeMode: (String, Boolean) -> Unit,
    private val io: DesktopModeIo,
) {
    constructor(context: Context) : this(
        readMode = { key -> context.desktopStorage().getBoolean(key, false) },
        writeMode = { key, enabled -> context.desktopStorage().edit().putBoolean(key, enabled).apply() },
        io = desktopModeIo,
    )

    fun startup(profileId: ProfileId?, inheritedPopupMode: Boolean? = null): DesktopModeStartup =
        DesktopModeStartup(inheritedPopupMode ?: if (knownKey(profileId) == null) false else null)

    suspend fun initialMode(profileId: ProfileId?, inheritedPopupMode: Boolean? = null): Boolean =
        inheritedPopupMode ?: knownKey(profileId)?.let { key -> io.read { readMode(key) } } ?: false

    fun rememberMode(profileId: ProfileId?, enabled: Boolean, isPopup: Boolean = false) {
        if (isPopup) return
        knownKey(profileId)?.let { key -> io.write { writeMode(key, enabled) } }
    }

    private fun knownKey(profileId: ProfileId?): String? =
        profileId?.takeIf { BuiltInSiteProfiles.runtimeRegistry.profile(it) != null }?.value
}
