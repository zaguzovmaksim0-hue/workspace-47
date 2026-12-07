package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.acceptsCertificate
import java.security.cert.X509Certificate
import java.util.Locale

/** Wire aliases carry digest intent; only explicit ECDSA requires an EC identity. */
internal enum class NativeWireSignatureAlgorithm(val nominal: SigningAlgorithm, val ec: SigningAlgorithm?) {
    SHA1(SigningAlgorithm.SHA1_WITH_RSA, null),
    SHA256(SigningAlgorithm.SHA256_WITH_RSA, SigningAlgorithm.SHA256_WITH_ECDSA),
    SHA384(SigningAlgorithm.SHA384_WITH_RSA, SigningAlgorithm.SHA384_WITH_ECDSA),
    SHA512(SigningAlgorithm.SHA512_WITH_RSA, SigningAlgorithm.SHA512_WITH_ECDSA),
    ECDSA256(SigningAlgorithm.SHA256_WITH_ECDSA, SigningAlgorithm.SHA256_WITH_ECDSA),
    ECDSA384(SigningAlgorithm.SHA384_WITH_ECDSA, SigningAlgorithm.SHA384_WITH_ECDSA),
    ECDSA512(SigningAlgorithm.SHA512_WITH_ECDSA, SigningAlgorithm.SHA512_WITH_ECDSA);

    fun resolve(certificate: X509Certificate): SigningAlgorithm? {
        val concrete = if (certificate.publicKey.algorithm.equals("EC", true)) ec else nominal
        return concrete?.takeIf { it.acceptsCertificate(certificate) }
    }

    companion object {
        fun parse(name: String): NativeWireSignatureAlgorithm = when (name.lowercase(Locale.ROOT)) {
            "sha1", "sha1withrsa" -> SHA1
            "sha256", "sha256withrsa" -> SHA256
            "sha384", "sha384withrsa" -> SHA384
            "sha512", "sha512withrsa" -> SHA512
            "sha256withecdsa" -> ECDSA256
            "sha384withecdsa" -> ECDSA384
            "sha512withecdsa" -> ECDSA512
            else -> error("Unsupported signature algorithm")
        }

        fun fromNominal(algorithm: SigningAlgorithm): NativeWireSignatureAlgorithm =
            entries.single { it.nominal == algorithm }
    }
}
