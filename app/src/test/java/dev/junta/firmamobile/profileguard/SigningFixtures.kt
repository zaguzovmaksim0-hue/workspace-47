package dev.junta.firmamobile.profileguard

import java.security.MessageDigest
import java.time.Instant
import java.util.Locale

internal val moment: Instant = Instant.parse("2026-06-10T15:00:00Z")

internal fun attempt(
    kind: ProfileKind,
    holder: String,
    procedure: String = "sede:registro",
    document: String = digest("test document"),
    credential: String = digest("test credential"),
) = SigningSelection(kind, holder, procedure, document, credential)

internal fun SigningSelection.verified() =
    Verification(this, EvidenceState.VERIFIED, moment, moment.plusSeconds(60))

internal fun SigningSelection.document() = DocumentIdentity(verified(), documentSha256, holderNif)

internal fun SigningSelection.credential(signer: String) =
    SigningCredential(verified(), certificateSha256, signer, CredentialRole.PERSONAL)

internal fun SigningSelection.representative(signer: String) =
    SigningCredential(verified(), certificateSha256, signer, CredentialRole.REPRESENTATIVE, holderNif)

internal fun SigningSelection.authority(signer: String) = SigningAuthority(verified(), procedure, signer, holderNif)

internal fun check(
    selection: SigningSelection?,
    document: DocumentIdentity?,
    credential: SigningCredential?,
    authority: SigningAuthority? = null,
    at: Instant = moment,
) = ProfileGuard.check(selection, document, credential, authority, at)

internal fun digest(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
    .joinToString("") { String.format(Locale.ROOT, "%02x", it) }

internal fun personalNumber(number: Int, prefix: Char? = null): String {
    val controls = "TRWAGMYFPDXBNJZSQVHLCKE"
    val body = if (prefix == null) number.toString().padStart(8, '0') else prefix + number.toString().padStart(7, '0')
    val value = number + (prefix?.let { "XYZ".indexOf(it) * 10_000_000 } ?: 0)
    return body + controls[value % 23]
}

internal fun entityNumber(prefix: Char, number: Int): String {
    val digits = number.toString().padStart(7, '0')
    val doubled = "0246813579"
    val sum = digits.mapIndexed { i, ch -> if (i % 2 == 0) doubled[ch.digitToInt()] else ch }.sumOf { it.digitToInt() }
    val control = Math.floorMod(-sum, 10)
    return prefix + digits + if (prefix in "NPQRSW") "JABCDEFGHI"[control] else control.digitToChar()
}
