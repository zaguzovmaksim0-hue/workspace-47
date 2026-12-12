package dev.junta.firmamobile.ui.dnie

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.nfc.NfcAdapter
import android.nfc.NfcManager
import dev.junta.firmamobile.certificate.dnie.DnieLink
import dev.junta.firmamobile.certificate.dnie.IsoDepDnieLink

internal interface DnieTapReader {
    val problem: DnieProblem?
    fun start(onTap: (() -> DnieLink) -> Unit): Boolean
    fun stop()
}

/** No intent filters, continuous discovery, tag identifiers, NDEF dispatch or background reader. */
internal class AndroidDnieTapReader(private val activity: Activity) : DnieTapReader {
    private var listening: NfcAdapter? = null

    override val problem: DnieProblem?
        get() = platform(DnieProblem.UNAVAILABLE) {
            val adapter = adapter()
            when {
                adapter == null -> DnieProblem.UNAVAILABLE
                !adapter.isEnabled -> DnieProblem.DISABLED
                else -> null
            }
        }

    override fun start(onTap: (() -> DnieLink) -> Unit): Boolean = platform(false) {
        val adapter = adapter() ?: return@platform false
        if (listening != null || !adapter.isEnabled) return@platform false
        listening = adapter
        val flags = NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or
            NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK
        adapter.enableReaderMode(activity, { tag -> onTap { IsoDepDnieLink.from(tag) } }, flags, null)
        true
    }

    override fun stop() {
        val adapter = listening
        listening = null
        if (adapter != null) platform(Unit) { adapter.disableReaderMode(activity) }
    }

    private fun adapter(): NfcAdapter? {
        val granted = activity.checkSelfPermission(Manifest.permission.NFC) == PackageManager.PERMISSION_GRANTED
        return if (granted && !activity.isFinishing && !activity.isDestroyed) {
            activity.getSystemService(NfcManager::class.java)?.defaultAdapter
        } else {
            null
        }
    }

    private inline fun <T> platform(fallback: T, block: () -> T): T = try {
        block()
    } catch (_: UnsupportedOperationException) {
        fallback
    } catch (_: SecurityException) {
        fallback
    } catch (_: IllegalStateException) {
        fallback
    }
}
