package dev.junta.firmamobile.verification

import java.util.Random
import org.bouncycastle.asn1.DERUTF8String
import org.bouncycastle.asn1.x500.AttributeTypeAndValue
import org.bouncycastle.asn1.x500.RDN
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x500.style.BCStyle
import org.junit.Assert.assertEquals
import org.junit.Test

class OfflineSignerDisplayTest {
    @Test
    fun multiValuedRdnUsesOnlyActualCommonName() {
        val ou = AttributeTypeAndValue(BCStyle.OU, DERUTF8String("Other unit"))
        val serial = AttributeTypeAndValue(BCStyle.SERIALNUMBER, DERUTF8String("1234"))
        val cn = commonName("Actual signer")
        assertEquals("Actual signer", offlineSubjectName(subject(ou, serial, cn)))
        assertEquals("", offlineSubjectName(subject(ou, serial)))
        assertEquals("", offlineSubjectName(subject(cn, commonName("Second"))))
        assertEquals("", offlineSubjectName(X500Name(arrayOf(RDN(cn), RDN(commonName("Second"))))))
        assertEquals("AB", offlineSubjectName(subject(commonName("A\u0000\u202EB"))))
    }

    @Test
    fun seededCommonNamesRemainUnambiguousSanitizedAndBounded() {
        val random = Random(63917L)
        repeat(256) {
            val clean = "N".repeat(random.nextInt(350) + 1)
            val noisy = "\u202E\u0000" + clean
            val cn = commonName(noisy)
            val attributes = mutableListOf(
                cn,
                AttributeTypeAndValue(BCStyle.OU, DERUTF8String("OU")),
                AttributeTypeAndValue(BCStyle.SERIALNUMBER, DERUTF8String("123")),
            )
            val ambiguous = random.nextBoolean()
            if (ambiguous) attributes.add(commonName("Second"))
            java.util.Collections.shuffle(attributes, random)
            assertEquals(if (ambiguous) "" else clean.take(254), offlineSubjectName(subject(*attributes.toTypedArray())))
        }
    }

    private fun subject(vararg attributes: AttributeTypeAndValue): X500Name =
        X500Name(arrayOf(RDN(arrayOf(*attributes))))

    private fun commonName(value: String): AttributeTypeAndValue =
        AttributeTypeAndValue(BCStyle.CN, DERUTF8String(value))
}
