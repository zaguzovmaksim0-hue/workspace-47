package dev.junta.firmamobile.certificate

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

class CertificateReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!accepts(intent, context.packageName)) return
        val deliver = intent.action == ACTION_REMIND
        val result = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeout(RECEIVER_TIMEOUT_MILLIS) { refreshIfEnabled(context, deliver) }
            } finally {
                result.finish()
            }
        }
    }

    internal companion object {
        const val ACTION_REMIND = "dev.junta.firmamobile.CERTIFICATE_EXPIRY_REMINDER"
        private const val RECEIVER_TIMEOUT_MILLIS = 8_000L
        // Only our explicit immutable alarm can request delivery. System broadcasts only reschedule.
        internal fun accepts(intent: Intent, packageName: String): Boolean {
            val component = intent.component
            val explicitHere = component?.let {
                it.packageName == packageName && it.className == CertificateReminderReceiver::class.java.name
            } == true
            val targetMatches = (component == null || explicitHere) &&
                (intent.`package` == null || intent.`package` == packageName)
            val actionMatches = if (intent.action == ACTION_REMIND) explicitHere else intent.action in SYSTEM_ACTIONS
            return targetMatches && actionMatches
        }

        internal suspend fun refreshIfEnabled(context: Context, deliver: Boolean) {
            val reminders = CertificateExpiryReminders(context.applicationContext)
            try {
                if (reminders.isEnabled()) reminders.refresh(deliver)
            } catch (_: ClassCastException) {
                // Unexpected preference type: never deliver from unreadable metadata.
            } catch (_: IllegalArgumentException) {
                // The catalogue codec rejected the stored reference. Do not repair or unlock it here.
            }
        }

        private val SYSTEM_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
        )
    }
}
