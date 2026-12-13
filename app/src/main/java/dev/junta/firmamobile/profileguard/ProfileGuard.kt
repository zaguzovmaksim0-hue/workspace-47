package dev.junta.firmamobile.profileguard

import dev.junta.firmamobile.spainid.SpainIdCheck
import dev.junta.firmamobile.spainid.SpainIdKind
import java.time.Instant

/** Only MATCH passes this precondition. No identifiers or reusable authorization tokens in the result. */
internal enum class ProfileCheck {
    PROFILE_REQUIRED, INVALID_SELECTION,
    DOCUMENT_UNVERIFIED, DOCUMENT_CHANGED, DOCUMENT_MISMATCH,
    CERTIFICATE_UNVERIFIED, CERTIFICATE_CHANGED, CERTIFICATE_MISMATCH,
    AUTHORITY_REQUIRED, AUTHORITY_MISMATCH,
    MATCH,
}

/**
 * Fail-closed offline identity check immediately before signing. Never cache a match. The caller still
 * verifies the document, certificate, authority and consent; this gate does not infer any of them from
 * names, a family relationship, a checksum or membership of a shared device.
 *
 * PERSONAL and PARTNER mean the holder signing for themselves. COMPANY and CLIENT require both the
 * certificate's represented identity and independent authority for this action (Ley 39/2015, art. 5).
 */
internal object ProfileGuard {
    fun check(
        selection: SigningSelection?,
        document: DocumentIdentity?,
        credential: SigningCredential?,
        authority: SigningAuthority?,
        at: Instant,
    ): ProfileCheck {
        val holder = selection?.validHolder()
        return when {
            selection == null -> ProfileCheck.PROFILE_REQUIRED
            holder == null -> ProfileCheck.INVALID_SELECTION
            document == null || !document.verification.current(selection, at) -> ProfileCheck.DOCUMENT_UNVERIFIED
            document.documentSha256 != selection.documentSha256 -> ProfileCheck.DOCUMENT_CHANGED
            document.holderNif.forProfile(selection.kind) != holder -> ProfileCheck.DOCUMENT_MISMATCH
            credential == null || !credential.verification.current(selection, at) -> ProfileCheck.CERTIFICATE_UNVERIFIED
            credential.certificateSha256 != selection.certificateSha256 -> ProfileCheck.CERTIFICATE_CHANGED
            else -> selection.checkSigner(holder, credential, authority, at)
        }
    }

    private fun SigningSelection.checkSigner(
        holder: String,
        credential: SigningCredential,
        authority: SigningAuthority?,
        at: Instant,
    ): ProfileCheck {
        val signer = credential.signerNif.person() ?: return ProfileCheck.CERTIFICATE_MISMATCH
        return when (kind) {
            ProfileKind.PERSONAL, ProfileKind.PARTNER -> when {
                credential.role != CredentialRole.PERSONAL -> ProfileCheck.CERTIFICATE_MISMATCH
                credential.representedNif != null || signer != holder -> ProfileCheck.CERTIFICATE_MISMATCH
                authority != null -> ProfileCheck.AUTHORITY_MISMATCH
                else -> ProfileCheck.MATCH
            }
            ProfileKind.COMPANY, ProfileKind.CLIENT -> when {
                credential.role != CredentialRole.REPRESENTATIVE -> ProfileCheck.CERTIFICATE_MISMATCH
                credential.representedNif?.forProfile(kind) != holder -> ProfileCheck.CERTIFICATE_MISMATCH
                signer == holder -> ProfileCheck.CERTIFICATE_MISMATCH
                else -> checkAuthority(holder, signer, authority, at)
            }
        }
    }

    private fun SigningSelection.checkAuthority(
        holder: String,
        signer: String,
        authority: SigningAuthority?,
        at: Instant,
    ): ProfileCheck = when {
        authority == null || !authority.verification.current(this, at) -> ProfileCheck.AUTHORITY_REQUIRED
        authority.procedure != procedure -> ProfileCheck.AUTHORITY_MISMATCH
        authority.signerNif.person() != signer -> ProfileCheck.AUTHORITY_MISMATCH
        authority.principalNif.forProfile(kind) != holder -> ProfileCheck.AUTHORITY_MISMATCH
        else -> ProfileCheck.MATCH
    }
}

private val digest = Regex("[0-9a-f]{64}")
private val action = Regex("[a-zA-Z0-9][a-zA-Z0-9.:/_-]{0,95}")

private fun SigningSelection.validHolder(): String? = when {
    !action.matches(procedure) -> null
    !digest.matches(documentSha256) || !digest.matches(certificateSha256) -> null
    else -> holderNif.forProfile(kind)
}

// Reuse the bounded SpainIdKind profile: Interior DNI/NIE and EHA/451/2008 entity NIF (Eustat
// CT_fusion_cas.pdf, pp. 23–25). No OCR substitutions, registry lookup, or K/L/M-as-entity fallback.
internal fun String.forProfile(kind: ProfileKind): String? = when (kind) {
    ProfileKind.PERSONAL, ProfileKind.PARTNER -> person()
    ProfileKind.COMPANY -> normalized(SpainIdKind.ENTITY_NIF)
    ProfileKind.CLIENT -> person() ?: normalized(SpainIdKind.ENTITY_NIF)
}

private fun String.person() = normalized(SpainIdKind.DNI) ?: normalized(SpainIdKind.NIE)

private fun String.normalized(kind: SpainIdKind) = (kind.check(this) as? SpainIdCheck.ChecksumMatch)?.normalized
