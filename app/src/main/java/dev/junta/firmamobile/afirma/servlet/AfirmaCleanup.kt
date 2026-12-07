package dev.junta.firmamobile.afirma.servlet

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Enter the cleanup even when the parent is already cancelled; DEFAULT launch may skip its body. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun CoroutineScope.launchAfirmaCleanup(cleanup: () -> Unit) {
    launch(start = CoroutineStart.ATOMIC) {
        withContext(NonCancellable) { cleanup() }
    }
}
