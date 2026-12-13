package dev.junta.firmamobile.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import dev.junta.firmamobile.MainActivity
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.PreferencesCertificateReferenceStore
import dev.junta.firmamobile.certificate.certificateReferenceDataStore
import java.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * Home screen "Certificate Pulse" widget provider with quick-action deep links to [MainActivity].
 * Reads only non-sensitive certificate catalog metadata; never unlocks keys or emits owner PII.
 */
class FirmaStatusWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val appContext = context.applicationContext
        val ownedIds = appWidgetManager.getAppWidgetIds(
            ComponentName(appContext, FirmaStatusWidgetProvider::class.java),
        )
        val targetIds = filterOwnedWidgetIds(appWidgetIds, ownedIds)
        if (targetIds.isEmpty() || !enqueueRefresh(targetIds)) return

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            var rescheduleNeeded = false
            var finishedNormally = false
            try {
                rescheduleNeeded = refreshQueuedWidgets(appContext, appWidgetManager)
                finishedNormally = true
            } finally {
                if (!finishedNormally) {
                    rescheduleNeeded = finishRefreshPreservingOverflow()
                }
                pendingResult?.finish()
                if (rescheduleNeeded) {
                    runCatching { requestUpdate(appContext) }
                }
            }
        }
    }

    private suspend fun refreshQueuedWidgets(
        appContext: Context,
        appWidgetManager: AppWidgetManager,
    ): Boolean {
        val deadlineMs = SystemClock.elapsedRealtime() + UPDATE_DEADLINE_MILLIS
        var pass = 0
        var batch = drainOrFinishRefresh(canContinue = true)
        while (batch.isNotEmpty()) {
            val remainingMs = (deadlineMs - SystemClock.elapsedRealtime()).coerceAtLeast(1L)
            val state = runSafeWidgetLoad(timeoutMillis = minOf(UPDATE_TIMEOUT_MILLIS, remainingMs)) {
                loadWidgetState(appContext)
            }
            for (appWidgetId in batch) {
                val views = buildRemoteViews(appContext, state)
                runCatching { appWidgetManager.updateAppWidget(appWidgetId, views) }
            }
            pass += 1
            val canContinue = pass < MAX_COALESCED_PASSES &&
                SystemClock.elapsedRealtime() < deadlineMs
            if (!canContinue) {
                return finishRefreshPreservingOverflow()
            }
            batch = drainOrFinishRefresh(canContinue = true)
        }
        return false
    }

    private suspend fun loadWidgetState(
        context: Context,
        clock: Clock = Clock.systemUTC(),
    ): FirmaWidgetState {
        val store = PreferencesCertificateReferenceStore(context.certificateReferenceDataStore)
        val catalog = store.readCatalog()
        return FirmaWidgetState.fromSummary(catalog.active?.reference?.summary, clock.instant())
    }

    companion object {
        const val ACTION_SIGN_PDF = "dev.junta.firmamobile.widget.ACTION_SIGN_PDF"
        const val ACTION_OPEN_CATALOG = "dev.junta.firmamobile.widget.ACTION_OPEN_CATALOG"

        private const val LARGE_SCALE = 1.3f
        private const val REQUEST_CODE_SIGN_PDF = 4701
        private const val REQUEST_CODE_OPEN_CATALOG = 4702
        private const val UPDATE_TIMEOUT_MILLIS = 3_500L
        private const val UPDATE_DEADLINE_MILLIS = 7_000L
        private const val MAX_COALESCED_PASSES = 2

        internal val SAFE_FALLBACK_STATE = FirmaWidgetState(
            status = WidgetCertStatus.NO_CERTIFICATE,
            daysRemaining = null,
        )

        private val refreshLock = Any()
        private val pendingWidgetIds = LinkedHashSet<Int>()
        private var refreshInFlight = false

        internal fun filterOwnedWidgetIds(requestedIds: IntArray, ownedIds: IntArray): IntArray {
            if (requestedIds.isEmpty() || ownedIds.isEmpty()) return intArrayOf()
            val ownedSet = ownedIds.toHashSet()
            return requestedIds.filter { it in ownedSet }.distinct().toIntArray()
        }

        internal fun enqueueRefresh(targetIds: IntArray): Boolean = synchronized(refreshLock) {
            pendingWidgetIds.addAll(targetIds.toList())
            if (refreshInFlight) {
                false
            } else {
                refreshInFlight = true
                true
            }
        }

        internal fun finishRefreshPreservingOverflow(): Boolean = synchronized(refreshLock) {
            val hasMore = pendingWidgetIds.isNotEmpty()
            refreshInFlight = false
            hasMore
        }

        internal fun drainOrFinishRefresh(canContinue: Boolean): IntArray = synchronized(refreshLock) {
            if (!canContinue || pendingWidgetIds.isEmpty()) {
                pendingWidgetIds.clear()
                refreshInFlight = false
                intArrayOf()
            } else {
                val batch = pendingWidgetIds.toIntArray()
                pendingWidgetIds.clear()
                batch
            }
        }

        internal suspend fun runSafeWidgetLoad(
            timeoutMillis: Long = UPDATE_TIMEOUT_MILLIS,
            loader: suspend () -> FirmaWidgetState,
        ): FirmaWidgetState = runCatching {
            withTimeout(timeoutMillis) {
                loader()
            }
        }.onFailure { failure ->
            when (failure) {
                is TimeoutCancellationException -> Unit
                is CancellationException, is Error -> throw failure
            }
        }.getOrElse { SAFE_FALLBACK_STATE }

        /** Triggers an immediate refresh of all active instances of this widget. */
        fun requestUpdate(context: Context) {
            val appContext = context.applicationContext
            val manager = AppWidgetManager.getInstance(appContext)
            val component = ComponentName(appContext, FirmaStatusWidgetProvider::class.java)
            val widgetIds = manager.getAppWidgetIds(component)
            if (widgetIds.isEmpty()) return
            val updateIntent = Intent(appContext, FirmaStatusWidgetProvider::class.java).apply {
                action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, widgetIds)
            }
            appContext.sendBroadcast(updateIntent)
        }

        internal fun buildRemoteViews(
            context: Context,
            state: FirmaWidgetState,
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_firma_status)
            val large = context.resources.configuration.fontScale > LARGE_SCALE
            views.setViewVisibility(R.id.widget_firma_title, if (large) View.GONE else View.VISIBLE)
            val badge = when (state.status) {
                WidgetCertStatus.ACTIVE -> R.string.widget_firma_in_date
                WidgetCertStatus.RENEWAL_WINDOW -> R.string.widget_firma_soon
                WidgetCertStatus.EXPIRED -> R.string.widget_firma_expired
                WidgetCertStatus.NOT_YET_VALID -> R.string.widget_firma_future
                WidgetCertStatus.NO_CERTIFICATE -> R.string.widget_firma_unknown
            }
            val detail = when (state.daysRemaining) {
                null -> context.getString(R.string.widget_firma_check)
                0L -> context.getString(R.string.widget_firma_today)
                else -> context.getString(R.string.widget_firma_remaining, state.daysRemaining)
            }
            views.setTextViewText(R.id.widget_firma_status_badge, context.getString(badge))
            views.setTextViewText(R.id.widget_firma_status_detail, detail)
            val sign = context.getString(R.string.widget_firma_action_sign_pdf)
            views.setTextViewText(R.id.widget_firma_action_sign_pdf, sign)
            val portals = context.getString(R.string.widget_firma_action_open_catalog)
            views.setTextViewText(R.id.widget_firma_action_open_catalog, portals)
            applyStatusVisuals(context, views, state.status)

            val signPdfIntent = createActionPendingIntent(
                context = context,
                action = ACTION_SIGN_PDF,
                requestCode = REQUEST_CODE_SIGN_PDF,
            )
            val openCatalogIntent = createActionPendingIntent(
                context = context,
                action = ACTION_OPEN_CATALOG,
                requestCode = REQUEST_CODE_OPEN_CATALOG,
            )

            views.setOnClickPendingIntent(R.id.widget_firma_root, openCatalogIntent)
            views.setOnClickPendingIntent(R.id.widget_firma_action_sign_pdf, signPdfIntent)
            views.setOnClickPendingIntent(R.id.widget_firma_action_open_catalog, openCatalogIntent)

            return views
        }

        private fun applyStatusVisuals(
            context: Context,
            views: RemoteViews,
            status: WidgetCertStatus,
        ) {
            val pulseDrawableRes: Int
            val badgeDrawableRes: Int
            val badgeTextColorRes: Int

            when (status) {
                WidgetCertStatus.ACTIVE -> {
                    pulseDrawableRes = R.drawable.widget_firma_pulse_active
                    badgeDrawableRes = R.drawable.widget_firma_badge_active
                    badgeTextColorRes = R.color.widget_firma_status_active_ink
                }
                WidgetCertStatus.RENEWAL_WINDOW -> {
                    pulseDrawableRes = R.drawable.widget_firma_pulse_renewal
                    badgeDrawableRes = R.drawable.widget_firma_badge_renewal
                    badgeTextColorRes = R.color.widget_firma_status_renewal_ink
                }
                WidgetCertStatus.EXPIRED -> {
                    pulseDrawableRes = R.drawable.widget_firma_pulse_expired
                    badgeDrawableRes = R.drawable.widget_firma_badge_expired
                    badgeTextColorRes = R.color.widget_firma_status_expired_ink
                }
                WidgetCertStatus.NOT_YET_VALID,
                WidgetCertStatus.NO_CERTIFICATE,
                -> {
                    pulseDrawableRes = R.drawable.widget_firma_pulse_empty
                    badgeDrawableRes = R.drawable.widget_firma_badge_empty
                    badgeTextColorRes = R.color.widget_firma_status_empty_ink
                }
            }

            views.setImageViewResource(R.id.widget_firma_pulse_dot, pulseDrawableRes)
            views.setInt(R.id.widget_firma_status_badge, "setBackgroundResource", badgeDrawableRes)
            views.setTextColor(
                R.id.widget_firma_status_badge,
                ContextCompat.getColor(context, badgeTextColorRes),
            )
        }

        private fun createActionPendingIntent(
            context: Context,
            action: String,
            requestCode: Int,
        ): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).apply {
                this.action = action
                // Never tear down a download or another activity above the launcher.
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            return PendingIntent.getActivity(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
    }
}
