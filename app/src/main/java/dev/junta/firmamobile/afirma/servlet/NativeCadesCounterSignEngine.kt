package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.signing.BundledBouncyCastle
import dev.junta.firmamobile.signing.LocalSignature
import dev.junta.firmamobile.signing.LocalSignatureError
import dev.junta.firmamobile.signing.LocalSignatureResult
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.rsaContentSigner
import dev.junta.firmamobile.signing.jcaName
import java.io.OutputStream
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.operator.ContentSigner
import org.bouncycastle.operator.DefaultSignatureAlgorithmIdentifierFinder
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
                val additions = additions(history, options)
                identity.certificate.checkValidity(Date.from(clock.instant()))
                val certificates = combinedCertificates(history, identity)
                val signer = CounterSigner(JcaX509CertificateHolder(identity.certificate), algorithm, options.policy)
                checkOutputShape(history, options.target, certificates, signer)
                val combined = rewritten(history, options.target, certificates) { parent ->
                    signer.sign(parent, requireNotNull(identity.rsaContentSigner(algorithm, provider, SecureRandom())))
                }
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

    /** Public-data-only admission; the actual certificate shape is checked again before key access. */
    fun preflight(encoded: ByteArray, algorithm: SigningAlgorithm, options: NativeCounterSignOptions): Int? =
        runCatching {
            checkNotNull(NativeCadesHistory.inspect(encoded, maxInputBytes)).use { history ->
                val count = additions(history, options)
                val signer = CounterSigner(history.certificates.first(), algorithm, options.policy)
                checkOutputShape(history, options.target, history.structure.certificates, signer)
                count
            }
        }.getOrNull()

    private fun additions(history: NativeCadesHistory, options: NativeCounterSignOptions): Int {
        val count = when (options.target) {
            NativeCounterSignTarget.LEAFS -> history.counts.leaves
            NativeCounterSignTarget.TREE -> history.counts.total
            NativeCounterSignTarget.SIGNERS -> error("Named targets are unsupported")
        }
        require(history.counts.total + count <= NativeCadesHistory.MAX_SIGNERS)
        require(options.requestedDetached == null || options.requestedDetached == history.detached)
        return count
    }

    private fun checkOutputShape(history: NativeCadesHistory, target: NativeCounterSignTarget,
        certificates: ASN1Set, signer: CounterSigner) {
        // Generate the same ASN.1 shape using a non-cryptographic, public-data-only signer.
        // Signature octets are primitive, so their length cannot change nesting depth.
        val shape = rewritten(history, target, certificates) { parent ->
            signer.sign(parent, ShapeSigner(signer.algorithm))
        }
        val bytes = ContentInfo(PKCSObjectIdentifiers.signedData, shape).getEncoded(ASN1Encoding.DER)
        try {
            if (bytes.size > maxOutputBytes) throw OutputLimit()
            require(NativeCmsBounds.accepts(bytes, maxOutputBytes))
        } finally { bytes.fill(0) }
    }

    private fun rewritten(history: NativeCadesHistory, target: NativeCounterSignTarget,
        certificates: ASN1Set, generator: (SignerInformation) -> SignerInfo): SignedData {
        val roots = history.envelope.signerInfos.signers.map { rewrite(it, target, generator) }
        val original = history.structure
        return SignedData(original.digestAlgorithms, original.encapContentInfo,
            certificates, original.crLs, DERSet(roots.toTypedArray()))
    }

    private fun rewrite(signer: SignerInformation, target: NativeCounterSignTarget,
        generator: (SignerInformation) -> SignerInfo): SignerInfo {
        val children = signer.counterSignatures.signers.toList()
        val rewritten = children.map { rewrite(it, target, generator) }.toMutableList()
        if (target == NativeCounterSignTarget.TREE || children.isEmpty()) {
            rewritten += generator(signer)
        }
        return NativeCadesCounterHistory.withChildren(signer, rewritten)
    }

    private inner class CounterSigner(
        private val certificate: X509CertificateHolder,
        val algorithm: SigningAlgorithm,
        private val policy: NativeCadesPolicy?,
    ) {
        fun sign(parent: SignerInformation, signer: ContentSigner): SignerInfo {
            val hash = MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
            val reference = SigningCertificateV2(ESSCertIDv2(hash))
            val attributes = java.util.Hashtable<ASN1ObjectIdentifier, Attribute>().apply {
                put(PKCSObjectIdentifiers.id_aa_signingCertificateV2,
                    Attribute(PKCSObjectIdentifiers.id_aa_signingCertificateV2, DERSet(reference)))
                put(CMSAttributes.signingTime,
                    Attribute(CMSAttributes.signingTime, DERSet(Time(Date.from(clock.instant())))))
                policy?.let { put(NativeCadesPolicy.ATTRIBUTE_OID, it.attribute()) }
            }
            val digestProvider = JcaDigestCalculatorProviderBuilder().setProvider(provider).build()
            val builder = JcaSignerInfoGeneratorBuilder(digestProvider)
                .setSignedAttributeGenerator(DefaultSignedAttributeTableGenerator(AttributeTable(attributes)))
            val generator = CMSSignedDataGenerator().apply {
                addSignerInfoGenerator(builder.build(signer, certificate))
            }
            val fresh = generator.generateCounterSigners(parent).signers.single()
            require(fresh.isCounterSignature && fresh.signedAttributes[CMSAttributes.contentType] == null)
            require(fresh.digestAlgOID == NativeCadesEngine.digestOid(algorithm))
            require(NativeCadesPolicy.matches(fresh.signedAttributes, policy))
            return fresh.toASN1Structure()
        }
    }

    private class ShapeSigner(algorithm: SigningAlgorithm) : ContentSigner {
        private val identifier = DefaultSignatureAlgorithmIdentifierFinder().find(algorithm.jcaName())
        private val sink = object : OutputStream() { override fun write(value: Int) = Unit }
        override fun getAlgorithmIdentifier() = identifier
        override fun getOutputStream(): OutputStream = sink
        override fun getSignature() = ByteArray(1)
    }

    private class OutputLimit : Exception()

    private fun failure(error: LocalSignatureError = LocalSignatureError.SIGNATURE_FAILED) =
        LocalSignatureResult.Failure(error)
}
