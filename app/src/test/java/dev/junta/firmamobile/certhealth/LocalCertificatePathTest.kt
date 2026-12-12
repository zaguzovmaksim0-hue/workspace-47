package dev.junta.firmamobile.certhealth

import dev.junta.firmamobile.certhealth.SyntheticPfx as Fixture
import java.security.cert.X509Certificate
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.DERNull
import org.bouncycastle.asn1.x509.KeyUsage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalCertificatePathTest {
    private fun chain(vararg bundle: X509Certificate) =
        report(Fixture.pfx(bundle.toList())).certificates.single().chain

    @Test fun noDiscoveryOrGuessingForIncompleteAmbiguousAndCyclicChains() {
        val leaf = Fixture.leaf()
        val missingIssuer = chain(leaf, Fixture.root)
        assertEquals(ChainHealth(ChainExtent.MISSING_ISSUER, 1, PathCheck.NOT_CHECKED), missingIssuer)
        assertEquals(ChainHealth(ChainExtent.MISSING_ISSUER, 2, PathCheck.NOT_CHECKED), chain(leaf, Fixture.issuer))
        val alternate = Fixture.ca(key = Fixture.ec)
        val ambiguous = chain(Fixture.issuer, alternate, Fixture.root, leaf)
        assertEquals(ChainExtent.AMBIGUOUS_ISSUER, ambiguous.extent)
        assertEquals(PathCheck.NOT_CHECKED, ambiguous.path)
        val loop = Fixture.ca(Fixture.ROOT, Fixture.rootKey, Fixture.ISSUER, Fixture.issuerKey)
        assertEquals(ChainExtent.CYCLE, chain(leaf, Fixture.issuer, loop).extent)
        val self = Fixture.leaf(key = Fixture.ec, parent = Fixture.SUBJECT, signer = Fixture.ec)
        assertEquals(ChainExtent.SELF_ISSUED_LEAF, chain(self).extent)
    }

    @Test fun aCompleteNamedChainCanHaveInvalidSignaturesConstraintsOrAuthorityTime() {
        val leaf = Fixture.leaf()
        val tampered = chain(leaf, Fixture.ca(key = Fixture.ec), Fixture.root)
        assertEquals(ChainExtent.ROOT_INCLUDED, tampered.extent)
        assertEquals(PathCheck.INVALID_SIGNATURE, tampered.path)
        val wrongRootSignature = Fixture.ca(Fixture.ROOT, Fixture.rootKey, signer = Fixture.ec, pathLength = 1)
        assertEquals(PathCheck.INVALID_SIGNATURE, chain(leaf, Fixture.issuer, wrongRootSignature).path)
        val cannotIssue = Fixture.ca(usage = KeyUsage.digitalSignature)
        assertEquals(PathCheck.INVALID_CA, chain(leaf, cannotIssue, Fixture.root).path)
        val rootPathLengthZero = Fixture.ca(Fixture.ROOT, Fixture.rootKey)
        assertEquals(PathCheck.INVALID_CA, chain(leaf, Fixture.issuer, rootPathLengthZero).path)
        val expiredIssuer = Fixture.ca(expires = Fixture.now.minusSeconds(1))
        assertEquals(PathCheck.INVALID_TIME, chain(leaf, expiredIssuer, Fixture.root).path)
        val expiredLeaf = Fixture.leaf(after = Fixture.now.minusSeconds(1))
        assertEquals(PathCheck.INVALID_TIME, chain(expiredLeaf, Fixture.issuer, Fixture.root).path)
    }

    @Test fun signaturesAloneDoNotMakeAnUnknownCriticalExtensionAcceptable() {
        val leaf = Fixture.leaf { addExtension(ASN1ObjectIdentifier("1.2.3.4.5.60"), true, DERNull.INSTANCE) }
        assertEquals(PathCheck.PKIX_REJECTED, chain(leaf, Fixture.issuer, Fixture.root).path)
    }

    @Test fun rsaIssuedEcChainDoesNotDependOnTheOrderOfCertificateBags() {
        val leaf = Fixture.leaf(key = Fixture.ec, signer = Fixture.rsa)
        val ca = Fixture.ca(key = Fixture.rsa)
        val random = kotlin.random.Random(860512)
        repeat(12) {
            val certs = listOf(leaf, ca, Fixture.root).shuffled(random)
            val actual = chain(*certs.toTypedArray())
            assertEquals(ChainHealth(ChainExtent.ROOT_INCLUDED, 3, PathCheck.LOCALLY_VALID), actual)
        }
    }

    @Test fun duplicateParentsAreDeduplicatedAndNoFirstIdentityIsSelected() {
        val leaf = Fixture.leaf()
        assertEquals(PathCheck.LOCALLY_VALID, chain(leaf, Fixture.root, Fixture.root, Fixture.issuer).path)
        val another = Fixture.leaf(key = Fixture.ec, policies = listOf(Fixture.REPRESENTATIVE))
        val bundle = Fixture.pfx(listOf(leaf, Fixture.issuer, another, Fixture.root), listOf(Fixture.rsa, Fixture.ec))
        val report = report(bundle)
        assertEquals(2, report.certificates.size)
        assertEquals(2, report.sections.sumOf { it.keyBags.size })
        assertTrue(report.certificates.all { it.chain.path == PathCheck.LOCALLY_VALID })
        assertTrue(report(Fixture.pfx(listOf(Fixture.root))).certificates.isEmpty())
    }
}
