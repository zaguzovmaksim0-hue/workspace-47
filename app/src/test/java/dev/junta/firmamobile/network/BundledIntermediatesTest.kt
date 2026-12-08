package dev.junta.firmamobile.network

import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Base64
import kotlin.random.Random
import javax.naming.ldap.LdapName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BundledIntermediatesTest {
    @Test
    fun `bundled ACCOMP certificate matches pinned identity`() {
        val certificate = BundledIntermediates.certificates.single()
        assertEquals(BundledIntermediates.ACCOMP_SHA256, sha256(certificate.encoded))
        assertEquals("AC Componentes Informáticos", organizationalUnit(certificate.subjectX500Principal))
        assertEquals("AC RAIZ FNMT-RCM", organizationalUnit(certificate.issuerX500Principal))
        assertEquals(
            LocalDate.of(2028, 6, 24),
            certificate.notAfter.toInstant().atZone(ZoneOffset.UTC).toLocalDate(),
        )
    }

    @Test
    fun acceptsWhitespaceButRejectsAdditionalOrModifiedCertificateBytes() {
        val pinned = BundledIntermediates.certificates.single()
        val der = pinned.encoded
        val pem = pemOf(der)
        assertEquals(pinned, BundledIntermediates.parsePinnedCertificate("\n\r\t$pem\n "))
        assertNull(BundledIntermediates.parsePinnedCertificate("$pem\n$pem"))
        assertNull(BundledIntermediates.parsePinnedCertificate(pemOf(der + byteArrayOf(0))))
        assertNull(BundledIntermediates.parsePinnedCertificate(pemOf(der + der)))

        val random = Random(20261208)
        val whitespace = listOf(" ", "\t", "\n", "\r\n")
        repeat(24) {
            val prefix = whitespace.random(random).repeat(random.nextInt(1, 5))
            val suffix = whitespace.random(random).repeat(random.nextInt(1, 5))
            assertEquals(pinned, BundledIntermediates.parsePinnedCertificate(prefix + pem + suffix))
            val modified = der.copyOf()
            val index = random.nextInt(modified.size)
            modified[index] = (modified[index].toInt() xor 1).toByte()
            assertNull(BundledIntermediates.parsePinnedCertificate(pemOf(modified)))
        }
    }

    private fun pemOf(der: ByteArray): String =
        "-----BEGIN CERTIFICATE-----\n" + Base64.getEncoder().encodeToString(der) + "\n-----END CERTIFICATE-----"

    private fun organizationalUnit(principal: javax.security.auth.x500.X500Principal): String =
        LdapName(principal.name).rdns.first { it.type == "OU" }.value.toString()

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString(separator = ":") { byte -> "%02X".format(byte) }
}
