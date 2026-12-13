package dev.junta.firmamobile.firstsign

import java.security.GeneralSecurityException
import java.security.KeyPairGenerator
import java.security.ProviderException
import java.security.PublicKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec

internal const val SAMPLE_OFFICE = "Oficina Escuela"
internal const val SAMPLE_HOST = "sede.escuela.invalid"

// The single, fixed Spanish specimen shown to the learner, regardless of the language of the lesson.
internal const val SAMPLE_DOCUMENT = "SIMULACIÓN SIN VALIDEZ OFICIAL\n" +
    "Destinatario: $SAMPLE_OFFICE\nDestino: $SAMPLE_HOST\n" +
    "Solicitud de ejemplo: reservar una plaza en el taller de lectura."

internal enum class Route(val office: String, val host: String) : Action {
    LOOKALIKE(SAMPLE_OFFICE, "sede.escuela.acceso.invalid"),
    MATCH(SAMPLE_OFFICE, SAMPLE_HOST),
    DIFFERENT_OFFICE("Oficina Deportes", SAMPLE_HOST),
}

/** Detached proof for the fixed specimen only. No private key, certificate, or submitted application. */
internal class SampleProof private constructor(val publicKey: PublicKey, private val signature: ByteArray) {
    fun signatureCopy(): ByteArray = signature.copyOf()

    companion object {
        private const val ALGORITHM = "SHA256withECDSA"

        fun create(): SampleProof? = try {
            val sample = SAMPLE_DOCUMENT.toByteArray(Charsets.UTF_8)
            val keys = KeyPairGenerator.getInstance("EC").run {
                initialize(ECGenParameterSpec("secp256r1"))
                generateKeyPair()
            }
            val signed = Signature.getInstance(ALGORITHM).run {
                initSign(keys.private)
                update(sample)
                sign()
            }
            val verified = Signature.getInstance(ALGORITHM).run {
                initVerify(keys.public)
                update(sample)
                verify(signed)
            }
            if (verified) SampleProof(keys.public, signed) else null
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: ProviderException) {
            null
        }
    }
}
