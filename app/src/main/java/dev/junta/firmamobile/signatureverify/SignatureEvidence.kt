package dev.junta.firmamobile.signatureverify

import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.PDSignature
import dev.junta.firmamobile.afirma.servlet.NativeCmsBounds
import dev.junta.firmamobile.afirma.servlet.NativePdfSignerAlgorithms
import dev.junta.firmamobile.verification.OfflineDocumentSignature
import dev.junta.firmamobile.verification.offlineDisplayText
import java.time.DateTimeException
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale
import org.bouncycastle.asn1.cms.CMSAttributes
import org.bouncycastle.asn1.cms.Time
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.cms.CMSSignedData

/** Enrich an already checked revision, using the same immutable snapshot and ordering.
 * Never use /Name as the signer or treat /M as an independently verified signing date. */
internal object SignatureEvidence {
    private const val MAX_CMS_BYTES = 65_536
    private val pdfDate = Regex("""D:([0-9]{14})(Z|[+-][0-9]{2}'[0-9]{2}'|[+-][0-9]{4})""")
    private val format = DateTimeFormatter.ofPattern("uuuuMMddHHmmssXX", Locale.ROOT)
        .withResolverStyle(ResolverStyle.STRICT)

    fun verified(signature: PDSignature, end: Int, proof: OfflineDocumentSignature): SignatureRevision {
        require(proof.verified)
        val contents = signature.contents.copyOf()
        return try {
            val length = checkNotNull(NativeCmsBounds.paddedRootLength(contents, MAX_CMS_BYTES))
            val encoded = contents.copyOf(length)
            try {
                fromCms(CMSSignedData(encoded), signature.cosObject.getString(COSName.M), end, proof)
            } finally {
                encoded.fill(0)
            }
        } finally {
            contents.fill(0)
        }
    }

    private fun fromCms(
        cms: CMSSignedData,
        pdfClaim: String?,
        end: Int,
        proof: OfflineDocumentSignature,
    ): SignatureRevision {
        val signer = cms.signerInfos.signers.single()
        val holder = cms.certificates.getMatches(null).single(signer.sid::match)
        require(offlineDisplayText(holder.subject.toString()) == proof.signer)
        require(pdfClaim?.let(::offlineDisplayText) == proof.claimedTime)
        // The offline verifier has validated any present ESS binding to this exact certificate.
        // adbe.pkcs7.detached may lack one; key verification alone must not attribute a name.
        val attributes = signer.signedAttributes
        val bound = attributes?.get(PKCSObjectIdentifiers.id_aa_signingCertificateV2) != null ||
            attributes?.get(PKCSObjectIdentifiers.id_aa_signingCertificate) != null
        val signingTime = attributes?.get(CMSAttributes.signingTime)?.attrValues?.getObjectAt(0)
        val cmsClaim = signingTime?.let { Time.getInstance(it).date.toInstant() }
        return SignatureRevision(
            RevisionStatus.VERIFIED,
            end,
            proof.laterChanges,
            checkNotNull(NativePdfSignerAlgorithms.fromOids(signer.digestAlgOID, signer.encryptionAlgOID)),
            if (bound) SubjectClaims.read(holder.subject) else null,
            SigningDateClaims(pdfClaim?.let(::parsePdfDate), cmsClaim),
        )
    }

    private fun parsePdfDate(value: String): Instant? {
        val match = pdfDate.matchEntire(value) ?: return null
        val text = match.groupValues[1] + match.groupValues[2].replace("'", "")
        return try {
            OffsetDateTime.parse(text, format).takeIf { it.year > 0 }?.toInstant()
        } catch (_: DateTimeException) {
            null
        }
    }
}
