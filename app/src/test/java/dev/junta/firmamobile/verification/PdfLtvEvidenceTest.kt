package dev.junta.firmamobile.verification

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.util.Date
import java.util.Locale
import org.bouncycastle.asn1.ASN1InputStream
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cert.X509v2CRLBuilder
import org.bouncycastle.cert.ocsp.BasicOCSPRespBuilder
import org.bouncycastle.cert.ocsp.CertificateID
import org.bouncycastle.cert.ocsp.CertificateStatus
import org.bouncycastle.cert.ocsp.OCSPRespBuilder
import org.bouncycastle.cert.ocsp.RespID
import org.bouncycastle.cms.CMSSignedData
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.operator.jcajce.JcaDigestCalculatorProviderBuilder
import org.bouncycastle.util.encoders.Hex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/** Synthetic, locally issued CMS and RFC 3161. No external trust or network checks are implied. */
@RunWith(Parameterized::class)
class PdfLtvEvidenceTest(private val signatures: Int, private val indirect: Boolean) {
    @Test
    fun signedRevisionsAcceptVriAndNonEmptyRevocationEvidence() {
        val keys = List(signatures) {
            KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        }
        var signed = OfflinePadesVerifierTest.signedPdf(signingKey = keys.first())
        if (signatures == 2) signed = OfflinePadesVerifierTest.signedPdf(signed, signingKey = keys.last())
        val evidence = PDDocument.load(signed).use { doc ->
            evidenceObjects(doc.signatureDictionaries.map { it.contents }, keys)
        }
        val pdf = OfflinePadesTimestampTest().timestamped(signed, evidence = evidence)
        PDDocument.load(pdf).use { doc ->
            val dss = doc.documentCatalog.cosObject.getDictionaryObject(COSName.getPDFName("DSS")) as COSDictionary
            val vri = dss.getDictionaryObject(COSName.getPDFName("VRI")) as COSDictionary
            assertEquals(signatures, vri.size())
            for (name in listOf("Certs", "OCSPs", "CRLs")) {
                val entries = dss.getDictionaryObject(COSName.getPDFName(name)) as COSArray
                assertEquals(signatures, entries.size())
                repeat(signatures) { index ->
                    val stream = entries.getObject(index) as COSStream
                    assertTrue(stream.createInputStream().use { it.readBytes().isNotEmpty() })
                }
            }
        }
        val result = OfflinePadesVerifier.verify(pdf)
        assertEquals(OfflineCmsStatus.VERIFIED, result.status)
        assertEquals(signatures, result.verifiedSigners)
        val document = checkNotNull(result.document)
        assertTrue(document.signatures.all { it.verified })
        assertTrue(document.verifiedTrailingTimestampCoverage)
        assertFalse(document.unsignedChanges)
    }

    private fun evidenceObjects(contents: List<ByteArray>, keys: List<KeyPair>): List<Pair<Int, String>> {
        val root = 6 + 2 * signatures
        val objects = mutableListOf<Pair<Int, String>>()
        fun add(body: String): String {
            val number = root + 1 + objects.size
            objects += number to body
            return "$number 0 R"
        }
        val certs = mutableListOf<String>()
        val ocsps = mutableListOf<String>()
        val crls = mutableListOf<String>()
        val entries = contents.mapIndexed { index, padded ->
            val cms = CMSSignedData(ASN1InputStream(padded).use { it.readObject().encoded })
            val holder = cms.certificates.getMatches(null).single()
            val cert = add(stream(holder.encoded)).also(certs::add)
            val ocsp = add(stream(ocsp(holder, keys[index]))).also(ocsps::add)
            val crl = add(stream(crl(holder, keys[index]))).also(crls::add)
            val entry = "<< /Cert [$cert] /OCSP [$ocsp] /CRL [$crl] >>"
            // SHA-1 here is the ISO VRI dictionary key, not the signature algorithm.
            val label = Hex.toHexString(MessageDigest.getInstance("SHA-1").digest(padded)).uppercase(Locale.ROOT)
            "/$label " + if (indirect) add(entry) else entry
        }
        val vri = "<< ${entries.joinToString(" ")} >>"
        val vriReference = if (indirect) add(vri) else vri
        fun array(values: List<String>) = "[${values.joinToString(" ")}]".let { if (indirect) add(it) else it }
        val dss = "<< /Certs ${array(certs)} /OCSPs ${array(ocsps)} /CRLs ${array(crls)} /VRI $vriReference >>"
        return listOf(root to dss) + objects
    }

    private fun stream(data: ByteArray): String {
        val hex = Hex.toHexString(data) + ">"
        return "<< /Length ${hex.length} /Filter /ASCIIHexDecode >>\nstream\n$hex\nendstream"
    }

    private fun ocsp(holder: X509CertificateHolder, key: KeyPair): ByteArray {
        val digest = JcaDigestCalculatorProviderBuilder().build().get(CertificateID.HASH_SHA1)
        val id = CertificateID(digest, holder, holder.serialNumber)
        val response = BasicOCSPRespBuilder(RespID(holder.subject))
            .addResponse(id, CertificateStatus.GOOD, validFrom, validTo, null)
            .build(JcaContentSignerBuilder("SHA256withRSA").build(key.private), arrayOf(holder), validFrom)
        return OCSPRespBuilder().build(OCSPRespBuilder.SUCCESSFUL, response).encoded
    }

    private fun crl(holder: X509CertificateHolder, key: KeyPair): ByteArray =
        X509v2CRLBuilder(holder.subject, validFrom).setNextUpdate(validTo)
            .build(JcaContentSignerBuilder("SHA256withRSA").build(key.private)).encoded

    companion object {
        private val validFrom = Date(1_735_689_600_000L)
        private val validTo = Date(1_893_456_000_000L)

        @JvmStatic
        @Parameterized.Parameters(name = "{0} signatures, indirect VRI and arrays = {1}")
        fun cases(): List<Array<Any>> = listOf(arrayOf(1, false), arrayOf(1, true), arrayOf(2, false), arrayOf(2, true))
    }
}
