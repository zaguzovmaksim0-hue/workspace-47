package dev.junta.firmamobile.cosign

import java.security.MessageDigest
import java.util.UUID

/** A fresh route is mandatory for any change to the underlying bytes, even an incremental PDF signature. */
internal class CosignDocument(private val version: Long, document: ByteArray) {
    private val byteCount = document.size
    private val digest: ByteArray

    init {
        require(version > 0L && byteCount in 1..MAX_BYTES)
        digest = sha256(document)
    }

    fun mismatch(candidateVersion: Long, candidate: ByteArray): CosignFailure? = when {
        candidateVersion != version -> CosignFailure.VERSION
        candidate.size != byteCount || !MessageDigest.isEqual(digest, sha256(candidate)) -> CosignFailure.CONTENT
        else -> null
    }

    /** Canonical ASCII, fixed field order and LF. Only constrained identifiers, enums and hashes enter the payload. */
    fun binding(mode: CosignMode, signers: List<CosignSigner>): String {
        val roster = signers.joinToString(separator = "\n") {
            "${it.actor.person}:${it.actor.profile}:${it.role.name}:${it.fingerprint}"
        }
        return buildString {
            append("dev.junta.firmamobile/cosign-receipt/v1\n")
            append("route:${UUID.randomUUID()}\n")
            append("mode:${mode.name}\n")
            append("roster:${sha256(roster.toByteArray(Charsets.US_ASCII)).toHexString()}\n")
            append("version:$version\n")
            append("bytes:$byteCount\n")
            append("sha256:${digest.toHexString()}\n")
        }
    }

    private companion object {
        const val MAX_BYTES = 32 * 1024 * 1024
    }
}
