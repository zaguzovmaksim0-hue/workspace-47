package dev.junta.firmamobile.browser

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.junta.firmamobile.R
import dev.junta.firmamobile.browser.download.CookieLookup
import dev.junta.firmamobile.profile.ProfileId
import java.util.UUID

/**
 * One-shot root replacement authority, issued only for a confirmed TLS transition.
 * A fresh root receives a fresh native-cookie access identity; the dirty cleanup
 * marker and the consented shared jar remain intact across the transition.
 */
internal class CookieRootHandoff internal constructor(
    internal val source: SessionThirdPartyCookies,
    internal val destination: String?,
    internal val expected: () -> Boolean,
) {
    internal val gapId: UUID = UUID.randomUUID()
    internal var retired = false
        private set

    internal fun markRetired() { retired = true }
    fun cancel() = CompatibilityCookieJar.ownership.cancel(this)
}

/** One process-wide UI-thread owner and generation for all shared-cookie deletion. */
private object CompatibilityCookieJar {
    private const val CLEANUP_TIMEOUT_MS = 15_000L
    private var storage = CompatibilityCleanupStorage()
    private val views = mutableSetOf<SessionThirdPartyCookies>()
    var ownership = CookieRootHandoffCoordinator { candidate ->
        views.any { it !== candidate && it.acceptanceEnabled }
    }
        private set
    val admission get() = ownership.admission
    private var destructionUncertain = false
    private var gate = CookieCleanupGeneration()
    private val owner get() = ownership.owner
    private val waiters = mutableListOf<(Boolean) -> Unit>()

    private val bindApplicationProcess: (Context) -> Unit = { context ->
        val app = context.applicationContext ?: context
        if (!storage.isBoundTo(app)) {
            storage = CompatibilityCleanupStorage()
            views.clear()
            ownership = CookieRootHandoffCoordinator { candidate ->
                views.any { it !== candidate && it.acceptanceEnabled }
            }
            destructionUncertain = false
            gate = CookieCleanupGeneration()
            waiters.clear()
        }
    }

    fun register(session: SessionThirdPartyCookies, context: Context, handoff: CookieRootHandoff?) {
        bindApplicationProcess(context)
        views.forEach { it.invalidatePending() }
        views.add(session)
        if (!storage.initialized) {
            if (storage.initialize(context)) {
                gate.requireRecovery()
                transaction(context, {})
            }
        } else if (owner != null && owner !== session.root && !ownership.complete(session, handoff)) {
            owner?.reset(close = true)
        }
        // Native third-party acceptance starts false before registration;
        // only a consumed authorized handoff can enable a fresh root.
    }

    fun unregister(session: SessionThirdPartyCookies) { views.remove(session) }

    fun available(session: SessionThirdPartyCookies): Boolean =
        admission.admitted && admission.isAllowed && storage.available && (owner == null || owner === session) &&
            (owner === session || views.all { it === session })

    fun acquire(session: SessionThirdPartyCookies): Boolean {
        if (!available(session) || !gate.acquire { storage.markDirty(true) }) return false
        ownership.adopt(session)
        return true
    }

    fun admitTransition(session: SessionThirdPartyCookies): Boolean =
        admission.isAllowed && session in views && !ownership.isRetired(session.root) &&
            (owner == null || owner === session.root)

    fun afterCleanup(callback: (Boolean) -> Unit) {
        if (gate.active) waiters.add(callback) else callback(admission.isAllowed)
    }

    fun transaction(
        context: Context,
        completed: (Boolean) -> Unit,
        forceCookiePurge: Boolean = false,
        work: ((Boolean) -> Unit) -> Unit = { it(true) },
    ) {
        bindApplicationProcess(context)
        if (storage.initialize(context)) gate.requireRecovery()
        val token = gate.begin()
        if (token == null) {
            completed(false)
            return
        }
        admission.setAllowed(false)
        val markerRequired = gate.dirty
        val purgeRequired = markerRequired || forceCookiePurge
        ownership.clear()
        val handler = Handler(Looper.getMainLooper())
        val report = CleanupReport(completed)
        val watchdog = Runnable { onTimeout(context, token, report) }
        handler.postDelayed(watchdog, CLEANUP_TIMEOUT_MS)
        CookieCleanupSequence(
            gate = gate,
            token = token,
            purgeRequired = purgeRequired,
            purge = { callback -> SiteDataCleaner().compatibility.clearCompatibilityCookies(callback) },
            work = work,
            settle = { outcome ->
                handler.removeCallbacks(watchdog)
                settle(context, token, markerRequired, outcome, report)
            },
        ).start(::quiesce)
    }

    private fun quiesce(completed: (Boolean) -> Unit) {
        // Retire every loaded view before deleting shared cookies. No network
        // operations are admitted while the asynchronous destruction unwinds.
        val retired = views.toList().filter { it.prepareForCleanup() }
        Handler(Looper.getMainLooper()).post {
            val destroyed = retired.map { it.retirementActions.destroyRetiredView() }.all { it }
            destructionUncertain = destructionUncertain || !destroyed
            completed(!destructionUncertain)
        }
    }

    private fun onTimeout(context: Context, token: Long, report: CleanupReport) {
        if (!gate.isCurrent(token)) return
        // Never start a second deletion while the timed-out callback might
        // still mutate the jar. Late completion may safely release this lease.
        context.notifyCookieCleanupFailure()
        report.complete(false)
        val callbacks = waiters.toList()
        waiters.clear()
        callbacks.forEach { it(false) }
    }

    private fun settle(
        context: Context,
        token: Long,
        purgeRequired: Boolean,
        outcome: CookieCleanupOutcome,
        report: CleanupReport,
    ) {
        // Clearing the marker after verified deletion uses non-blocking apply();
        // if the async write fails or the process dies early, the stale dirty bit
        // conservatively triggers recovery again on next process start.
        val markerUpdated = !purgeRequired || (outcome.safe && storage.markDirty(false))
        val safe = outcome.safe && !destructionUncertain
        if (!gate.finish(token, safe)) return
        admission.setAllowed(safe)
        if (!safe) context.notifyCookieCleanupFailure()
        else if (!markerUpdated) {
            Toast.makeText(context, R.string.browser_cookie_enable_failed, Toast.LENGTH_LONG).show()
        }
        val callbacks = waiters.toList()
        waiters.clear()
        report.complete(outcome.completed && safe && markerUpdated)
        callbacks.forEach { it(safe && admission.isAllowed && gate.generation == token) }
    }

    private class CleanupReport(private val callback: (Boolean) -> Unit) {
        private var delivered = false

        fun complete(success: Boolean) {
            if (!delivered) {
                delivered = true
                callback(success)
            }
        }
    }
}

/** UI-thread-only root ownership and one-shot replacement authority. */
private class CookieRootHandoffCoordinator(
    private val otherAcceptingView: (SessionThirdPartyCookies) -> Boolean,
) {
    val admission = CookieNetworkAdmission()
    var owner: SessionThirdPartyCookies? = null
        private set
    private var pending: CookieRootHandoff? = null

    fun adopt(session: SessionThirdPartyCookies) {
        owner = session
        admission.restrictTo(session.sessionId)
    }

    fun clear() {
        owner = null
        pending = null
        admission.restrictTo(null)
    }

    fun begin(
        session: SessionThirdPartyCookies,
        destination: String?,
        expected: () -> Boolean,
    ): CookieRootHandoff? {
        val eligible = owner === session && session.enabled && !session.rendererGone && admission.isAllowed
        if (!eligible || pending != null || otherAcceptingView(session)) return null
        return CookieRootHandoff(session, destination, expected).also { token ->
            pending = token
            Handler(Looper.getMainLooper()).postDelayed({ token.cancel() }, HANDOFF_TIMEOUT_MS)
        }
    }

    private fun isCurrent(token: CookieRootHandoff): Boolean {
        val ownsSource = pending === token && owner === token.source
        return ownsSource && !token.source.rendererGone && token.expected() &&
            admission.isAllowed && !otherAcceptingView(token.source)
    }

    fun retire(session: SessionThirdPartyCookies, token: CookieRootHandoff?): Boolean {
        if (token == null || token.source !== session || !isCurrent(token)) return false
        return if (token.retired) true else {
            // Deny the outgoing owner native cookie IO even before its renderer stops.
            admission.restrictTo(token.gapId)
            session.retirementActions.retire().also { if (it) token.markRetired() }
        }
    }

    fun isRetired(session: SessionThirdPartyCookies): Boolean =
        pending?.let { it.source === session && it.retired } == true && owner === session

    fun cancel(token: CookieRootHandoff) {
        if (pending === token) {
            pending = null
            token.source.reset(close = true)
        }
    }

    fun complete(session: SessionThirdPartyCookies, token: CookieRootHandoff?): Boolean {
        if (token == null || !token.retired || session.root !== session) return false
        return isCurrent(token) && session.retirementActions.accept(token).also { accepted ->
            if (accepted) {
                pending = null
                adopt(session)
                token.source.retirementActions.finish()
            }
        }
    }

    private companion object {
        const val HANDOFF_TIMEOUT_MS = 15_000L
    }
}

internal class SessionThirdPartyCookies(
    private val view: TrustedJuntaWebView,
    parent: SessionThirdPartyCookies? = null,
    handoff: CookieRootHandoff? = null,
    private val cookieAcceptance: (android.webkit.WebView, Boolean) -> Unit = { target, accept ->
        CookieManager.getInstance().setAcceptThirdPartyCookies(target, accept)
    },
) {
    internal val root: SessionThirdPartyCookies = parent?.root ?: this
    private val ownerId = UUID.randomUUID()
    internal val sessionId: UUID get() = root.ownerId
    @Volatile private var nativeLease = NativeCookieLease(sessionId)
    private var policy by mutableStateOf(SessionThirdPartyCookiePolicy(ownerId))
    private val appContext = view.context.applicationContext
    private var portalScope: CookiePortalFlow? = null
    private var currentOrigin: CookiePortalOrigin? = null
    internal var profileHint: ProfileId? = null
    private var popupStart = false
    private var handoffDestination: String? = null
    internal var restartUrl: String? = null
        private set

    internal val rendererGone: Boolean get() = view.rendererGone

    /**
     * Called on the UI thread before an admitted main-frame request, with a
     * page-start fallback for POST/legacy callbacks Chromium does not expose.
     * Only a pre-dispatch GET may be restarted after verified jar cleanup.
     */
    fun admitTopLevelNavigation(
        url: String,
        redirect: Boolean = false,
        restartable: Boolean = false,
        verifiedTlsContinuation: Boolean = false,
    ): Boolean {
        if (view.isCookieRetired || view.isNativeReleased || !CompatibilityCookieJar.admission.isAllowed) return false
        return when {
            requiresReplacement -> false
            !root.enabled -> true
            url == "about:blank" && popupStart -> true
            else -> {
                val target = PublicBrowserAddress.parseNavigation(url)
                val verifiedStart = handoffDestination == url || verifiedTlsContinuation
                popupStart = false
                if (target != null &&
                    (verifiedStart || root.portalScope?.permits(target, currentOrigin, redirect) == true)
                ) {
                    handoffDestination = null
                    currentOrigin = CookiePortalOrigin.from(target)
                    true
                } else {
                    restartUrl = url.takeIf { restartable && target != null }
                    revokeSession()
                    false
                }
            }
        }
    }

    var acceptanceEnabled: Boolean = false
        private set

    internal val retirementActions = RetirementActions()

    init { CompatibilityCookieJar.register(this, appContext, handoff) }

    val enabled: Boolean get() = policy.enabled
    val sessionEnabled: Boolean get() = root.enabled
    internal val requiresReplacement: Boolean get() = policy.closed || root.policy.closed
    val available: Boolean
        get() = root === this && !policy.closed && !view.isNativeReleased && !view.rendererGone &&
            CompatibilityCookieJar.available(this)

    fun request(navigationEpoch: Long): ThirdPartyCookieConsent? {
        if (!available) return null
        policy = policy.request(navigationEpoch)
        return policy.consent()
    }

    fun invalidatePending() { policy = policy.invalidatePending() }

    fun canConfirm(consent: ThirdPartyCookieConsent, navigationEpoch: Long): Boolean =
        available && policy.consent() == consent && consent.navigationEpoch == navigationEpoch

    fun confirm(consent: ThirdPartyCookieConsent, navigationEpoch: Long) {
        if (!canConfirm(consent, navigationEpoch)) return
        val page = view.url
        val scope = CookiePortalFlow.create(page, profileHint)
        if (scope == null) {
            invalidatePending()
            return
        }
        val next = policy.confirm(consent, navigationEpoch)
        if (!CompatibilityCookieJar.acquire(this)) {
            invalidatePending()
            Toast.makeText(appContext, R.string.browser_cookie_enable_failed, Toast.LENGTH_LONG).show()
        } else {
            portalScope = scope
            currentOrigin = page?.let(PublicBrowserAddress::parseNavigation)?.let { CookiePortalOrigin.from(it) }
            policy = next
            if (runCatching { setAcceptance(true) }.isFailure) {
                reset()
                Toast.makeText(appContext, R.string.browser_cookie_enable_failed, Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(appContext, R.string.browser_cookie_retry_guidance, Toast.LENGTH_LONG).show()
            }
        }
    }

    /** Cookie admission never grants certificate authority or bypasses popup ownership. */
    fun admitCertificateOrPopup(): Boolean {
        invalidatePending()
        if (requiresReplacement) return false
        return !view.isNativeReleased && !view.rendererGone && !root.view.isNativeReleased &&
            !root.view.rendererGone && CompatibilityCookieJar.admitTransition(this)
    }

    /** The native transport is the only path that can activate an owned child. */
    fun admitPopupAttachment(parent: SessionThirdPartyCookies): Boolean {
        if (root !== parent.root || root === this) return false
        return parent.admitCertificateOrPopup() && admitCertificateOrPopup() &&
            (!root.enabled || acceptanceEnabled || runCatching {
                setAcceptance(true)
                popupStart = true
            }.isSuccess.also { accepted ->
                if (!accepted) root.reset()
            })
    }

    internal inner class RetirementActions {
        fun revokeNativeCookieLease(): Boolean = CompatibilityCookieJar.admission.revoke(nativeLease)

        fun retire(): Boolean = runCatching {
            revokeNativeCookieLease()
            val blocked = view.blockForCookieRetirement()
            setAcceptance(false)
            blocked
        }.getOrDefault(false)

        fun accept(token: CookieRootHandoff): Boolean = runCatching {
            portalScope = checkNotNull(token.source.portalScope)
            handoffDestination = token.destination
            setAcceptance(true)
            policy = policy.copy(enabled = true)
        }.isSuccess

        fun finish() { policy = policy.reset(close = true); portalScope = null }

        fun destroyRetiredView(): Boolean = view.destroyForCookieCleanup()
    }

    fun reset(close: Boolean = false) {
        if (close) retirementActions.revokeNativeCookieLease()
        val wasEnabled = policy.enabled
        policy = policy.reset(close)
        portalScope = null
        if (wasEnabled) CompatibilityCookieJar.transaction(appContext, {})
        if (root !== this && close && runCatching { setAcceptance(false) }.isFailure) root.reset()
    }

    fun prepareForCleanup(): Boolean {
        val wasLive = retirementActions.revokeNativeCookieLease()
        val loaded = view.hasStartedNetwork || view.rendererGone || acceptanceEnabled
        policy = policy.reset(close = loaded)
        portalScope = null
        return if (view.rendererGone) {
            acceptanceEnabled = false
            true // destruction still has to be verified before purging the jar
        } else {
            val disabled = runCatching { setAcceptance(false) }.isSuccess
            val unusedLiveView = !loaded && !policy.closed && wasLive
            if (unusedLiveView && disabled) {
                // An unused replacement may start after cleanup, but its previous
                // lookup remains permanently revoked even when admission reopens.
                nativeLease = NativeCookieLease(sessionId)
                false
            } else {
                view.blockForCookieRetirement()
                true
            }
        }
    }


    companion object {
        fun afterCleanup(callback: (Boolean) -> Unit) = CompatibilityCookieJar.afterCleanup(callback)

        fun transaction(
            context: Context,
            completed: (Boolean) -> Unit,
            forceCookiePurge: Boolean = false,
            work: ((Boolean) -> Unit) -> Unit = { it(true) },
        ) = CompatibilityCookieJar.transaction(context.applicationContext, completed, forceCookiePurge, work)

        fun admitsNetwork(): Boolean = CompatibilityCookieJar.admission.isAllowed

        fun <T> nativeCookieAccess(session: SessionThirdPartyCookies? = null, block: () -> T): T? =
            CompatibilityCookieJar.admission.access(session?.nativeLease, block)

        fun captureNativeCookieLookup(session: SessionThirdPartyCookies?, lookup: CookieLookup): CookieLookup {
            val lease = session?.nativeLease
            return CookieLookup { url -> CompatibilityCookieJar.admission.access(lease) { lookup.cookieFor(url) } }
        }
    }

    private fun setAcceptance(accept: Boolean) {
        if (view.rendererGone || view.isNativeReleased) {
            check(!accept)
        } else {
            cookieAcceptance(view, accept)
        }
        acceptanceEnabled = accept
    }
}

internal fun SessionThirdPartyCookies.beginRootHandoff(
    destination: String? = null,
    expected: () -> Boolean,
): CookieRootHandoff? = CompatibilityCookieJar.ownership.begin(this, destination, expected)

/** Only the exact retiring root can keep the transaction alive during replacement. */
internal fun SessionThirdPartyCookies.retireForHandoff(token: CookieRootHandoff?): Boolean =
    CompatibilityCookieJar.ownership.retire(this, token)

/** Both the retained parent and its visible child observe the same external-return lease. */
internal fun SessionThirdPartyCookies.onBackground(expectedReturn: Boolean) {
    root.invalidatePending()
    if (!expectedReturn) root.reset()
}

internal fun SessionThirdPartyCookies.revokeSession() {
    retirementActions.revokeNativeCookieLease()
    val cleanupRequired = root.enabled
    root.reset(close = true)
    if (!cleanupRequired) {
        // No dirty compatibility jar to purge: retire the closed view locally.
        // Explicit recovery must create a new owner, never reopen this lease.
        root.retirementActions.retire()
        if (root !== this) retirementActions.retire()
    }
}

internal fun SessionThirdPartyCookies.release() {
    retirementActions.revokeNativeCookieLease()
    if (!CompatibilityCookieJar.ownership.isRetired(this)) reset(close = true)
    CompatibilityCookieJar.unregister(this)
}

internal class CompatibilityCleanupStorage {
    private var boundApp: Context? = null
    private var preferences: SharedPreferences? = null
    var initialized = false
        private set
    var available = false
        private set

    fun isBoundTo(appContext: Context): Boolean = boundApp == null || boundApp === appContext

    /** Unknown storage state is recovered just like a persisted dirty marker. */
    fun initialize(context: Context): Boolean {
        val app = context.applicationContext ?: context
        if (initialized && boundApp === app) return false
        boundApp = app
        initialized = true
        preferences = runCatching { app.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE) }.getOrNull()
        val dirty = runCatching { preferences?.getBoolean(DIRTY, false) }.getOrNull()
        available = dirty != null
        return dirty != false
    }

    /**
     * Setting dirty (`true`) must be durable before enabling third-party cookies so a crash
     * cannot leave unrecovered cookies on disk; failures fail closed. Clearing dirty (`false`)
     * after verified purge uses non-blocking `apply()`, which updates in-memory state immediately
     * and fails closed on crash or disk failure by re-running recovery on next process start.
     */
    fun markDirty(dirty: Boolean): Boolean {
        val target = preferences
        available = target != null && runCatching {
            val editor = target.edit().putBoolean(DIRTY, dirty)
            if (dirty) editor.commit() else {
                editor.apply()
                true
            }
        }.getOrDefault(false)
        return available
    }

    private companion object {
        const val PREFERENCES = "third_party_cookie_cleanup"
        const val DIRTY = "cleanup_required"
    }
}

/** A lookup captures this identity, never the mutable current process owner. */
private class NativeCookieLease(val ownerId: UUID) {
    // Read and written only under CookieNetworkAdmission's lock.
    var revoked = false
}

private class CookieNetworkAdmission {
    private val lock = Any()
    private var allowedOwner: UUID? = null
    @Volatile private var networkAllowed = true
    val isAllowed: Boolean get() = networkAllowed
    var admitted by mutableStateOf(true)
        private set

    fun setAllowed(allowed: Boolean) {
        synchronized(lock) { networkAllowed = allowed }
        admitted = allowed
    }

    fun restrictTo(owner: UUID?) {
        synchronized(lock) { allowedOwner = owner }
    }

    fun revoke(lease: NativeCookieLease): Boolean = synchronized(lock) {
        val wasLive = !lease.revoked
        lease.revoked = true
        wasLive
    }

    fun <T> access(lease: NativeCookieLease?, block: () -> T): T? = synchronized(lock) {
        val ownerAllowed = allowedOwner == null || allowedOwner == lease?.ownerId
        if (networkAllowed && lease?.revoked != true && ownerAllowed) block() else null
    }
}

private fun Context.notifyCookieCleanupFailure() {
    Toast.makeText(this, R.string.browser_cookie_cleanup_failed, Toast.LENGTH_LONG).show()
}
