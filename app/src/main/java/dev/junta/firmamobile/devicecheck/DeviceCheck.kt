package dev.junta.firmamobile.devicecheck

import java.time.Duration

/** Local policy, not a claim about the requirements of every portal, TLS server or timestamp authority. */
data class DevicePolicy(
    val minimumWebView: WebViewVersion? = null,
    val maxClockAge: Duration = Duration.ofMinutes(DEFAULT_FRESHNESS_MINUTES),
) {
    init {
        require(!maxClockAge.isNegative)
    }
}

private const val DEFAULT_FRESHNESS_MINUTES = 5L

/** UNKNOWN means the signal could not be observed, never that the capability is absent. */
enum class Signal { YES, NO, UNKNOWN }

enum class NfcStatus { UNSUPPORTED, DISABLED, NO_APP_ACCESS, ENABLED, UNKNOWN }

/** ENABLED describes this app's local NFC prerequisites only; no tag, PIN, reader session or DNIe was tested. */
data class NfcEvidence(val supported: Signal, val enabled: Signal, val appAccess: Signal) {
    val status: NfcStatus
        get() = when {
            supported == Signal.NO && enabled == Signal.YES -> NfcStatus.UNKNOWN
            supported == Signal.NO -> NfcStatus.UNSUPPORTED
            supported == Signal.UNKNOWN -> NfcStatus.UNKNOWN
            enabled == Signal.NO -> NfcStatus.DISABLED
            appAccess == Signal.NO -> NfcStatus.NO_APP_ACCESS
            enabled == Signal.YES && appAccess == Signal.YES -> NfcStatus.ENABLED
            else -> NfcStatus.UNKNOWN
        }
}

enum class KeyBacking { NOT_INSPECTED, UNKNOWN, SOFTWARE, HARDWARE_UNSPECIFIED, TEE, STRONGBOX }

/** Feature flags describe the device, never the location, usability or attestation of a particular key. */
data class KeystoreEvidence(
    val hardwareAdvertised: Signal,
    val strongBoxAdvertised: Signal,
    val selectedKey: KeyBacking,
)

data class DeviceSnapshot(
    val provider: WebViewProvider,
    val nfc: NfcEvidence,
    val keystore: KeystoreEvidence,
)

/** Independent results: a phone without NFC may still use the portal via a software certificate. */
@ConsistentCopyVisibility
data class DeviceReport internal constructor(
    val provider: WebViewProvider,
    val webViewStatus: WebViewStatus,
    val clock: ClockReport,
    val nfc: NfcEvidence,
    val keystore: KeystoreEvidence,
)

object DeviceCheck {
    fun inspect(
        snapshot: DeviceSnapshot,
        policy: DevicePolicy = DevicePolicy(),
        reading: ClockReading? = null,
    ): DeviceReport = DeviceReport(
        provider = snapshot.provider,
        webViewStatus = snapshot.provider.assess(policy.minimumWebView),
        clock = clock(reading, policy),
        nfc = snapshot.nfc,
        keystore = snapshot.keystore,
    )

    internal fun clock(reading: ClockReading?, policy: DevicePolicy): ClockReport =
        reading?.assess(policy.maxClockAge) ?: ClockReport.Unavailable(ClockIssue.NO_REFERENCE)
}
