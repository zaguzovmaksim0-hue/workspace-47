package dev.junta.firmamobile.certificate

import java.security.MessageDigest
import java.util.Base64

internal fun certificateSelectionFingerprint(identity: UnlockedIdentity): String? = runCatching {
    val certificateDer = identity.certificate.encoded
    try {
        val digest = MessageDigest.getInstance("SHA-256").digest(certificateDer)
        try {
            Base64.getEncoder().encodeToString(digest)
        } finally {
            digest.fill(0)
        }
    } finally {
        certificateDer.fill(0)
    }
}.getOrNull()

internal fun matchesCertificateFingerprint(identity: UnlockedIdentity?, expected: String): Boolean =
    identity?.let(::certificateSelectionFingerprint) == expected
