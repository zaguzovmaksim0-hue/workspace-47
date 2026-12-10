package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.signing.SigningAlgorithm

internal object NativePdfSignerAlgorithms {
    fun fromOids(digest: String, signature: String, allowSha1: Boolean = false): SigningAlgorithm? {
        val algorithm = rsaForDigest(digest, allowSha1) ?: return null
        return when (signature) {
            "1.2.840.113549.1.1.1" -> algorithm
            "1.2.840.113549.1.1.5" -> algorithm.takeIf { allowSha1 && it == SigningAlgorithm.SHA1_WITH_RSA }
            "1.2.840.113549.1.1.11" -> algorithm.takeIf { it == SigningAlgorithm.SHA256_WITH_RSA }
            "1.2.840.113549.1.1.12" -> algorithm.takeIf { it == SigningAlgorithm.SHA384_WITH_RSA }
            "1.2.840.113549.1.1.13" -> algorithm.takeIf { it == SigningAlgorithm.SHA512_WITH_RSA }
            "1.2.840.10045.4.3.2" -> SigningAlgorithm.SHA256_WITH_ECDSA.takeIf {
                algorithm == SigningAlgorithm.SHA256_WITH_RSA
            }
            "1.2.840.10045.4.3.3" -> SigningAlgorithm.SHA384_WITH_ECDSA.takeIf {
                algorithm == SigningAlgorithm.SHA384_WITH_RSA
            }
            "1.2.840.10045.4.3.4" -> SigningAlgorithm.SHA512_WITH_ECDSA.takeIf {
                algorithm == SigningAlgorithm.SHA512_WITH_RSA
            }
            else -> null
        }
    }

    private fun rsaForDigest(digest: String, allowSha1: Boolean): SigningAlgorithm? = when (digest) {
        "1.3.14.3.2.26" -> SigningAlgorithm.SHA1_WITH_RSA.takeIf { allowSha1 }
        "2.16.840.1.101.3.4.2.1" -> SigningAlgorithm.SHA256_WITH_RSA
        "2.16.840.1.101.3.4.2.2" -> SigningAlgorithm.SHA384_WITH_RSA
        "2.16.840.1.101.3.4.2.3" -> SigningAlgorithm.SHA512_WITH_RSA
        else -> null
    }
}
