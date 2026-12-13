package dev.junta.firmamobile.devicecheck

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.nfc.NfcManager
import android.os.Build
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.webkit.WebView

/**
 * Read-only Android adapter. Pass metadata for an already selected key, never an alias or private key.
 * Does not instantiate WebView, create keys, start NFC discovery, request access or contact a server.
 */
object AndroidDeviceSnapshot {
    fun read(context: Context, selectedKey: KeyInfo? = null): DeviceSnapshot = DeviceSnapshot(
        provider = provider(),
        nfc = nfc(context),
        keystore = keystore(context, selectedKey),
    )

    private fun provider(): WebViewProvider = query {
        val info = WebView.getCurrentWebViewPackage()
        if (info == null) WebViewProvider.Missing else WebViewProvider.Installed(WebViewVersion.parse(info.versionName))
    } ?: WebViewProvider.Unknown

    private fun nfc(context: Context): NfcEvidence {
        val supported = signal { context.packageManager.hasSystemFeature(PackageManager.FEATURE_NFC) }
        val enabled = if (supported == Signal.YES) {
            signal { context.getSystemService(NfcManager::class.java)?.defaultAdapter?.isEnabled }
        } else {
            Signal.UNKNOWN
        }
        val access = signal {
            context.checkSelfPermission(Manifest.permission.NFC) == PackageManager.PERMISSION_GRANTED
        }
        return NfcEvidence(supported, enabled, access)
    }

    private fun keystore(context: Context, info: KeyInfo?): KeystoreEvidence {
        val hardware = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            signal { context.packageManager.hasSystemFeature(PackageManager.FEATURE_HARDWARE_KEYSTORE) }
        } else {
            Signal.UNKNOWN
        }
        val strongBox = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            signal { context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE) }
        } else {
            Signal.UNKNOWN
        }
        return KeystoreEvidence(hardware, strongBox, protection(info))
    }

    private fun protection(info: KeyInfo?): KeyBacking {
        if (info == null) return KeyBacking.NOT_INSPECTED
        return query {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                keyBacking(info.securityLevel)
            } else {
                // API 26–30 exposes a boolean, not whether the secure hardware is TEE or StrongBox.
                @Suppress("DEPRECATION")
                if (info.isInsideSecureHardware) KeyBacking.HARDWARE_UNSPECIFIED else KeyBacking.SOFTWARE
            }
        } ?: KeyBacking.UNKNOWN
    }

    internal fun keyBacking(level: Int): KeyBacking = when (level) {
        KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> KeyBacking.TEE
        KeyProperties.SECURITY_LEVEL_STRONGBOX -> KeyBacking.STRONGBOX
        KeyProperties.SECURITY_LEVEL_SOFTWARE -> KeyBacking.SOFTWARE
        KeyProperties.SECURITY_LEVEL_UNKNOWN_SECURE -> KeyBacking.HARDWARE_UNSPECIFIED
        else -> KeyBacking.UNKNOWN
    }

    private inline fun signal(read: () -> Boolean?): Signal = when (query(read)) {
        true -> Signal.YES
        false -> Signal.NO
        null -> Signal.UNKNOWN
    }

    private inline fun <T> query(read: () -> T): T? = try {
        read()
    } catch (_: SecurityException) {
        null
    } catch (_: UnsupportedOperationException) {
        null
    } catch (_: IllegalStateException) {
        null
    }
}
