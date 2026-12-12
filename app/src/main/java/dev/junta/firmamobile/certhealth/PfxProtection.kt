package dev.junta.firmamobile.certhealth

import java.math.BigInteger
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.ASN1OctetString
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.DERNull
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers as Nist
import org.bouncycastle.asn1.oiw.OIWObjectIdentifiers
import org.bouncycastle.asn1.pkcs.MacData
import org.bouncycastle.asn1.pkcs.PBES2Parameters
import org.bouncycastle.asn1.pkcs.PBKDF2Params
import org.bouncycastle.asn1.pkcs.PKCS12PBEParams
import org.bouncycastle.asn1.pkcs.RC2CBCParameter
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers as Pkcs
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers.pbeWithSHAAnd2_KeyTripleDES_CBC as twoKey3DesOid
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers.pbeWithSHAAnd3_KeyTripleDES_CBC as threeKey3DesOid
import org.bouncycastle.asn1.x509.AlgorithmIdentifier

/** Bound work before handing any attacker-controlled KDF parameters to the provider. */
internal class PfxBudget {
    private var remainingIterations = MAX_TOTAL_ITERATIONS
    private var remainingBags = MAX_BAGS

    fun countBags(count: Int) {
        if (count > remainingBags) throw InspectionLimit()
        remainingBags -= count
    }

    fun checkMac(mac: MacData): Boolean {
        if (mac.mac.algorithmId.algorithm !in MAC_DIGESTS) return false
        charge(mac.iterationCount, mac.salt.size, MAX_MAC_ITERATIONS)
        return true
    }

    /** RFC 7292 Appendix C and RFC 8018 Appendix A. Never infer a cipher from a filename or MAC. */
    fun protection(id: AlgorithmIdentifier): Encryption {
        val legacy = LEGACY[id.algorithm]
        return when {
            legacy != null -> {
                require(ASN1Sequence.getInstance(id.parameters).size() == 2)
                val params = PKCS12PBEParams.getInstance(id.parameters)
                Encryption(legacy, charge(params.iterations, params.iv.size))
            }
            id.algorithm == Pkcs.id_PBES2 -> {
                require(ASN1Sequence.getInstance(id.parameters).size() == 2)
                pbes2(PBES2Parameters.getInstance(id.parameters))
            }
            else -> Encryption(Protection.UNKNOWN)
        }
    }

    private fun pbes2(params: PBES2Parameters): Encryption {
        val scheme = params.encryptionScheme
        val kdf = params.keyDerivationFunc
        val cipher = CBC[scheme.algorithm]
        if (kdf.algorithm != Pkcs.id_PBKDF2) return Encryption(Protection.UNKNOWN)
        val derivation = PBKDF2Params.getInstance(kdf.parameters)
        val prf = derivation.prf
        require(prf.parameters == null || prf.parameters == DERNull.INSTANCE)
        val protection = when {
            prf.algorithm !in SUPPORTED_PRFS -> Protection.UNKNOWN
            scheme.algorithm == Pkcs.RC2_CBC -> {
                require(RC2CBCParameter.getInstance(scheme.parameters).iv.size == LEGACY_BLOCK_BYTES)
                Protection.PBES2_RC2
            }
            cipher != null -> {
                require(ASN1OctetString.getInstance(scheme.parameters).octets.size == cipher.blockBytes)
                require(derivation.keyLength == null || derivation.keyLength == cipher.keyBytes.toBigInteger())
                cipher.protection
            }
            else -> Protection.UNKNOWN
        }
        return Encryption(protection, charge(derivation.iterationCount, derivation.salt.size))
    }

    private fun charge(iterations: BigInteger, saltSize: Int, limit: Int = MAX_ITERATIONS): Int {
        require(iterations.signum() > 0 && saltSize > 0)
        if (iterations > minOf(remainingIterations, limit).toBigInteger() || saltSize > MAX_SALT_BYTES) {
            throw InspectionLimit()
        }
        remainingIterations -= iterations.toInt()
        return iterations.toInt()
    }
}

internal class InspectionLimit : RuntimeException()

private const val MAX_BAGS = 64
// BC 1.86 writes 600,000 iterations per PBE and twice that count for the integrity MAC.
private const val MAX_MAC_ITERATIONS = 1_200_000
private const val MAX_ITERATIONS = 1_000_000
private const val MAX_TOTAL_ITERATIONS = 3_000_000
private const val MAX_SALT_BYTES = 128
private const val LEGACY_BLOCK_BYTES = 8
private const val TRIPLE_DES_KEY_BYTES = 24
private const val AES_BLOCK_BYTES = 16
private const val AES_128_KEY_BYTES = 16
private const val AES_192_KEY_BYTES = 24
private const val AES_256_KEY_BYTES = 32
private val MAC_DIGESTS = setOf(
    OIWObjectIdentifiers.idSHA1, Nist.id_sha224, Nist.id_sha256, Nist.id_sha384, Nist.id_sha512,
)
private val SUPPORTED_PRFS = setOf(
    Pkcs.id_hmacWithSHA1, Pkcs.id_hmacWithSHA224, Pkcs.id_hmacWithSHA256,
    Pkcs.id_hmacWithSHA384, Pkcs.id_hmacWithSHA512,
)
private val LEGACY = mapOf(
    Pkcs.pbeWithSHAAnd40BitRC2_CBC to Protection.PKCS12_RC2_40,
    Pkcs.pbeWithSHAAnd128BitRC2_CBC to Protection.PKCS12_RC2_128,
    twoKey3DesOid to Protection.PKCS12_2KEY_3DES,
    threeKey3DesOid to Protection.PKCS12_3DES,
)

private data class Cbc(val protection: Protection, val keyBytes: Int, val blockBytes: Int)
private val CBC: Map<ASN1ObjectIdentifier, Cbc> = mapOf(
    Pkcs.des_EDE3_CBC to Cbc(Protection.PBES2_3DES, TRIPLE_DES_KEY_BYTES, LEGACY_BLOCK_BYTES),
    Nist.id_aes128_CBC to Cbc(Protection.PBES2_AES_128_CBC, AES_128_KEY_BYTES, AES_BLOCK_BYTES),
    Nist.id_aes192_CBC to Cbc(Protection.PBES2_AES_192_CBC, AES_192_KEY_BYTES, AES_BLOCK_BYTES),
    Nist.id_aes256_CBC to Cbc(Protection.PBES2_AES_256_CBC, AES_256_KEY_BYTES, AES_BLOCK_BYTES),
)
