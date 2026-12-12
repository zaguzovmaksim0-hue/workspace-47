package dev.junta.firmamobile.certhealth

import dev.junta.firmamobile.certhealth.SyntheticPfx as Fixture
import java.time.Instant
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers as Pkcs
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun inspect(
    bytes: ByteArray,
    at: Instant = Fixture.now,
    password: CharArray = Fixture.passphrase(),
): HealthResult {
    val result = OfflineCertificateHealth.inspectAndClear(bytes, password, at)
    assertTrue("consumed container", bytes.all { it.toInt() == 0 })
    assertTrue("consumed password", password.all { it == '\u0000' })
    return result
}

internal fun report(bytes: ByteArray, at: Instant = Fixture.now): CertificateHealthReport {
    val result = inspect(bytes, at)
    assertTrue("Unexpected inspection: $result", result is CertificateHealthReport)
    return result as CertificateHealthReport
}

class OfflineCertificateHealthTest {
    @Test fun ordinaryPfxChecksPublicMetadataWithoutClaimingTrustOrKeyAvailability() {
        val chain = listOf(Fixture.leaf(), Fixture.issuer, Fixture.root)
        val report = report(Fixture.platform(Fixture.rsa, chain))
        assertEquals(Fixture.now, report.checkedAt)
        val leaf = report.certificates.single()
        assertEquals(Fixture.start, leaf.period.notBefore)
        assertEquals(Fixture.end, leaf.period.notAfter)
        assertEquals(TimeStatus.CURRENT, leaf.period.status)
        assertEquals(UsageFlag.SET, leaf.usage.digitalSignature)
        assertEquals(UsageFlag.NOT_SET, leaf.usage.contentCommitment)
        assertEquals(ClientAuth.EXPLICIT, leaf.usage.clientAuth)
        assertEquals(PolicyHint.FNMT_PERSONAL, leaf.policy)
        assertEquals(ChainExtent.ROOT_INCLUDED, leaf.chain.extent)
        assertEquals(PathCheck.LOCALLY_VALID, leaf.chain.path)
        assertEquals(3, leaf.chain.length)
        assertTrue(Unchecked.TRUST in report.notChecked)
        assertTrue(Unchecked.REVOCATION in report.notChecked)
        assertTrue(Unchecked.KEY_MATCH in report.notChecked)
        val section = report.sections.single { it.certificateCount == 3 }
        assertEquals(SectionStatus.OPENED, section.status)
        assertEquals(Protection.PBES2_AES_256_CBC, section.envelope.cipher)
        assertEquals(Protection.PBES2_AES_256_CBC, report.sections.flatMap { it.keyBags }.single().cipher)
        assertFalse(report.hasLegacyEncryption)
        for (secret in listOf("Synthetic private subject", "synthetic-health-input", Fixture.ALIAS, "AC FNMT")) {
            assertFalse(report.toString().contains(secret))
        }
    }

    @Test fun legacyEcAndModernCanCoexistAndPrivateKeysAreNotDecrypted() {
        val leaf = Fixture.leaf(
            key = Fixture.ec,
            policies = listOf(Fixture.REPRESENTATIVE),
            usage = KeyUsage.nonRepudiation,
            clientPurposes = listOf(KeyPurposeId.id_kp_serverAuth),
        )
        val chain = listOf(Fixture.root, leaf, Fixture.issuer)
        val report = report(Fixture.pfx(
            chain, listOf(Fixture.ec), Pkcs.pbeWithSHAAnd40BitRC2_CBC,
            Pkcs.pbeWithSHAAnd3_KeyTripleDES_CBC, separateKeyPassword = true,
        ))
        assertEquals(Protection.PKCS12_RC2_40, report.sections.last().envelope.cipher)
        assertEquals(Protection.PKCS12_3DES, report.sections.first().keyBags.single().cipher)
        assertTrue(report.hasLegacyEncryption)
        val health = report.certificates.single()
        assertEquals(PolicyHint.FNMT_REPRESENTATIVE, health.policy)
        assertEquals(UsageFlag.NOT_SET, health.usage.digitalSignature)
        assertEquals(UsageFlag.SET, health.usage.contentCommitment)
        assertEquals(ClientAuth.EXCLUDED, health.usage.clientAuth)
        assertEquals(PathCheck.LOCALLY_VALID, health.chain.path)
        val mixed = report(Fixture.pfx(chain, listOf(Fixture.ec), Pkcs.pbeWithSHAAnd3_KeyTripleDES_CBC))
        assertEquals(Protection.PKCS12_3DES, mixed.sections.last().envelope.cipher)
        assertEquals(Protection.PBES2_AES_256_CBC, mixed.sections.first().keyBags.single().cipher)
        assertTrue(mixed.hasLegacyEncryption)
    }

    @Test fun wrongPasswordAndInvalidBytesNeverReturnDetails() {
        val pfx = Fixture.pfx(listOf(Fixture.leaf()), listOf(Fixture.rsa))
        assertEquals(HealthFailure.INVALID_PASSWORD_OR_CONTAINER, inspect(pfx, password = "incorrect".toCharArray()))
        assertEquals(HealthFailure.INVALID_PASSWORD_OR_CONTAINER, inspect(byteArrayOf(1, 2, 3)))
        assertEquals(HealthFailure.LIMIT_EXCEEDED, inspect(ByteArray(1_048_577)))
    }
}
