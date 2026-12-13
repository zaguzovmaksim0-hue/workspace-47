package dev.junta.firmamobile.profileguard

import java.time.Instant

internal enum class ProfileKind { PERSONAL, PARTNER, COMPANY, CLIENT }

/**
 * An explicit selection for ONE operation. Its object identity is the generation: create a fresh instance on
 * every selection, document, credential or procedure change, even when switching back to the same profile.
 * Read the current instance again at the signing boundary. Never reconstruct it from old evidence.
 *
 * [holderNif] identifies the principal, not a contact name or the person operating the device.
 * [procedure] is an exact, issuer-qualified action key, not display text or a wildcard.
 * Digests are lowercase SHA-256 over the exact signing input and active leaf certificate DER, respectively.
 */
internal class SigningSelection(
    val kind: ProfileKind,
    val holderNif: String,
    val procedure: String,
    val documentSha256: String,
    val certificateSha256: String,
) {
    override fun toString() = "SigningSelection([redacted])"
}

internal enum class EvidenceState { VERIFIED, UNVERIFIED, AMBIGUOUS, REVOKED }

/**
 * Created by a trusted verifier for that selection, never from portal-supplied claims.
 * The interval is the intersection of validity and verification freshness, starting no earlier
 * than the observation. Unknown validity or a missing bound must not produce VERIFIED evidence.
 */
internal data class Verification(
    val selection: SigningSelection,
    val state: EvidenceState,
    val validFrom: Instant,
    val untilExclusive: Instant,
) {
    fun current(active: SigningSelection, at: Instant): Boolean =
        active === selection && state == EvidenceState.VERIFIED && at >= validFrom && at < untilExclusive
}

/** A unique, verified document principal. An arbitrary tax ID found in the text is not evidence. */
internal data class DocumentIdentity(
    val verification: Verification,
    val documentSha256: String,
    val holderNif: String,
) {
    override fun toString() = "DocumentIdentity([redacted])"
}

internal enum class CredentialRole { PERSONAL, REPRESENTATIVE, UNKNOWN }

/** Signer is a natural person. Representative certificates must also identify the represented principal. */
internal data class SigningCredential(
    val verification: Verification,
    val certificateSha256: String,
    val signerNif: String,
    val role: CredentialRole,
    val representedNif: String? = null,
) {
    override fun toString() = "SigningCredential([redacted])"
}

/** Separate, current evidence of authority to sign this procedure, not merely to view or receive notices. */
internal data class SigningAuthority(
    val verification: Verification,
    val procedure: String,
    val signerNif: String,
    val principalNif: String,
) {
    override fun toString() = "SigningAuthority([redacted])"
}
