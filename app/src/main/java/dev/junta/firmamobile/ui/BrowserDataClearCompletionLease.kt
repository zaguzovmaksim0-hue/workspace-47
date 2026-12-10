package dev.junta.firmamobile.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.junta.firmamobile.profile.ProfileId
import java.util.concurrent.atomic.AtomicReference

internal class BrowserDataClearCompletionLease<T> {
    internal class Request<T> internal constructor(
        val owner: T,
    )

    private val activeRequest = AtomicReference<Request<T>?>(null)

    fun begin(owner: T): Request<T> {
        val request = Request(owner)
        activeRequest.set(request)
        return request
    }

    fun consume(request: Request<T>): Boolean =
        activeRequest.compareAndSet(request, null)

    fun invalidate() {
        activeRequest.set(null)
    }
}

internal class BrowserClearState(initialClientAuthPreparing: Boolean = false) {
    val sessionDataClearLease = BrowserDataClearCompletionLease<ProfileId?>()
    val clientAuthSessionPrepareLease = BrowserDataClearCompletionLease<ProfileId?>()
    val globalDataClearLease = BrowserDataClearCompletionLease<Any>()
    val siteDataClearLease = BrowserDataClearCompletionLease<Unit>()

    var sessionExitInProgress by mutableStateOf(false)
    var globalClearInProgress by mutableStateOf(false)
    var siteClearInProgress by mutableStateOf(false)
    var clientAuthPreparing by mutableStateOf(initialClientAuthPreparing)

    fun tryBeginSessionClear(serviceId: ProfileId?): BrowserDataClearCompletionLease.Request<ProfileId?>? {
        if (sessionExitInProgress) return null
        sessionExitInProgress = true
        return sessionDataClearLease.begin(serviceId)
    }

    fun invalidateSessionClear() {
        sessionDataClearLease.invalidate()
        sessionExitInProgress = false
    }

    fun invalidateGlobalClear() {
        globalDataClearLease.invalidate()
        globalClearInProgress = false
    }

    fun invalidateSiteClear() {
        siteDataClearLease.invalidate()
        siteClearInProgress = false
    }

    fun invalidateClientAuthPreparation() {
        clientAuthSessionPrepareLease.invalidate()
        clientAuthPreparing = false
    }

    fun invalidateAll() {
        invalidateSessionClear()
        invalidateGlobalClear()
        invalidateSiteClear()
        invalidateClientAuthPreparation()
    }
}
