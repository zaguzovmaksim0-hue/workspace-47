package dev.junta.firmamobile.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import dev.junta.firmamobile.MainActivity
import dev.junta.firmamobile.R
import dev.junta.firmamobile.certificate.PreferencesCertificateReferenceStore
import dev.junta.firmamobile.certificate.certificateReferenceDataStore
import java.time.Clock
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * Home screen "Certificate Pulse" widget provider with quick-action deep links to [MainActivity].
 * Reads only non-sensitive certificate catalog metadata; never unlocks keys or exposes full DNI/NIE.
 */
class FirmaStatusWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        if (appWidgetIds.isEmpty()) return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val state = runCatching {
                    withTimeout(UPDATE_TIMEOUT_MILLIS) {
                        loadWidgetState(context.applicationContext)
                    }
                }.onFailure {
                    if (it is CancellationException || it is Error) throw it
                }.getOrElse {
                    FirmaWidgetState(
                        status = WidgetCertStatus.NO_CERTIFICATE,
                        daysRemaining = null,
                        maskedOwnerLabel = null,
                    )
                }

                val locale = WidgetLocale.fromLocale(Locale.getDefault())
                for (appWidgetId in appWidgetIds) {
                    val views = buildRemoteViews(context, state, locale)
                    appWidgetManager.updateAppWidget(appWidgetId, views)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private suspend fun loadWidgetState(
        context: Context,
        clock: Clock = Clock.systemUTC(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): FirmaWidgetState {
        val store = PreferencesCertificateReferenceStore(context.certificateReferenceDataStore)
        val catalog = store.readCatalog()
        return FirmaWidgetState.fromCatalog(
            catalog = catalog,
            now = clock.instant(),
            zoneId = zoneId,
        )
    }

    companion object {
        const val ACTION_SIGN_PDF = "dev.junta.firmamobile.widget.ACTION_SIGN_PDF"
        const val ACTION_OPEN_CATALOG = "dev.junta.firmamobile.widget.ACTION_OPEN_CATALOG"

        private const val REQUEST_CODE_SIGN_PDF = 4701
        private const val REQUEST_CODE_OPEN_CATALOG = 4702
        private const val UPDATE_TIMEOUT_MILLIS = 5_000L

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
            locale: WidgetLocale = WidgetLocale.fromLocale(Locale.getDefault()),
        ): RemoteViews {
            val copy = FirmaWidgetFormatter.format(state, locale)
            val views = RemoteViews(context.packageName, R.layout.widget_firma_status)

            views.setTextViewText(R.id.widget_firma_title, copy.title)
            views.setTextViewText(R.id.widget_firma_status_badge, copy.statusBadge)
            views.setTextViewText(R.id.widget_firma_owner, copy.ownerLine)
            views.setTextViewText(R.id.widget_firma_status_detail, copy.statusDetail)
            views.setTextViewText(R.id.widget_firma_action_sign_pdf, copy.signPdfActionLabel)
            views.setTextViewText(R.id.widget_firma_action_open_catalog, copy.openCatalogActionLabel)
            views.setContentDescription(R.id.widget_firma_root, copy.contentDescription)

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
                WidgetCertStatus.NO_CERTIFICATE -> {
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
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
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
