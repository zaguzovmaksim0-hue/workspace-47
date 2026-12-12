package dev.junta.firmamobile.certhealth

import dev.junta.firmamobile.signing.BundledBouncyCastle
import java.security.cert.X509Certificate
import java.time.Instant
import java.util.concurrent.CancellationException
import org.bouncycastle.asn1.ASN1InputStream
import org.bouncycastle.asn1.ASN1OctetString
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.pkcs.CertBag
import org.bouncycastle.asn1.pkcs.ContentInfo
import org.bouncycastle.asn1.pkcs.EncryptedData
import org.bouncycastle.asn1.pkcs.EncryptedPrivateKeyInfo
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers as Pkcs
import org.bouncycastle.asn1.pkcs.Pfx
import org.bouncycastle.asn1.pkcs.SafeBag
import org.bouncycastle.pkcs.PKCS12PfxPdu
import org.bouncycastle.pkcs.jcajce.JcePKCS12MacCalculatorBuilderProvider
import org.bouncycastle.pkcs.jcajce.JcePKCSPBEInputDecryptorProviderBuilder

/**
 * Offline, single-password inspection, to be called off the UI thread. Transfers ownership
 * of BOTH arrays: the caller must bound acquisition and relinquish them until return.
 * No KeyStore, key recovery, signing, network lookups, fallback passwords or persistence.
 * We clear owned buffers on all exits; provider-internal copies cannot be guaranteed erased.
 */
internal object OfflineCertificateHealth {
    const val MAX_PFX_BYTES = 1_048_576
    const val MAX_PASSWORD_CHARS = 1024

    fun inspectAndClear(pfx: ByteArray, password: CharArray, at: Instant): HealthResult = try {
        if (pfx.size > MAX_PFX_BYTES || password.size > MAX_PASSWORD_CHARS) {
            HealthFailure.LIMIT_EXCEEDED
        } else {
            val container = Pfx.getInstance(ASN1Sequence.getInstance(pfx))
            val budget = PfxBudget()
            val mac = container.macData
            when {
                container.authSafe.contentType != Pkcs.data -> HealthFailure.UNSUPPORTED_INTEGRITY
                mac == null -> HealthFailure.MAC_REQUIRED
                !budget.checkMac(mac) -> HealthFailure.UNSUPPORTED_INTEGRITY
                else -> inspectAuthenticated(container, budget, password, at)
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: InspectionLimit) {
        HealthFailure.LIMIT_EXCEEDED
    } catch (_: Exception) {
        // Neither provider exceptions nor their messages are suitable for displaying or logging.
        HealthFailure.INVALID_PASSWORD_OR_CONTAINER
    } finally {
        password.fill('\u0000')
        pfx.fill(0)
    }

    private fun inspectAuthenticated(
        container: Pfx,
        budget: PfxBudget,
        password: CharArray,
        at: Instant,
    ): HealthResult {
        val macBuilder = JcePKCS12MacCalculatorBuilderProvider().setProvider(BundledBouncyCastle.provider)
        val pdu = PKCS12PfxPdu(container)
        val contents = ASN1OctetString.getInstance(container.authSafe.content).octets
        return contents.useAndClear {
            require(pdu.isMacValid(macBuilder, password))
            val sections = ASN1Sequence.getInstance(it)
            if (sections.size() > MAX_SECTIONS) throw InspectionLimit()
            val reader = SectionReader(budget)
            val observations = sections.map { section -> reader.read(ContentInfo.getInstance(section), password) }
            CertificateHealthReport(at, inspectCertificates(reader.certificates.distinct(), at), observations)
        }
    }
}

private class SectionReader(private val budget: PfxBudget) {
    val certificates = mutableListOf<X509Certificate>()

    fun read(info: ContentInfo, password: CharArray): SafeSection = when (info.contentType) {
        Pkcs.data -> ASN1OctetString.getInstance(info.content).octets.useAndClear {
            inspectBags(ASN1Sequence.getInstance(it), Encryption(Protection.NONE))
        }
        Pkcs.encryptedData -> encrypted(EncryptedData.getInstance(info.content), password)
        else -> SafeSection(Encryption(Protection.UNKNOWN), SectionStatus.UNSUPPORTED)
    }

    private fun encrypted(section: EncryptedData, password: CharArray): SafeSection {
        val encryption = budget.protection(section.encryptionAlgorithm)
        if (encryption.cipher in UNSUPPORTED_CIPHERS || section.contentType != Pkcs.data) {
            return SafeSection(encryption, SectionStatus.UNSUPPORTED)
        }
        val bags = try {
            section.content.octets.useAndClear { decryptSection(section, it, password) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Wrong section passwords can fail at padding OR at ASN.1 decoding. Never guess a second password.
            null
        }
        return if (bags == null) SafeSection(encryption, SectionStatus.COULD_NOT_OPEN)
        else inspectBags(bags, encryption)
    }

    private fun inspectBags(sequence: ASN1Sequence, encryption: Encryption): SafeSection {
        budget.countBags(sequence.size())
        val initial = certificates.size
        val keys = mutableListOf<Encryption>()
        var unknown = 0
        for (element in sequence) {
            val bag = SafeBag.getInstance(element)
            when (bag.bagId) {
                Pkcs.pkcs8ShroudedKeyBag -> {
                    val header = EncryptedPrivateKeyInfo.getInstance(bag.bagValue)
                    keys += budget.protection(header.encryptionAlgorithm)
                }
                Pkcs.keyBag -> keys += Encryption(Protection.NONE)
                Pkcs.certBag -> if (!addCertificate(CertBag.getInstance(bag.bagValue))) unknown++
                else -> unknown++ // No recursion into nested safeContents or access to unrelated secrets.
            }
        }
        return SafeSection(encryption, SectionStatus.OPENED, certificates.size - initial, keys, unknown)
    }

    private fun addCertificate(bag: CertBag): Boolean {
        if (bag.certId != Pkcs.x509Certificate) return false
        ASN1OctetString.getInstance(bag.certValue).octets.useAndClear {
            if (it.size > MAX_CERTIFICATE_BYTES || certificates.size >= MAX_CERTIFICATES) throw InspectionLimit()
            certificates += readCertificate(it)
        }
        return true
    }
}

/** Allowlisted CBC plaintext cannot exceed ciphertext. Do not allocate based on inner length fields. */
private fun decryptSection(section: EncryptedData, ciphertext: ByteArray, password: CharArray): ASN1Sequence {
    val decryptor = JcePKCSPBEInputDecryptorProviderBuilder().setProvider(BundledBouncyCastle.provider)
        .build(password).get(section.encryptionAlgorithm)
    return ByteArray(ciphertext.size).useAndClear { clear ->
        val size = decryptor.getInputStream(ciphertext.inputStream()).use { input ->
            var offset = 0
            while (offset < clear.size) {
                val count = input.read(clear, offset, clear.size - offset)
                if (count < 0) break
                require(count > 0)
                offset += count
            }
            require(offset in 1 until clear.size)
            offset
        }
        ASN1InputStream(clear.inputStream(0, size), size).use { stream ->
            val sequence = stream.readObject() as ASN1Sequence
            require(stream.readObject() == null)
            sequence
        }
    }
}

private inline fun <T> ByteArray.useAndClear(block: (ByteArray) -> T): T = try {
    block(this)
} finally {
    fill(0)
}

// PBES2 RC2 has variable key sizes. Recognize the declaration but do not guess how to open it.
private val UNSUPPORTED_CIPHERS = setOf(Protection.UNKNOWN, Protection.PBES2_RC2)
private const val MAX_SECTIONS = 16
private const val MAX_CERTIFICATES = 16
private const val MAX_CERTIFICATE_BYTES = 65_536
