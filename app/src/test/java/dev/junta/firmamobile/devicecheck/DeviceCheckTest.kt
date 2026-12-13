package dev.junta.firmamobile.devicecheck

import android.security.keystore.KeyProperties
import java.time.Duration
import java.time.Instant
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class DeviceCheckTest {
    private val minimum = WebViewVersion(132, 0, 6812, 10)
    private val policy = DevicePolicy(minimum)
    private val snapshot = DeviceSnapshot(
        WebViewProvider.Installed(minimum),
        NfcEvidence(Signal.YES, Signal.YES, Signal.YES),
        KeystoreEvidence(Signal.YES, Signal.YES, KeyBacking.NOT_INSPECTED),
    )

    @Test
    fun installedProviderHasNoImplicitExpiryOrSecurityVerdict() {
        val report = DeviceCheck.inspect(snapshot)
        assertEquals(WebViewStatus.NO_POLICY, report.webViewStatus)
        assertEquals(snapshot.provider, report.provider)
        assertEquals(ClockReport.Unavailable(ClockIssue.NO_REFERENCE), report.clock)
        assertEquals(KeyBacking.NOT_INSPECTED, report.keystore.selectedKey)
        assertEquals(NfcStatus.ENABLED, report.nfc.status)
    }

    @Test
    fun callerSuppliedReferenceFlowsThroughTheFullReportWithItsOwnFreshnessPolicy() {
        val reference = TrustedTime(Instant.EPOCH, 1L, Duration.ofMillis(10))
        val reading = ClockReading(Instant.EPOCH.plusSeconds(200), 1001L, reference)
        val report = DeviceCheck.inspect(snapshot, policy, reading)
        assertEquals(SkewBand.CRITICAL, (report.clock as ClockReport.Measured).certainBand)
        assertEquals(WebViewStatus.MEETS_MINIMUM, report.webViewStatus)
        val expired = DeviceCheck.inspect(snapshot, policy.copy(maxClockAge = Duration.ZERO), reading)
        assertEquals(ClockReport.Unavailable(ClockIssue.STALE), expired.clock)
    }

    @Test
    fun checksAllFourVersionFieldsNumericallyAgainstTheCallerPolicy() {
        assertEquals(WebViewStatus.MEETS_MINIMUM, web("132.0.6812.10"))
        assertEquals(WebViewStatus.BELOW_MINIMUM, web("132.0.6812.9"))
        assertEquals(WebViewStatus.MEETS_MINIMUM, web("132.1.0.0"))
        assertEquals(WebViewStatus.MEETS_MINIMUM, web("132.0.10000.1"))
        assertEquals(WebViewStatus.BELOW_MINIMUM, web("99.99.9999.99"))
    }

    @Test
    fun distinguishesMissingProviderUnreadableVersionAndInaccessiblePlatform() {
        assertEquals(WebViewStatus.NO_PROVIDER, report(WebViewProvider.Missing).webViewStatus)
        assertEquals(WebViewStatus.UNKNOWN, report(WebViewProvider.Unknown).webViewStatus)
        val invalid = listOf(
            null, "", "1", "124.0..1", "124.0.0.1.2", "0.0.0.1", "١٢٣.0.0.1", "01.0.0.0", "1.0.1.-2",
            "100.0.12.1-beta", "1.0.0.2147483648", "1.0.0.0\n", "1".repeat(100_000), "private-text",
        )
        invalid.forEach {
            assertNull(WebViewVersion.parse(it))
            assertEquals(WebViewStatus.UNREADABLE_VERSION, web(it))
        }
        assertFalse(report(WebViewProvider.Installed(WebViewVersion.parse("private-text"))).toString()
            .contains("private-text"))
    }

    @Test
    fun rejectsNonsensicalThresholds() {
        assertThrows(IllegalArgumentException::class.java) { DevicePolicy(maxClockAge = Duration.ofSeconds(-1)) }
        assertThrows(IllegalArgumentException::class.java) { WebViewVersion(-1) }
        assertThrows(IllegalArgumentException::class.java) { WebViewVersion(120, patch = -1) }
    }

    @Test
    fun seededNumericComparisonAndRoundTripIgnoreLocale() {
        val random = Random(481)
        repeat(500) {
            val a = random.nextInt(1, 1000)
            val b = random.nextInt(1000)
            val c = random.nextInt(1000)
            val d = random.nextInt(1000)
            val version = WebViewVersion(a, b, c, d)
            assertEquals(version, WebViewVersion.parse("$a.$b.$c.$d"))
            assertEquals(WebViewStatus.MEETS_MINIMUM, reportVersion(version, version))
            val changes = listOf(
                version.copy(major = a + 1), version.copy(minor = b + 1),
                version.copy(build = c + 1), version.copy(patch = d + 1),
            )
            for (higher in changes) {
                assertEquals(WebViewStatus.BELOW_MINIMUM, reportVersion(version, higher))
                assertEquals(WebViewStatus.MEETS_MINIMUM, reportVersion(higher, version))
            }
        }
    }

    @Test
    fun distinguishesMissingRadioDisabledAdapterAndAppAccess() {
        assertEquals(NfcStatus.UNSUPPORTED, nfc(Signal.NO, Signal.UNKNOWN, Signal.NO))
        assertEquals(NfcStatus.DISABLED, nfc(Signal.YES, Signal.NO, Signal.YES))
        assertEquals(NfcStatus.NO_APP_ACCESS, nfc(Signal.YES, Signal.YES, Signal.NO))
        assertEquals(NfcStatus.UNKNOWN, nfc(Signal.YES, Signal.UNKNOWN, Signal.YES))
        assertEquals(NfcStatus.UNKNOWN, nfc(Signal.NO, Signal.YES, Signal.YES))
        for (hardware in Signal.entries) for (enabled in Signal.entries) for (access in Signal.entries) {
            val allPositive = listOf(hardware, enabled, access).all { it == Signal.YES }
            assertEquals(allPositive, nfc(hardware, enabled, access) == NfcStatus.ENABLED)
        }
    }

    @Test
    fun noDeviceClaimCanUpgradeTheKeysActualProtection() {
        for (level in KeyBacking.entries) for (strongBox in Signal.entries) {
            val actual = KeystoreEvidence(Signal.YES, strongBox, level)
            assertEquals(actual, DeviceCheck.inspect(snapshot.copy(keystore = actual)).keystore)
        }
    }

    @Test
    fun mapsAndroidKeyInfoConservativelyIncludingUnknownFutureValues() {
        val levels = mapOf(
            KeyProperties.SECURITY_LEVEL_SOFTWARE to KeyBacking.SOFTWARE,
            KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT to KeyBacking.TEE,
            KeyProperties.SECURITY_LEVEL_STRONGBOX to KeyBacking.STRONGBOX,
            KeyProperties.SECURITY_LEVEL_UNKNOWN_SECURE to KeyBacking.HARDWARE_UNSPECIFIED,
            KeyProperties.SECURITY_LEVEL_UNKNOWN to KeyBacking.UNKNOWN,
            Int.MAX_VALUE to KeyBacking.UNKNOWN,
        )
        levels.forEach { (key, expected) -> assertEquals(expected, AndroidDeviceSnapshot.keyBacking(key)) }
    }

    private fun report(provider: WebViewProvider) = DeviceCheck.inspect(snapshot.copy(provider = provider), policy)

    private fun web(text: String?) = report(WebViewProvider.Installed(WebViewVersion.parse(text))).webViewStatus

    private fun reportVersion(version: WebViewVersion, floor: WebViewVersion): WebViewStatus {
        val installed = snapshot.copy(provider = WebViewProvider.Installed(version))
        return DeviceCheck.inspect(installed, DevicePolicy(floor)).webViewStatus
    }

    private fun nfc(hardware: Signal, enabled: Signal, access: Signal): NfcStatus {
        val evidence = NfcEvidence(hardware, enabled, access)
        return DeviceCheck.inspect(snapshot.copy(nfc = evidence)).nfc.status
    }
}
