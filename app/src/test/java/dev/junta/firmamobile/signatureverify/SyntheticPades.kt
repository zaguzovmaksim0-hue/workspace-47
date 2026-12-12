package dev.junta.firmamobile.signatureverify

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.spec.ECGenParameterSpec
import java.time.Instant
import java.util.Date
import java.util.Locale
import java.util.zip.DeflaterOutputStream
import org.bouncycastle.asn1.ASN1EncodableVector
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.DERSet
import org.bouncycastle.asn1.cms.Attribute
import org.bouncycastle.asn1.cms.AttributeTable
import org.bouncycastle.asn1.cms.CMSAttributes
import org.bouncycastle.asn1.cms.Time
import org.bouncycastle.asn1.ess.ESSCertIDv2
import org.bouncycastle.asn1.ess.SigningCertificateV2
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.cms.CMSProcessableByteArray
import org.bouncycastle.cms.CMSSignedDataGenerator
import org.bouncycastle.cms.DefaultSignedAttributeTableGenerator
import org.bouncycastle.cms.jcajce.JcaSignerInfoGeneratorBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder
import org.bouncycastle.tsp.TimeStampRequestGenerator
import org.bouncycastle.tsp.TimeStampTokenGenerator
import org.bouncycastle.util.CollectionStore

/** Independent PDF writer and ephemeral, self-issued test credentials. No app signing code. */
internal object SyntheticPades {
    private val rsa by lazy { KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair() }
    private val ec by lazy {
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    }

    const val HOLDER = "CN=Fixture Person,C=ES,SERIALNUMBER=IDCES-12345678Z,2.5.4.97=VATES-B12345674"
    const val DATE = "D:20260403121558+02'00'"
    const val UTC = "2026-04-03T10:15:58Z"
    private const val RANGE = "/ByteRange ["
    private val gap = "0".repeat(16_384)

    fun document(text: String = "synthetic form", rotation: Int = 0): ByteArray {
        val body = text.lines().joinToString("\n") {
            val literal = it.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")
            "($literal) Tj T*"
        }
        val compressed = ByteArrayOutputStream().also { stream ->
            DeflaterOutputStream(stream).use {
                it.write("BT /F1 11 Tf 24 740 Td 16 TL $body ET\n".toByteArray(Charsets.ISO_8859_1))
            }
        }.toByteArray()
        return writeRevision(null, listOf(
            1 to "<< /Type /Catalog /Pages 2 0 R >>",
            2 to "<< /Type /Pages /Count 1 /Kids [3 0 R] >>",
            3 to "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Rotate $rotation " +
                "/Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>",
            4 to "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>",
            5 to "<< /Length ${compressed.size} /Filter /FlateDecode >>\nstream\n" +
                compressed.toString(Charsets.ISO_8859_1) + "\nendstream",
        ))
    }

    fun sign(
        previous: ByteArray = document(),
        elliptic: Boolean = false,
        subject: String = HOLDER,
        pdfDate: String? = DATE,
        cmsDate: String? = null,
        binding: Boolean = true,
        wrongBinding: Boolean = false,
        filter: String = "ETSI.CAdES.detached",
    ): ByteArray {
        val pdf = reserve(previous, filter, pdfDate)
        val pair = if (elliptic) ec else rsa
        val algorithm = if (elliptic) "SHA256withECDSA" else "SHA256withRSA"
        val name = X500Name(subject)
        val cert = JcaX509v3CertificateBuilder(name, BigInteger.ONE, Date(0), Date(4_102_444_800_000L), name, pair.public)
            .build(JcaContentSignerBuilder(algorithm).build(pair.private))
        val attributes = ASN1EncodableVector()
        if (binding) {
            val digest = if (wrongBinding) ByteArray(32) else MessageDigest.getInstance("SHA-256").digest(cert.encoded)
            attributes.add(Attribute(PKCSObjectIdentifiers.id_aa_signingCertificateV2,
                DERSet(SigningCertificateV2(ESSCertIDv2(digest)))))
        }
        cmsDate?.let { attributes.add(Attribute(CMSAttributes.signingTime, DERSet(Time(Date.from(Instant.parse(it)))))) }
        val defaults = DefaultSignedAttributeTableGenerator(AttributeTable(attributes))
        val info = JcaSignerInfoGeneratorBuilder(JcaDigestCalculatorProviderBuilder().build())
            .setSignedAttributeGenerator { params ->
                val generated = defaults.getAttributes(params)
                if (cmsDate == null) generated.remove(CMSAttributes.signingTime) else generated
            }
        val generator = CMSSignedDataGenerator().apply {
            addCertificate(cert)
            addSignerInfoGenerator(info.build(JcaContentSignerBuilder(algorithm).build(pair.private), cert))
        }
        return fill(pdf) { content -> generator.generate(CMSProcessableByteArray(content), false).encoded }
    }

    fun timestamp(previous: ByteArray): ByteArray {
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val issuer = X500Name("CN=Untrusted Fixture TSA")
        val cert = JcaX509v3CertificateBuilder(issuer, BigInteger.TWO, Date(0), Date(4_102_444_800_000L), issuer, key.public)
            .addExtension(Extension.extendedKeyUsage, true, ExtendedKeyUsage(KeyPurposeId.id_kp_timeStamping))
            .build(JcaContentSignerBuilder("SHA256withRSA").build(key.private))
        val digests = JcaDigestCalculatorProviderBuilder().build()
        val info = JcaSignerInfoGeneratorBuilder(digests).build(
            JcaContentSignerBuilder("SHA256withRSA").build(key.private), cert,
        )
        val generator = TimeStampTokenGenerator(info, digests.get(AlgorithmIdentifier(NISTObjectIdentifiers.id_sha256)),
            ASN1ObjectIdentifier("1.2.3.4")).apply { addCertificates(CollectionStore(listOf(cert))) }
        return fill(reserve(previous, "ETSI.RFC3161", null)) { content ->
            val request = TimeStampRequestGenerator().apply { setCertReq(true) }.generate(
                NISTObjectIdentifiers.id_sha256, MessageDigest.getInstance("SHA-256").digest(content),
            )
            generator.generate(request, BigInteger.ONE, Date.from(Instant.parse(UTC).plusSeconds(5))).encoded
        }
    }

    fun unsignedUpdate(previous: ByteArray): ByteArray = writeRevision(previous,
        listOf(60 to "<< /Title (Later metadata) >>"), "/Info 60 0 R")

    private fun reserve(previous: ByteArray, filter: String, date: String?): ByteArray {
        val n = previous.toString(Charsets.ISO_8859_1).split(RANGE).size
        val sigObject = 4 + 2 * n
        val type = if (filter == "ETSI.RFC3161") "DocTimeStamp" else "Sig"
        val fields = (1..n).joinToString(" ") { "${5 + 2 * it} 0 R" }
        val dateEntry = date?.let { "/M ($it)" }.orEmpty()
        return writeRevision(previous, listOf(
            1 to "<< /Type /Catalog /Pages 2 0 R /AcroForm << /Fields [$fields] /SigFlags 3 >> >>",
            sigObject to "<< /Type /$type /Filter /Adobe.PPKLite /SubFilter /$filter " +
                "/Name (Not the signer) $dateEntry $RANGE${"0".repeat(48)}] /Contents <$gap> >>",
            sigObject + 1 to "<< /Type /Annot /Subtype /Widget /FT /Sig /T (Field$n) " +
                "/V $sigObject 0 R /Rect [0 0 0 0] >>",
        ))
    }

    private fun fill(pdf: ByteArray, sign: (ByteArray) -> ByteArray): ByteArray {
        val raw = pdf.toString(Charsets.ISO_8859_1)
        val start = raw.lastIndexOf("<$gap>")
        val end = start + gap.length + 2
        "0 $start $end ${pdf.size - end}".padEnd(48).toByteArray()
            .copyInto(pdf, raw.lastIndexOf(RANGE) + RANGE.length)
        val der = sign(pdf.copyOf(start) + pdf.copyOfRange(end, pdf.size))
        val hex = org.bouncycastle.util.encoders.Hex.toHexString(der)
        check(hex.length <= gap.length)
        hex.toByteArray().copyInto(pdf, start + 1)
        return pdf
    }

    private fun writeRevision(previous: ByteArray?, objects: List<Pair<Int, String>>, extra: String = ""): ByteArray {
        val out = ByteArrayOutputStream()
        fun put(value: String) = out.write(value.toByteArray(Charsets.ISO_8859_1))
        val prev = if (previous == null) {
            put("%PDF-1.7\n% test revision\n")
            ""
        } else {
            out.write(previous)
            val old = previous.toString(Charsets.ISO_8859_1).substringAfterLast("startxref\n").substringBefore("\n")
            "/Prev $old"
        }
        val offsets = objects.map { (id, body) ->
            (id to out.size()).also { put("$id 0 obj\n$body\nendobj\n") }
        }
        val xref = out.size()
        put("xref\n0 1\n0000000000 65535 f \n")
        for ((id, offset) in offsets) put("$id 1\n" + String.format(Locale.ROOT, "%010d 00000 n \n", offset))
        put("trailer\n<< /Size ${objects.maxOf { it.first } + 1} /Root 1 0 R $prev $extra >>\nstartxref\n$xref\n%%EOF\n")
        return out.toByteArray()
    }
}
