package dev.junta.firmamobile.certificate

import android.app.Activity
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import androidx.activity.ComponentActivity
import androidx.annotation.MainThread
import androidx.lifecycle.Lifecycle
import dev.junta.firmamobile.R
import java.lang.ref.WeakReference
import javax.crypto.Cipher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal fun interface CertificateCipherPrompt {
    fun launch(activity: ComponentActivity, cipher: Cipher, signal: CancellationSignal, finish: (Boolean) -> Unit)
}

/** Activity-bound, per-operation authorization. No password or key is handed to the UI. */
class AndroidCertificateUnlockAuthentication internal constructor(private val prompt: CertificateCipherPrompt) {
    constructor() : this(CertificateCipherPrompt(::launchPlatformPrompt))

    private var host = WeakReference<ComponentActivity>(null)
    @Volatile private var pending: Attempt? = null
    val isPending: Boolean get() = pending != null

    @MainThread
    fun bind(activity: ComponentActivity) {
        if (host.get() !== activity) {
            host = WeakReference(activity)
            revokePending()
        }
    }

    @MainThread
    fun unbind(activity: Activity) {
        if (host.get() === activity) {
            host.clear()
            revokePending()
        }
    }

    private fun revokePending() {
        val previous = pending
        pending = null
        previous?.revoke()
    }

    suspend fun authenticateCipher(cipher: Cipher): Boolean = withContext(Dispatchers.Main.immediate) {
        val activity = host.get()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || activity == null) return@withContext false
        if (pending != null || !activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            return@withContext false
        }
        val attempt = Attempt()
        pending = attempt
        try {
            withTimeoutOrNull(AUTHENTICATION_TIMEOUT_MILLIS) {
                prompt.launch(activity, cipher, attempt.signal) { attempt.result.complete(it) }
                attempt.authorizedOnResumption(activity) && pending === attempt && host.get() === activity
            } ?: false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: RuntimeException) {
            // OEM service/prompt can disappear between checking the capabilities and opening it.
            false
        } finally {
            if (pending === attempt) pending = null
            attempt.revoke()
        }
    }

    private class Attempt {
        val signal = CancellationSignal()
        val result = CompletableDeferred<Boolean>()
        val revoked = MutableStateFlow(false)

        suspend fun authorizedOnResumption(activity: ComponentActivity): Boolean {
            if (!result.await()) return false
            // A rebind must release even an attempt already waiting for the old Activity to resume.
            val (state, retired) = combine(activity.lifecycle.currentStateFlow, revoked) { state, retired ->
                state to retired
            }.first { (state, retired) ->
                retired || state == Lifecycle.State.DESTROYED || state == Lifecycle.State.RESUMED
            }
            return !retired && state == Lifecycle.State.RESUMED && !activity.isDestroyed
        }

        fun revoke() {
            revoked.value = true
            result.complete(false)
            signal.cancel()
        }
    }

    private companion object {
        const val AUTHENTICATION_TIMEOUT_MILLIS = 60_000L
    }
}

private fun launchPlatformPrompt(
    activity: ComponentActivity,
    cipher: Cipher,
    signal: CancellationSignal,
    finish: (Boolean) -> Unit,
) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
        finish(false)
        return
    }
    val allowed = BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
    val manager = activity.getSystemService(BiometricManager::class.java)
    if (manager?.canAuthenticate(allowed) != BiometricManager.BIOMETRIC_SUCCESS) {
        finish(false)
        return
    }
    val prompt = BiometricPrompt.Builder(activity)
        .setTitle(activity.getString(R.string.certificate_auth_title))
        .setSubtitle(activity.getString(R.string.certificate_auth_subtitle))
        .setAllowedAuthenticators(allowed)
        .build()
    prompt.authenticate(BiometricPrompt.CryptoObject(cipher), signal, activity.mainExecutor,
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                finish(result.cryptoObject?.cipher === cipher)
            }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = finish(false)
        })
}
