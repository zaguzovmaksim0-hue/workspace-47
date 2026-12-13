package dev.junta.firmamobile.devicecheck

import android.Manifest
import android.app.Application
import android.content.ContextWrapper
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.nfc.NfcManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowNfcAdapter
import org.robolectric.shadows.ShadowWebView

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class AndroidDeviceSnapshotTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Test
    fun currentProviderAndFeatureFlagsNeverImplyAnInspectedKey() {
        val pm = shadowOf(app.packageManager)
        pm.setSystemFeature(PackageManager.FEATURE_NFC, false)
        pm.setSystemFeature(PackageManager.FEATURE_HARDWARE_KEYSTORE, true)
        pm.setSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE, true)
        ShadowWebView.setCurrentWebViewPackage(PackageInfo().apply {
            versionName = "131.0.6778.10"
            packageName = "not.part.of.report"
        })
        val policy = DevicePolicy(WebViewVersion(131, patch = 1))
        val report = DeviceCheck.inspect(AndroidDeviceSnapshot.read(app), policy)
        assertEquals(WebViewStatus.MEETS_MINIMUM, report.webViewStatus)
        assertEquals(WebViewProvider.Installed(WebViewVersion(131, 0, 6778, 10)), report.provider)
        assertEquals(NfcStatus.UNSUPPORTED, report.nfc.status)
        assertEquals(KeystoreEvidence(Signal.YES, Signal.YES, KeyBacking.NOT_INSPECTED), report.keystore)
        assertFalse(report.toString().contains("not.part.of.report"))
        ShadowWebView.setCurrentWebViewPackage(null)
        assertEquals(WebViewProvider.Missing, AndroidDeviceSnapshot.read(app).provider)
    }

    @Test
    fun radioAndAppPermissionAreReadIndependentlyOnEachSnapshot() {
        shadowOf(app.packageManager).setSystemFeature(PackageManager.FEATURE_NFC, true)
        ShadowNfcAdapter.setNfcHardwareExists(true)
        val adapter = requireNotNull(app.getSystemService(NfcManager::class.java)?.defaultAdapter)
        shadowOf(adapter).setEnabled(true)
        shadowOf(app).denyPermissions(Manifest.permission.NFC)
        val denied = AndroidDeviceSnapshot.read(app).nfc
        assertEquals(NfcEvidence(Signal.YES, Signal.YES, Signal.NO), denied)
        assertEquals(NfcStatus.NO_APP_ACCESS, denied.status)
        shadowOf(app).grantPermissions(Manifest.permission.NFC)
        assertEquals(NfcStatus.ENABLED, AndroidDeviceSnapshot.read(app).nfc.status)
        shadowOf(adapter).setEnabled(false)
        assertEquals(NfcStatus.DISABLED, AndroidDeviceSnapshot.read(app).nfc.status)
    }

    @Test
    fun unavailableAndroidServicesDoNotTurnIntoNegativeCapabilityClaims() {
        val restricted = object : ContextWrapper(app) {
            override fun getPackageManager(): PackageManager = throw SecurityException("private error")
            override fun checkSelfPermission(permission: String): Int = throw IllegalStateException("private error")
            override fun getSystemService(name: String): Any? = error("No adapter probe if support is unknown")
        }
        val reading = AndroidDeviceSnapshot.read(restricted)
        assertEquals(NfcEvidence(Signal.UNKNOWN, Signal.UNKNOWN, Signal.UNKNOWN), reading.nfc)
        assertEquals(KeystoreEvidence(Signal.UNKNOWN, Signal.UNKNOWN, KeyBacking.NOT_INSPECTED), reading.keystore)
        assertFalse(reading.toString().contains("private error"))
    }
}
