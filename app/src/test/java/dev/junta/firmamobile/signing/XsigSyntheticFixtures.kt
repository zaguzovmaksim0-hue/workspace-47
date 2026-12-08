package dev.junta.firmamobile.signing

import dev.junta.firmamobile.afirma.servlet.NativeSigningXml
import dev.junta.firmamobile.afirma.servlet.NativeXmlEcdsaEncoding
import dev.junta.firmamobile.afirma.servlet.NativeXadesEngine
import dev.junta.firmamobile.afirma.servlet.NativeXadesOptions
import dev.junta.firmamobile.afirma.servlet.NativeXadesPackaging
import dev.junta.firmamobile.afirma.servlet.generalClockFor
import dev.junta.firmamobile.certificate.UnlockedIdentity
import java.security.MessageDigest
import java.security.Signature
import java.util.Base64
import org.w3c.dom.Document
import org.w3c.dom.Element

internal data class SyntheticXsig(
    val bytes: ByteArray,
    val payload: ByteArray,
    val identity: UnlockedIdentity,
    val algorithm: SigningAlgorithm,
    val options: NativeXadesOptions,
)

internal object XsigSyntheticFixtures {
    fun sign(
        packaging: NativeXadesPackaging,
        payload: ByteArray,
        mimeType: String = "application/octet-stream",
        contentDescription: String? = null,
        algorithm: SigningAlgorithm = SigningAlgorithm.SHA256_WITH_RSA,
        identity: UnlockedIdentity = freshSyntheticIdentity(),
    ): SyntheticXsig {
        val options = NativeXadesOptions(packaging, mimeType, contentDescription)
        val engine = NativeXadesEngine(generalClockFor(identity))
        val signed = engine.sign(payload, identity, algorithm, options)
        check(signed is LocalSignatureResult.Success)
        return SyntheticXsig(
            bytes = signed.signature.use { it.withBytes { bytes -> bytes.copyOf() } },
            payload = payload,
            identity = identity,
            algorithm = algorithm,
            options = options,
        )
    }
    /** Independent fixture writer: rehash the actual SignedProperties element and sign the new SignedInfo. */
    fun resign(document: Document, fixture: SyntheticXsig, weakReference: Int? = null): ByteArray {
        val ds = NativeSigningXml.DS
        val properties = document.getElementsByTagNameNS(NativeSigningXml.XADES, "SignedProperties").item(0) as Element
        val info = document.getElementsByTagNameNS(ds, "SignedInfo").item(0)
        val ref = NativeSigningXml.children(info).single { it.getAttribute("URI") == "#" + properties.getAttribute("Id") }
        val digestName = fixture.algorithm.jcaName().substringBefore("with").replace("SHA", "SHA-")
        val digest = MessageDigest.getInstance(digestName).digest(NativeSigningXml.canonical(properties))
        NativeSigningXml.one(ref, ds, "DigestValue").textContent = Base64.getEncoder().encodeToString(digest)
        weakReference?.let { index ->
            val refs = NativeSigningXml.children(info).filter { it.localName == "Reference" }
            val weak = refs[index]
            val covered = when (index) {
                0 -> if (fixture.options.packaging == NativeXadesPackaging.ENVELOPED) {
                    NativeSigningXml.canonical(NativeSigningXml.parse(fixture.payload))
                } else fixture.payload
                1 -> NativeSigningXml.canonical(properties)
                else -> NativeSigningXml.canonical(document.getElementsByTagNameNS(ds, "KeyInfo").item(0))
            }
            NativeSigningXml.one(weak, ds, "DigestMethod").setAttribute("Algorithm", ds + "sha1")
            NativeSigningXml.one(weak, ds, "DigestValue").textContent =
                Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest(covered))
        }
        val raw = fixture.identity.withPrivateKey { key ->
            Signature.getInstance(fixture.algorithm.jcaName()).run {
                initSign(key)
                update(NativeSigningXml.canonical(info))
                sign()
            }
        }
        val xmlValue = NativeXmlEcdsaEncoding.toXml(raw, fixture.algorithm)
        document.getElementsByTagNameNS(ds, "SignatureValue").item(0).textContent = Base64.getEncoder().encodeToString(xmlValue)
        return NativeSigningXml.serialize(document)
    }

    fun useV2(doc: Document, issuerSerial: ByteArray? = null) {
        val xa = NativeSigningXml.XADES
        val old = doc.getElementsByTagNameNS(xa, "SigningCertificate").item(0) as Element
        val v2 = doc.createElementNS(xa, "xades:SigningCertificateV2")
        val cert = NativeSigningXml.one(old, xa, "Cert")
        cert.removeChild(NativeSigningXml.one(cert, xa, "IssuerSerial"))
        issuerSerial?.let { der ->
            cert.appendChild(doc.createElementNS(xa, "xades:IssuerSerialV2").apply {
                textContent = Base64.getEncoder().encodeToString(der)
            })
        }
        v2.appendChild(cert)
        old.parentNode.replaceChild(v2, old)
    }
}
