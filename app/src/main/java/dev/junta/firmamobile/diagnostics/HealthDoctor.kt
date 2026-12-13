package dev.junta.firmamobile.diagnostics

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import dev.junta.firmamobile.devicecheck.AndroidDeviceSnapshot
import dev.junta.firmamobile.devicecheck.DeviceCheck
import dev.junta.firmamobile.devicecheck.NfcStatus
import dev.junta.firmamobile.devicecheck.Signal
import dev.junta.firmamobile.devicecheck.WebViewProvider
import dev.junta.firmamobile.history.LocalOutcome
import dev.junta.firmamobile.history.OperationJournalSnapshot
import dev.junta.firmamobile.history.OperationKind
import dev.junta.firmamobile.piishield.PiiReview
import dev.junta.firmamobile.piishield.PiiShield
import dev.junta.firmamobile.supportbundle.SupportBundle

internal enum class AfirmaHandlerState { DEFAULT, ASK, MISSING, UNKNOWN }

internal data class HealthDoctor(
    val browserVersion: String?,
    val nfc: NfcStatus,
    val hardware: Signal,
    val links: AfirmaHandlerState,
    val notices: Boolean?,
)

/** No test intents launched, no notifications scheduled, no remote clock or portal probe. */
internal fun examineDevice(context: Context): HealthDoctor {
    val device = DeviceCheck.inspect(AndroidDeviceSnapshot.read(context))
    val notifications = runCatching {
        context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled()
    }.getOrNull()
    return HealthDoctor(
        (device.provider as? WebViewProvider.Installed)?.version?.toString(),
        device.nfc.status,
        device.keystore.hardwareAdvertised,
        checkHandler(context),
        notifications,
    )
}

private fun checkHandler(context: Context): AfirmaHandlerState = runCatching {
    val link = Intent(Intent.ACTION_VIEW, Uri.parse("afirma://sign")).addCategory(Intent.CATEGORY_BROWSABLE)
    val candidates = Intent(link).setPackage(context.packageName)
    val manager = context.packageManager
    val own = manager.resolveActivity(candidates, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo
    val handler = manager.resolveActivity(link, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo
    when {
        own?.packageName != context.packageName || !own.exported -> AfirmaHandlerState.MISSING
        handler == null -> AfirmaHandlerState.UNKNOWN
        handler.packageName == context.packageName -> AfirmaHandlerState.DEFAULT
        else -> AfirmaHandlerState.ASK
    }
}.getOrDefault(AfirmaHandlerState.UNKNOWN)

internal fun reviewStats(journal: OperationJournalSnapshot, busy: Boolean): ReviewPromptState {
    val signing = setOf(OperationKind.SIGN, OperationKind.COSIGN, OperationKind.COUNTERSIGN, OperationKind.BATCH)
    return ReviewPromptState(
        successfulSignatures = journal.entries.count { it.kind in signing && it.outcome == LocalOutcome.COMPLETED },
        recentSessionErrors = journal.entries.count { it.outcome == LocalOutcome.FAILED },
        lifetimePromptCount = 0,
        isSigningInProgress = busy,
    )
}

internal fun supportReport(api: Int, journal: OperationJournalSnapshot?, records: List<String>?): String? {
    val report = SupportBundle.generate(api, journal, records).json
    val result = PiiShield.inspect(report)
    return report.takeIf { result is PiiReview.Complete && result.findings.isEmpty() }
}
