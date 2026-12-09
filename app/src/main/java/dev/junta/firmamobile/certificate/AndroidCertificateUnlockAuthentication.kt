package dev.junta.firmamobile.certificate

import android.app.Activity
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.annotation.MainThread
import androidx.lifecycle.Lifecycle
import dev.junta.firmamobile.R
import java.lang.ref.WeakReference
import java.security.GeneralSecurityException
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

private typealias Outcome = CertificateUnlockOutcome
private typealias OutcomePrompt = (ComponentActivity, Cipher, CancellationSignal, (Outcome) -> Unit) -> Unit

/** Activity-bound, per-operation authorization. No password or key is handed to the UI. */
class AndroidCertificateUnlockAuthentication private constructor(private val launch: OutcomePrompt) {
    constructor() : this(::launchPlatformPrompt)

    internal constructor(prompt: CertificateCipherPrompt) : this(launch = { activity, cipher, signal, finish ->
        prompt.launch(activity, cipher, signal) { finish(if (it) Outcome.Authenticated else Outcome.UnexpectedFailure) }
    })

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

    /** Existing Boolean clients get actionable advice without an additional confirmation dialog. */
    suspend fun authenticateCipher(cipher: Cipher): Boolean =
        authenticate(cipher, showAdvice = true) == Outcome.Authenticated

    /** The caller owns presentation. The exact same cipher and lifecycle checks apply to both APIs. */
    suspend fun authenticateCipherOutcome(cipher: Cipher): CertificateUnlockOutcome =
        authenticate(cipher, showAdvice = false)

    private suspend fun authenticate(cipher: Cipher, showAdvice: Boolean): Outcome = withContext(main) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return@withContext Outcome.HardwareUnavailable
        val activity = host.get()
        if (activity == null || !activity.resumed() || pending != null) {
            return@withContext Outcome.UnexpectedFailure
        }
        val attempt = Attempt()
        pending = attempt
        try {
            val outcome = requestOutcome(activity, cipher, attempt)
            if (pending !== attempt || host.get() !== activity) return@withContext Outcome.UnexpectedFailure
            if (showAdvice && activity.resumed()) displayAdvice(activity, outcome)
            outcome
        } finally {
            if (pending === attempt) pending = null
            attempt.revoke()
        }
    }

    private suspend fun requestOutcome(activity: ComponentActivity, cipher: Cipher, attempt: Attempt) = runCatching {
        withTimeoutOrNull(AUTHENTICATION_TIMEOUT_MILLIS) {
            launch(activity, cipher, attempt.signal) { attempt.result.complete(it) }
            attempt.outcomeOnResumption(activity)
        } ?: Outcome.TemporarilyUnavailable
    }.getOrElse { failure ->
        // The OS can invalidate a key or withdraw the prompt after the capability check.
        when (failure) {
            is CancellationException -> throw failure
            is RuntimeException, is GeneralSecurityException -> Outcome.fromException(failure)
            else -> throw failure
        }
    }

    private fun displayAdvice(activity: ComponentActivity, outcome: Outcome) {
        if (outcome != Outcome.Authenticated && outcome != Outcome.UserCancelled) {
            Toast.makeText(activity, outcome.message, Toast.LENGTH_LONG).show()
        }
    }

    private class Attempt {
        val signal = CancellationSignal()
        val result = CompletableDeferred<Outcome>()
        val revoked = MutableStateFlow(false)

        suspend fun outcomeOnResumption(activity: ComponentActivity): Outcome {
            val outcome = result.await()
            if (outcome == Outcome.UserCancelled) return outcome
            // Keep failure advice on the returning screen, never the Activity that replaced it.
            // A rebind must release even an attempt already waiting for the old Activity to resume.
            val (state, retired) = combine(activity.lifecycle.currentStateFlow, revoked) { state, retired ->
                state to retired
            }.first { (state, retired) ->
                retired || state == Lifecycle.State.DESTROYED || state == Lifecycle.State.RESUMED
            }
            return if (!retired && state == Lifecycle.State.RESUMED && !activity.isDestroyed) {
                outcome
            } else Outcome.UnexpectedFailure
        }

        fun revoke() {
            revoked.value = true
            result.complete(Outcome.UnexpectedFailure)
            signal.cancel()
        }
    }

    private companion object {
        val main get() = Dispatchers.Main.immediate
        const val AUTHENTICATION_TIMEOUT_MILLIS = 60_000L
    }
}

private fun ComponentActivity.resumed(): Boolean = lifecycle.currentState == Lifecycle.State.RESUMED && !isDestroyed

private fun launchPlatformPrompt(
    activity: ComponentActivity,
    cipher: Cipher,
    signal: CancellationSignal,
    finish: (Outcome) -> Unit,
) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
        finish(Outcome.HardwareUnavailable)
        return
    }
    val allowed = BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
    val manager = activity.getSystemService(BiometricManager::class.java)
    val capability = manager?.canAuthenticate(allowed) ?: BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE
    if (capability != BiometricManager.BIOMETRIC_SUCCESS) {
        finish(Outcome.fromError(capability))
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
                finish(if (result.cryptoObject?.cipher === cipher) Outcome.Authenticated else Outcome.UnexpectedFailure)
            }
            // A failed fingerprint touch leaves the system prompt open; only terminal callbacks finish.
            override fun onAuthenticationFailed() = Unit

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) =
                finish(Outcome.fromError(errorCode))
        })
}
