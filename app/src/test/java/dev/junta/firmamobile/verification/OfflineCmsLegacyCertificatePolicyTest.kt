package dev.junta.firmamobile.verification

import java.math.BigInteger
import kotlin.random.Random
import org.bouncycastle.asn1.ASN1Encodable
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.DERIA5String
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.DERTaggedObject
import org.bouncycastle.asn1.DERUTF8String
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.GeneralName
import org.junit.Assert.assertThrows
import org.junit.Test

class OfflineCmsLegacyCertificatePolicyTest {
    @Test
    fun rejectsNonSequenceRootAndInvalidOuterArity() {
        val f = OfflineCadesFixtures()
        val hash = f.certificateHash("SHA-1")
        val validCerts = f.sequence(f.certId(hash = hash))

        assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
            OfflineCmsLegacyCertificatePolicy.validate(DEROctetString(hash), f.certificate)
        }
        assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
            OfflineCmsLegacyCertificatePolicy.validate(ASN1Integer(1L), f.certificate)
        }
        assertThrows(IllegalArgumentException::class.java) {
            OfflineCmsLegacyCertificatePolicy.validate(f.sequence(), f.certificate)
        }
        assertThrows(IllegalArgumentException::class.java) {
            OfflineCmsLegacyCertificatePolicy.validate(
                f.sequence(validCerts, f.sequence(), f.sequence()),
                f.certificate,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            OfflineCmsLegacyCertificatePolicy.validate(f.sequence(f.sequence()), f.certificate)
        }
    }

    @Test
    fun enforcesListBudgetOfThirtyTwoForCertsAndPolicies() {
        val f = OfflineCadesFixtures()
        val random = Random(13038)
        val leaf = f.certId(hash = f.certificateHash("SHA-1"), issuerSerial = f.issuerSerial())
        val extra31 = List(31) { f.certId(hash = random.nextBytes(20)) }
        val maxCerts = f.sequence(leaf, *extra31.toTypedArray())
        val maxPolicies = f.sequence(*List(32) { i -> f.sequence(ASN1ObjectIdentifier("1.2.3.$i")) }.toTypedArray())

        OfflineCmsLegacyCertificatePolicy.validate(f.sequence(maxCerts, maxPolicies), f.certificate)

        val tooManyCerts = f.sequence(leaf, *List(32) { f.certId(hash = random.nextBytes(20)) }.toTypedArray())
        assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
            OfflineCmsLegacyCertificatePolicy.validate(f.sequence(tooManyCerts), f.certificate)
        }

        val tooManyPolicies = f.sequence(*List(33) { i -> f.sequence(ASN1ObjectIdentifier("1.2.4.$i")) }.toTypedArray())
        assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
            OfflineCmsLegacyCertificatePolicy.validate(f.sequence(f.sequence(leaf), tooManyPolicies), f.certificate)
        }
    }

    @Test
    fun validatesLeafHashAndIssuerSerialBoundaries() {
        val f = OfflineCadesFixtures()
        val hash = f.certificateHash("SHA-1")

        OfflineCmsLegacyCertificatePolicy.validate(f.sequence(f.sequence(f.certId(hash = hash))), f.certificate)
        OfflineCmsLegacyCertificatePolicy.validate(
            f.sequence(f.sequence(f.certId(hash = hash, issuerSerial = f.issuerSerial()))),
            f.certificate,
        )

        val wrongIssuer = f.issuerSerial(issuer = X500Name("CN=Other Issuer"))
        val wrongSerial = f.issuerSerial(serial = f.certificate.serialNumber.add(BigInteger.ONE))
        val zeroSerial = f.issuerSerial(serial = BigInteger.ZERO)
        val negativeSerial = f.issuerSerial(serial = BigInteger.valueOf(-5))
        val badArityRef = f.sequence(DEROctetString(hash), f.issuerSerial(), ASN1Integer(1L))
        for (badRef in listOf(
            f.certId(hash = hash, issuerSerial = wrongIssuer),
            f.certId(hash = hash, issuerSerial = wrongSerial),
            f.certId(hash = hash, issuerSerial = zeroSerial),
            f.certId(hash = hash, issuerSerial = negativeSerial),
            badArityRef,
            f.sequence(),
        )) {
            assertThrows(IllegalArgumentException::class.java) {
                OfflineCmsLegacyCertificatePolicy.validate(f.sequence(f.sequence(badRef)), f.certificate)
            }
        }

        val dnsGeneralName = f.sequence(
            f.sequence(DERTaggedObject(false, GeneralName.dNSName, DERIA5String("sede.gob.es"))),
            ASN1Integer(f.certificate.serialNumber),
        )
        assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
            OfflineCmsLegacyCertificatePolicy.validate(
                f.sequence(f.sequence(f.certId(hash = hash, issuerSerial = dnsGeneralName))),
                f.certificate,
            )
        }
    }

    @Test
    fun validatesOptionalPolicyListAndQualifierConstraints() {
        val f = OfflineCadesFixtures()
        val leafSeq = f.sequence(f.certId(hash = f.certificateHash("SHA-1")))
        val oid = ASN1ObjectIdentifier("1.3.6.1.4.1.9999.1")
        val qualifierOid = ASN1ObjectIdentifier("1.3.6.1.5.5.7.2.2")
        val validQualifier = f.sequence(qualifierOid, DERUTF8String("notice"))

        OfflineCmsLegacyCertificatePolicy.validate(f.sequence(leafSeq, f.sequence()), f.certificate)
        val maxQualifiers = f.sequence(*List(32) { validQualifier }.toTypedArray())
        OfflineCmsLegacyCertificatePolicy.validate(
            f.sequence(leafSeq, f.sequence(f.sequence(oid, maxQualifiers))),
            f.certificate,
        )

        val tooManyQualifiers = f.sequence(*List(33) { validQualifier }.toTypedArray())
        assertThrows(OfflineCmsUnsupportedProfileException::class.java) {
            OfflineCmsLegacyCertificatePolicy.validate(
                f.sequence(leafSeq, f.sequence(f.sequence(oid, tooManyQualifiers))),
                f.certificate,
            )
        }

        val malformedPolicies = listOf(
            f.sequence(f.sequence()),
            f.sequence(f.sequence(oid, f.sequence())),
            f.sequence(f.sequence(oid, f.sequence(f.sequence(qualifierOid)))),
            f.sequence(f.sequence(oid, f.sequence(f.sequence(qualifierOid, DERUTF8String("a"), ASN1Integer(1L))))),
            f.sequence(f.sequence(oid, f.sequence(validQualifier), ASN1Integer(2L))),
        )
        for (badPolicies in malformedPolicies) {
            assertThrows(IllegalArgumentException::class.java) {
                OfflineCmsLegacyCertificatePolicy.validate(f.sequence(leafSeq, badPolicies), f.certificate)
            }
        }
    }

    @Test
    fun seededValidStructuresWithExtraAuthCertsAndPoliciesPass() {
        val f = OfflineCadesFixtures()
        val random = Random(13038)
        val leafHash = f.certificateHash("SHA-1")

        repeat(40) { iteration ->
            val leaf = if (random.nextBoolean()) {
                f.certId(hash = leafHash, issuerSerial = f.issuerSerial())
            } else {
                f.certId(hash = leafHash)
            }
            val extraCount = random.nextInt(0, 12)
            val extras = List(extraCount) { idx ->
                val issuerSerial = if (random.nextBoolean()) {
                    f.issuerSerial(
                        issuer = X500Name("CN=Auth-$iteration-$idx"),
                        serial = BigInteger.valueOf(random.nextLong(1L, 1_000_000L)),
                    )
                } else {
                    null
                }
                f.certId(hash = random.nextBytes(20), issuerSerial = issuerSerial)
            }
            val certSeq = f.sequence(leaf, *extras.toTypedArray())
            val binding: ASN1Encodable = if (random.nextBoolean()) {
                f.sequence(certSeq, randomPolicies(f, random))
            } else {
                f.sequence(certSeq)
            }
            OfflineCmsLegacyCertificatePolicy.validate(binding, f.certificate)
        }
    }

    private fun randomPolicies(f: OfflineCadesFixtures, random: Random): ASN1Encodable {
        val policyCount = random.nextInt(0, 8)
        val policies = List(policyCount) { pIdx ->
            val pOid = ASN1ObjectIdentifier("1.2.840.113549.1.9.$pIdx")
            if (random.nextBoolean()) {
                val qualifiers = List(random.nextInt(1, 5)) { qIdx ->
                    f.sequence(ASN1ObjectIdentifier("1.3.6.1.5.5.7.2.$qIdx"), DERUTF8String("q-$qIdx"))
                }
                f.sequence(pOid, f.sequence(*qualifiers.toTypedArray()))
            } else {
                f.sequence(pOid)
            }
        }
        return f.sequence(*policies.toTypedArray())
    }

    @Test
    fun seededInvalidHashLengthsAndLeafBitFlipsAreRejected() {
        val f = OfflineCadesFixtures()
        val random = Random(13038)
        val leafHash = f.certificateHash("SHA-1")

        repeat(50) {
            val badLength = random.nextInt(0, 48).let { if (it == 20) 21 else it }
            val badHashRef = f.certId(hash = random.nextBytes(badLength))
            assertThrows(IllegalArgumentException::class.java) {
                OfflineCmsLegacyCertificatePolicy.validate(f.sequence(f.sequence(badHashRef)), f.certificate)
            }

            val flipped = leafHash.copyOf()
            val pos = random.nextInt(flipped.size)
            flipped[pos] = (flipped[pos].toInt() xor (1 shl random.nextInt(8))).toByte()
            assertThrows(IllegalArgumentException::class.java) {
                OfflineCmsLegacyCertificatePolicy.validate(
                    f.sequence(f.sequence(f.certId(hash = flipped))),
                    f.certificate,
                )
            }
        }
    }
}
