package dev.junta.firmamobile.certhealth

import java.time.Instant

internal sealed interface HealthResult

internal enum class HealthFailure : HealthResult {
    INVALID_PASSWORD_OR_CONTAINER,
    MAC_REQUIRED,
    UNSUPPORTED_INTEGRITY,
    LIMIT_EXCEEDED,
}

internal enum class Unchecked { TRUST, REVOCATION, HOLDER_IDENTITY, KEY_MATCH, PORTAL_ACCEPTANCE }

/**
 * A report means that the password MAC checked, not that the file is fit for signing.
 * All visible end certificates are described independently. Neither order nor bag
 * attributes bind any of them to a key. No alias, name, identifier, provider text,
 * certificate, or key is returned.
 */
internal data class CertificateHealthReport(
    val checkedAt: Instant,
    val certificates: List<EndCertificate>,
    val sections: List<SafeSection>,
) : HealthResult {
    val notChecked: Set<Unchecked> get() = Unchecked.entries.toSet()

    /** False means none observed, not that every bag was seen or strongly encrypted. */
    val hasLegacyEncryption: Boolean get() = sections.any { section ->
        section.envelope.cipher.legacy || section.keyBags.any { it.cipher.legacy }
    }

    val partial: Boolean get() = sections.any {
        it.status != SectionStatus.OPENED || it.unexaminedBags != 0 ||
            it.keyBags.any { bag -> bag.cipher == Protection.UNKNOWN }
    }
}

/** A section can wrap *any* bags. The cipher on a shrouded key is declared, never tried. */
internal data class SafeSection(
    val envelope: Encryption,
    val status: SectionStatus,
    val certificateCount: Int = 0,
    val keyBags: List<Encryption> = emptyList(),
    val unexaminedBags: Int = 0,
)

internal enum class SectionStatus { OPENED, UNSUPPORTED, COULD_NOT_OPEN }
internal data class Encryption(val cipher: Protection, val iterations: Int? = null)
internal enum class Protection(val legacy: Boolean = false) {
    NONE,
    PKCS12_RC2_40(true),
    PKCS12_RC2_128(true),
    PKCS12_2KEY_3DES(true),
    PKCS12_3DES(true),
    PBES2_3DES(true),
    PBES2_RC2(true),
    PBES2_AES_128_CBC,
    PBES2_AES_192_CBC,
    PBES2_AES_256_CBC,
    UNKNOWN,
}

internal data class EndCertificate(
    val period: CertificatePeriod,
    val usage: CertificateUsage,
    val chain: ChainHealth,
    val policy: PolicyHint,
    val renewal: RenewalGuide,
)

internal data class CertificatePeriod(val notBefore: Instant, val notAfter: Instant, val status: TimeStatus)
internal enum class TimeStatus { NOT_YET_VALID, CURRENT, EXPIRED, INVALID_PERIOD }

/** RFC 5280 §§4.2.1.3 and 4.2.1.12. The second KU bit is also called nonRepudiation. */
internal data class CertificateUsage(
    val digitalSignature: UsageFlag,
    val contentCommitment: UsageFlag,
    val clientAuth: ClientAuth,
)

internal enum class UsageFlag { ABSENT, SET, NOT_SET, UNREADABLE }
internal enum class ClientAuth { ABSENT, EXPLICIT, ANY_PURPOSE, EXCLUDED, UNREADABLE }

/** Extent describes available names only. A PKIX pass is relative to a file-local root, never system trust. */
internal data class ChainHealth(val extent: ChainExtent, val length: Int, val path: PathCheck)
internal enum class ChainExtent { ROOT_INCLUDED, MISSING_ISSUER, AMBIGUOUS_ISSUER, CYCLE, SELF_ISSUED_LEAF }
internal enum class PathCheck { NOT_CHECKED, LOCALLY_VALID, INVALID_TIME, INVALID_CA, INVALID_SIGNATURE, PKIX_REJECTED }
