package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.signing.BundledBouncyCastle
import dev.junta.firmamobile.signing.LocalSignature
import dev.junta.firmamobile.signing.LocalSignatureError
import dev.junta.firmamobile.signing.LocalSignatureResult
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.rsaContentSigner
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.util.Date
import org.bouncycastle.asn1.ASN1Encoding
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.ASN1Set
import org.bouncycastle.asn1.DERSet
import org.bouncycastle.asn1.cms.Attribute
import org.bouncycastle.asn1.cms.AttributeTable
import org.bouncycastle.asn1.cms.CMSAttributes
import org.bouncycastle.asn1.cms.ContentInfo
import org.bouncycastle.asn1.cms.SignedData
import org.bouncycastle.asn1.cms.SignerInfo
import org.bouncycastle.asn1.cms.Time
import org.bouncycastle.asn1.ess.ESSCertIDv2
import org.bouncycastle.asn1.ess.SigningCertificateV2
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.cert.jcajce.JcaX509CertificateHolder
import org.bouncycastle.cms.CMSSignedDataGenerator
import org.bouncycastle.cms.DefaultSignedAttributeTableGenerator
import org.bouncycastle.cms.SignerInformation
import org.bouncycastle.cms.jcajce.JcaSignerInfoGeneratorBuilder
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder

/** Adds RFC 5652 counterSignature attributes to the approved existing tree.
 * No document signature is replaced or synthesized from detached content. */
internal data class NativeCounterSignOptions(
    val target: NativeCounterSignTarget,
    val requestedDetached: Boolean? = null,
    val policy: NativeCadesPolicy? = null,
)

internal class NativeCadesCounterSignEngine(
    private val clock: Clock = Clock.systemUTC(),
    private val maxInputBytes: Int = NativeCadesEngine.MAX_INPUT_BYTES,
    private val maxOutputBytes: Int = NativeCadesEngine.MAX_OUTPUT_BYTES,
) {
    private val provider = BundledBouncyCastle.provider

    fun countersign(encoded: ByteArray, identity: UnlockedIdentity, algorithm: SigningAlgorithm,
        target: NativeCounterSignTarget): LocalSignatureResult =
        countersign(encoded, identity, algorithm, NativeCounterSignOptions(target))

    fun countersign(encoded: ByteArray, identity: UnlockedIdentity, algorithm: SigningAlgorithm,
        options: NativeCounterSignOptions): LocalSignatureResult {
        if (encoded.size > maxInputBytes) return failure(LocalSignatureError.INPUT_TOO_LARGE)
        val input = encoded.copyOf()
        var output: ByteArray? = null
        return try {
            val history = checkNotNull(NativeCadesHistory.inspect(input, maxInputBytes))
            history.use {
                val additions = when (options.target) {
                    NativeCounterSignTarget.LEAFS -> history.counts.leaves
                    NativeCounterSignTarget.TREE -> history.counts.total
                    NativeCounterSignTarget.SIGNERS -> error("Local named targets are unsupported")
                }
                require(history.counts.total + additions <= NativeCadesHistory.MAX_SIGNERS)
                require(options.requestedDetached == null || options.requestedDetached == history.detached)
                identity.certificate.checkValidity(Date.from(clock.instant()))
                val certificates = combinedCertificates(history, identity)
                val signer = CounterSigner(identity, algorithm, options.policy)
                val roots = history.envelope.signerInfos.signers.map { rewrite(it, options.target, signer) }
                val original = history.structure
                val combined = SignedData(original.digestAlgorithms, original.encapContentInfo,
                    certificates, original.crLs, DERSet(roots.toTypedArray()))
                output = ContentInfo(PKCSObjectIdentifiers.signedData, combined).getEncoded(ASN1Encoding.DER)
                if (checkNotNull(output).size > maxOutputBytes) throw OutputLimit()
                val after = checkNotNull(NativeCadesHistory.inspect(checkNotNull(output), maxOutputBytes))
                after.use {
                    require(after.counts.total == history.counts.total + additions)
                    require(after.detached == history.detached)
                    require(after.structure.getEncoded(ASN1Encoding.DER)
                        .contentEquals(combined.getEncoded(ASN1Encoding.DER)))
                }
            }
            val result = checkNotNull(output)
            output = null
            LocalSignatureResult.Success(LocalSignature(result))
        } catch (_: OutputLimit) {
            failure(LocalSignatureError.OUTPUT_TOO_LARGE)
        } catch (_: Exception) {
            failure()
        } finally {
            input.fill(0)
            output?.fill(0)
        }
    }

    private fun combinedCertificates(history: NativeCadesHistory, identity: UnlockedIdentity): ASN1Set {
        val original = history.structure.certificates
        val entries = (0 until original.size()).map(original::getObjectAt) +
            identity.chain.ifEmpty { listOf(identity.certificate) }
                .map { JcaX509CertificateHolder(it).toASN1Structure() }
        val distinct = entries.distinctBy {
            NativeCadesHistory.digest(it.toASN1Primitive().getEncoded(ASN1Encoding.DER))
        }
        require(distinct.size <= NativeCadesHistory.MAX_CERTIFICATES)
        val expected = JcaX509CertificateHolder(identity.certificate)
        require(distinct.map { org.bouncycastle.cert.X509CertificateHolder(it.toASN1Primitive().encoded) }
            .filter { it.issuer == expected.issuer && it.serialNumber == expected.serialNumber }.single() == expected)
        return DERSet(distinct.toTypedArray())
    }

    private fun rewrite(signer: SignerInformation, target: NativeCounterSignTarget,
        generator: CounterSigner): SignerInfo {
        val children = signer.counterSignatures.signers.toList()
        val rewritten = children.map { rewrite(it, target, generator) }.toMutableList()
        if (target == NativeCounterSignTarget.TREE || children.isEmpty()) {
            rewritten += generator.sign(signer)
        }
        return NativeCadesCounterHistory.withChildren(signer, rewritten)
    }

    private inner class CounterSigner(
        private val identity: UnlockedIdentity,
        private val algorithm: SigningAlgorithm,
        private val policy: NativeCadesPolicy?,
    ) {
        fun sign(parent: SignerInformation): SignerInfo {
            val hash = MessageDigest.getInstance("SHA-256").digest(identity.certificate.encoded)
            val reference = SigningCertificateV2(ESSCertIDv2(hash))
            val attributes = java.util.Hashtable<ASN1ObjectIdentifier, Attribute>().apply {
                put(PKCSObjectIdentifiers.id_aa_signingCertificateV2,
                    Attribute(PKCSObjectIdentifiers.id_aa_signingCertificateV2, DERSet(reference)))
                put(CMSAttributes.signingTime,
                    Attribute(CMSAttributes.signingTime, DERSet(Time(Date.from(clock.instant())))))
                policy?.let { put(NativeCadesPolicy.ATTRIBUTE_OID, it.attribute()) }
            }
            val signer = requireNotNull(identity.rsaContentSigner(algorithm, provider, SecureRandom()))
            val digestProvider = JcaDigestCalculatorProviderBuilder().setProvider(provider).build()
            val builder = JcaSignerInfoGeneratorBuilder(digestProvider)
                .setSignedAttributeGenerator(DefaultSignedAttributeTableGenerator(AttributeTable(attributes)))
            val generator = CMSSignedDataGenerator().apply {
                addSignerInfoGenerator(builder.build(signer, JcaX509CertificateHolder(identity.certificate)))
            }
            val fresh = generator.generateCounterSigners(parent).signers.single()
            require(fresh.isCounterSignature && fresh.signedAttributes[CMSAttributes.contentType] == null)
            require(fresh.digestAlgOID == NativeCadesEngine.digestOid(algorithm))
            require(NativeCadesPolicy.matches(fresh.signedAttributes, policy))
            return fresh.toASN1Structure()
        }
    }

    private class OutputLimit : Exception()

    private fun failure(error: LocalSignatureError = LocalSignatureError.SIGNATURE_FAILED) =
        LocalSignatureResult.Failure(error)
}
