package dev.junta.firmamobile.certificate

import android.hardware.biometrics.BiometricPrompt
import android.security.keystore.KeyPermanentlyInvalidatedException
import androidx.activity.ComponentActivity
import java.security.ProviderException
import javax.crypto.Cipher
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

private typealias ResultKind = CertificateUnlockOutcome

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
@OptIn(ExperimentalCoroutinesApi::class)
class Wave15BiometricAndDisplayNameTest {
    @Test fun promptErrorsCannotAuthorizeAndUnknownErrorsDoNotBlameTheUser() {
        val errors = mapOf(
            BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED to ResultKind.UserCancelled,
            BiometricPrompt.BIOMETRIC_ERROR_TIMEOUT to ResultKind.TemporarilyUnavailable,
            BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS to ResultKind.BiometricNotEnrolled,
            BiometricPrompt.BIOMETRIC_ERROR_NO_DEVICE_CREDENTIAL to ResultKind.BiometricNotEnrolled,
            BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT to ResultKind.BiometricLockout,
            BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT to ResultKind.BiometricLockout,
            BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE to ResultKind.HardwareUnavailable,
            BiometricPrompt.BIOMETRIC_ERROR_HW_NOT_PRESENT to ResultKind.HardwareUnavailable,
            BiometricPrompt.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED to ResultKind.HardwareUnavailable,
        )
        val random = Random(150107)
        for (code in (0..32) + List(500) { random.nextInt() }) {
            val outcome = ResultKind.fromError(code)
            assertEquals(errors[code] ?: ResultKind.UnexpectedFailure, outcome)
            assertNotEquals(ResultKind.Authenticated, outcome)
        }
    }

    @Test fun typedAndBooleanEntryPointsProtectTheSameCipherAndRecoverFromInvalidatedKeys() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val broken = AndroidCertificateUnlockAuthentication { _, _, _, _ ->
                throw ProviderException(KeyPermanentlyInvalidatedException())
            }
            broken.bind(host.get())
            assertEquals(ResultKind.KeyInvalidated, broken.authenticateCipherOutcome(cipher))
            assertFalse(broken.authenticateCipher(cipher))
            assertFalse(broken.isPending)
            assertEquals(host.get().getString(ResultKind.KeyInvalidated.message), ShadowToast.getTextOfLatestToast())
            val accepted = AndroidCertificateUnlockAuthentication { _, supplied, _, finish ->
                finish(supplied === cipher)
                finish(false)
            }
            accepted.bind(host.get())
            assertEquals(ResultKind.Authenticated, accepted.authenticateCipherOutcome(cipher))
            accepted.unbind(host.get())
            assertNotEquals(ResultKind.Authenticated, accepted.authenticateCipherOutcome(cipher))
        } finally {
            host.pause().stop().destroy()
            Dispatchers.resetMain()
        }
    }

    @Test fun subjectsUseThePersonOrIssuerNotTheSerialNumberAndDoNotRewriteFilenames() {
        val examples = mapOf(
            "SERIALNUMBER=IDCES-DEMO,CN=PEÑA RUBIÓ MARÍA - NIF 12345678Z,O=Pruebas" to "PEÑA RUBIÓ MARÍA",
            "CN=GARCÍA\\, Ángela (R: DEMO),O=Representante" to "GARCÍA, Ángela (R: DEMO)",
            "O=FNMT\\, Pruebas,C=ES" to "FNMT, Pruebas",
            "GIVENNAME=Íñigo,SURNAME=Baró,O=Pruebas,C=ES" to "Íñigo Baró",
            "SERIALNUMBER=IDCES-DEMO,C=ES" to STORED_DEFAULT_CERTIFICATE_NAME,
            "CN=Núria.p12" to "CN=Núria.p12",
            "MUÑOZ - NIF DEMO" to "MUÑOZ - NIF DEMO",
            "CN=María\\0ALuz,O=Pruebas" to "MaríaLuz",
        )
        for ((raw, expected) in examples) assertEquals(expected, CertificateDisplayNamePolicy.visibleLabel(raw))
    }

    @Test fun spanishNamesAndRepresentativeQualifiersSurviveRegardlessOfDnOrder() {
        val random = Random(150119)
        val people = listOf("María Carreño", "Núria Güell", "Iñaki Peña", "Àngels Muñoz", "Çàlida Ríos")
        repeat(320) {
            val person = people.random(random)
            val representative = random.nextBoolean()
            val display = if (representative) "$person (R: DEMO)" else person
            val cn = if (representative) display else "$person - NIE X1234567T"
            val dn = listOf("CN=$cn", "SERIALNUMBER=IDCES-DEMO", "O=Pruebas", "C=ES")
                .shuffled(random).joinToString(",")
            assertEquals(CertificateDisplayName.Named(display), CertificateDisplayNamePolicy.presentation(dn))
        }
    }
}
