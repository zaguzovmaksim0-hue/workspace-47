package dev.junta.firmamobile.browser

import android.webkit.ClientCertRequest
import dev.junta.firmamobile.certificate.CertificateSummary
import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.signing.BundledBouncyCastle
import dev.junta.firmamobile.signing.issuedSyntheticIdentity
import dev.junta.firmamobile.signing.syntheticEcIdentity
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Date
import java.util.Locale
import javax.security.auth.x500.X500Principal
import kotlin.random.Random
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClientCertificateValidationPropertyTest {
    @Test
    fun seededKeyTypeSupportMatchesRsaCaseInsensitively() {
        val random = Random(13029)
        val pool = listOf("RSA", "rsa", "Rsa", "EC", "ECDSA", "DSA", "Ed25519", "")
        repeat(200) {
            val types = if (random.nextInt(10) == 0) {
                null
            } else {
                Array(random.nextInt(0, 6)) { pool[random.nextInt(pool.size)] }
            }
            val expected = types?.any { it.uppercase(Locale.ROOT) == "RSA" } == true
            assertEquals(expected, hasSupportedClientAuthKeyType(clientRequest(keyTypes = types)))
        }
    }

    @Test
    fun algorithmPolicyIntersectsRsaAndEcAndHonorsOfferedKeyTypeMatch() {
        val random = Random(13029)
        val rsa = issuedSyntheticIdentity()
        val ec = syntheticEcIdentity("secp256r1")
        val rsaClock = Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC)
        val ecClock = Clock.fixed(ec.certificate.notBefore.toInstant().plusSeconds(60), ZoneOffset.UTC)
        val policyPool = listOf(setOf("RSA"), setOf("EC"), setOf("RSA", "EC"), setOf("DSA"), emptySet())
        val offeredPool = listOf(arrayOf("RSA"), arrayOf("ecdsa"), arrayOf("EC"), arrayOf("DSA"), emptyArray(), null)
        repeat(120) {
            val useEc = random.nextBoolean()
            val identity = if (useEc) ec else rsa
            val clock = if (useEc) ecClock else rsaClock
            val allowed = policyPool[random.nextInt(policyPool.size)]
            val offered = offeredPool[random.nextInt(offeredPool.size)]
            val requireMatch = random.nextBoolean()
            val policy = ClientAuthMaterialPolicy(
                allowedKeyAlgorithms = allowed,
                requireOfferedKeyTypeMatch = requireMatch,
                requireDigitalSignatureKeyUsage = false,
                requireTlsClientAuthExtendedKeyUsage = false,
            )
            val request = clientRequest(keyTypes = offered)
            val problem = clientCertificateProblem(request, identity, policy, clock)
            assertEquals(problem?.diagnostic, clientCertificateRejection(request, identity, policy, clock))
            val algo = if (useEc) "EC" else "RSA"
            val matchedOffered = offered.orEmpty().any {
                val upper = it.uppercase(Locale.ROOT)
                upper == algo || (algo == "EC" && upper == "ECDSA")
            }
            val expected = when {
                algo !in allowed -> ClientCertificateProblem.UNSUPPORTED_KEY
                requireMatch && !matchedOffered -> ClientCertificateProblem.KEY_NOT_REQUESTED
                else -> null
            }
            assertEquals(expected, problem)
        }
    }

    @Test
    fun seededValidityWindowPreservesInclusiveEndpointsAndUnknownErrors() {
        val random = Random(13029)
        val identity = issuedSyntheticIdentity()
        val notBefore = identity.certificate.notBefore.toInstant()
        val notAfter = identity.certificate.notAfter.toInstant()
        assertNull(certificateValidityProblem(identity.certificate) { notBefore })
        assertNull(certificateValidityProblem(identity.certificate) { notAfter })
        assertEquals(
            ClientCertificateProblem.UNKNOWN_VALIDITY,
            certificateValidityProblem(identity.certificate) { throw IllegalStateException("clock error") },
        )
        repeat(150) {
            val offset = random.nextLong(1L, 86_400L * 365L)
            assertEquals(
                ClientCertificateProblem.NOT_YET_VALID,
                certificateValidityProblem(identity.certificate) { notBefore.minusSeconds(offset) },
            )
            assertEquals(
                ClientCertificateProblem.EXPIRED,
                certificateValidityProblem(identity.certificate) { notAfter.plusSeconds(offset) },
            )
        }
    }

    @Test
    fun keyUsageAndExtendedKeyUsagePoliciesEnforceRequiredPurposes() {
        val keyPair = rsaKeyPair()
        val now = Instant.parse("2030-06-01T00:00:00Z")
        val clock = Clock.fixed(now, ZoneOffset.UTC)
        val request = clientRequest(keyTypes = arrayOf("RSA"))
        val noDigSig = buildIdentity(keyPair, now, keyUsageBits = KeyUsage.keyEncipherment)
        val withDigSig = buildIdentity(keyPair, now, keyUsageBits = KeyUsage.digitalSignature)
        val serverAuthOnly = buildIdentity(
            keyPair,
            now,
            keyUsageBits = KeyUsage.digitalSignature,
            ekuOids = listOf(KeyPurposeId.id_kp_serverAuth.id),
        )
        val anyEku = buildIdentity(
            keyPair,
            now,
            keyUsageBits = KeyUsage.digitalSignature,
            ekuOids = listOf("2.5.29.37.0"),
        )
        val brokenEku = buildIdentity(keyPair, now, keyUsageBits = KeyUsage.digitalSignature, corruptEku = true)

        assertEquals(
            ClientCertificateProblem.SIGNATURE_NOT_ALLOWED,
            clientCertificateProblem(request, noDigSig, ClientAuthMaterialPolicy(), clock),
        )
        assertNull(
            clientCertificateProblem(
                request,
                noDigSig,
                ClientAuthMaterialPolicy(requireDigitalSignatureKeyUsage = false),
                clock,
            ),
        )
        assertNull(clientCertificateProblem(request, withDigSig, ClientAuthMaterialPolicy(), clock))
        assertEquals(
            ClientCertificateProblem.LOGIN_NOT_ALLOWED,
            clientCertificateProblem(request, serverAuthOnly, ClientAuthMaterialPolicy(), clock),
        )
        assertNull(
            clientCertificateProblem(
                request,
                serverAuthOnly,
                ClientAuthMaterialPolicy(requireTlsClientAuthExtendedKeyUsage = false),
                clock,
            ),
        )
        assertNull(clientCertificateProblem(request, anyEku, ClientAuthMaterialPolicy(), clock))
        assertEquals(
            ClientCertificateProblem.UNREADABLE_PURPOSE,
            clientCertificateProblem(
                request,
                brokenEku,
                ClientAuthMaterialPolicy(requireTlsClientAuthExtendedKeyUsage = false),
                clock,
            ),
        )
    }

    @Test
    fun seededIssuerPolicyValidatesEmptyListNonX500AndChainIssuers() {
        val random = Random(13029)
        val now = Instant.parse("2030-06-01T00:00:00Z")
        val clock = Clock.fixed(now, ZoneOffset.UTC)
        val basePolicy = ClientAuthMaterialPolicy(requireTlsClientAuthExtendedKeyUsage = false)
        val identity = buildChainIdentity(now)
        val emptyChainIdentity = identity.withPrivateKey { key ->
            UnlockedIdentity(key, identity.certificate, emptyList(), identity.summary)
        }
        val leafIssuer = identity.certificate.issuerX500Principal
        val rootIssuer = identity.chain.last().issuerX500Principal
        assertNotEquals(leafIssuer, rootIssuer)
        val knownIssuers = listOf(leafIssuer, rootIssuer)
        val otherIssuer = X500Principal("CN=Other Untrusted CA")
        val nonX500 = Principal { "non-x500-principal" }

        assertNull(clientCertificateProblem(clientRequest(principals = emptyArray()), identity, basePolicy, clock))
        assertEquals(
            ClientCertificateProblem.ISSUER_NOT_ACCEPTED,
            clientCertificateProblem(
                clientRequest(principals = emptyArray()),
                identity,
                basePolicy.copy(allowEmptyIssuerList = false),
                clock,
            ),
        )
        assertEquals(
            ClientCertificateProblem.ISSUER_NOT_ACCEPTED,
            clientCertificateProblem(
                clientRequest(principals = arrayOf(leafIssuer, nonX500)),
                identity,
                basePolicy,
                clock,
            ),
        )
        assertNull(
            clientCertificateProblem(clientRequest(principals = arrayOf(rootIssuer)), identity, basePolicy, clock),
        )
        assertEquals(
            ClientCertificateProblem.ISSUER_NOT_ACCEPTED,
            clientCertificateProblem(clientRequest(principals = arrayOf(otherIssuer)), identity, basePolicy, clock),
        )
        assertNull(
            clientCertificateProblem(
                clientRequest(principals = arrayOf(leafIssuer)),
                emptyChainIdentity,
                basePolicy,
                clock,
            ),
        )
        assertEquals(
            ClientCertificateProblem.ISSUER_NOT_ACCEPTED,
            clientCertificateProblem(
                clientRequest(principals = arrayOf(rootIssuer)),
                emptyChainIdentity,
                basePolicy,
                clock,
            ),
        )
        repeat(80) {
            val includeKnown = random.nextBoolean()
            val list = buildList<Principal> {
                repeat(random.nextInt(1, 4)) { add(otherIssuer) }
                if (includeKnown) add(knownIssuers[random.nextInt(knownIssuers.size)])
            }
            val problem = clientCertificateProblem(
                clientRequest(principals = list.toTypedArray()),
                identity,
                basePolicy,
                clock,
            )
            val expected = if (includeKnown) null else ClientCertificateProblem.ISSUER_NOT_ACCEPTED
            assertEquals(expected, problem)
        }
    }

    private fun clientRequest(
        keyTypes: Array<String>? = arrayOf("RSA"),
        principals: Array<Principal>? = emptyArray(),
    ): ClientCertRequest = object : ClientCertRequest() {
        override fun getHost(): String = "portal.example"
        override fun getPort(): Int = 443
        override fun getKeyTypes(): Array<String>? = keyTypes
        override fun getPrincipals(): Array<Principal>? = principals
        override fun proceed(privateKey: PrivateKey, chain: Array<X509Certificate>) = error("not used")
        override fun ignore() = Unit
        override fun cancel() = Unit
    }

    private fun rsaKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("RSA", BundledBouncyCastle.provider).apply { initialize(2048) }.generateKeyPair()

    private fun buildIdentity(
        keyPair: KeyPair,
        now: Instant,
        keyUsageBits: Int? = null,
        ekuOids: List<String>? = null,
        corruptEku: Boolean = false,
    ): UnlockedIdentity {
        val subject = X500Principal("CN=Client Cert Validation Test")
        val notBefore = Date.from(now.minusSeconds(3600))
        val notAfter = Date.from(now.plusSeconds(3600))
        val builder = JcaX509v3CertificateBuilder(
            subject,
            BigInteger.ONE,
            notBefore,
            notAfter,
            subject,
            keyPair.public,
        )
        keyUsageBits?.let { builder.addExtension(Extension.keyUsage, true, KeyUsage(it)) }
        if (corruptEku) {
            builder.addExtension(Extension.extendedKeyUsage, false, DEROctetString(byteArrayOf(0x01, 0x02)))
        } else if (ekuOids != null) {
            val purposes = ekuOids.map { KeyPurposeId.getInstance(ASN1ObjectIdentifier(it)) }.toTypedArray()
            builder.addExtension(Extension.extendedKeyUsage, false, ExtendedKeyUsage(purposes))
        }
        val signer = JcaContentSignerBuilder("SHA256withRSA")
            .setProvider(BundledBouncyCastle.provider)
            .build(keyPair.private)
        val cert = JcaX509CertificateConverter()
            .setProvider(BundledBouncyCastle.provider)
            .getCertificate(builder.build(signer))
        return UnlockedIdentity(
            keyPair.private,
            cert,
            listOf(cert),
            CertificateSummary("Test", "Test", notBefore.toInstant(), notAfter.toInstant()),
        )
    }

    private fun buildChainIdentity(now: Instant): UnlockedIdentity {
        val rootKey = rsaKeyPair()
        val intermediateKey = rsaKeyPair()
        val leafKey = rsaKeyPair()
        val rootDn = X500Principal("CN=Synthetic Root CA")
        val intermediateDn = X500Principal("CN=Synthetic Intermediate CA")
        val leafDn = X500Principal("CN=Synthetic Client Leaf")
        val notBefore = Date.from(now.minusSeconds(3600))
        val notAfter = Date.from(now.plusSeconds(3600))
        val converter = JcaX509CertificateConverter().setProvider(BundledBouncyCastle.provider)
        fun signCert(
            issuer: X500Principal,
            subject: X500Principal,
            serial: Long,
            pub: KeyPair,
            signerKey: KeyPair,
            ku: Int? = null,
        ): X509Certificate {
            val builder = JcaX509v3CertificateBuilder(
                issuer,
                BigInteger.valueOf(serial),
                notBefore,
                notAfter,
                subject,
                pub.public,
            )
            ku?.let { builder.addExtension(Extension.keyUsage, true, KeyUsage(it)) }
            val signer = JcaContentSignerBuilder("SHA256withRSA")
                .setProvider(BundledBouncyCastle.provider)
                .build(signerKey.private)
            return converter.getCertificate(builder.build(signer))
        }
        val root = signCert(rootDn, rootDn, 1L, rootKey, rootKey)
        val intermediate = signCert(rootDn, intermediateDn, 2L, intermediateKey, rootKey)
        val leaf = signCert(intermediateDn, leafDn, 3L, leafKey, intermediateKey, KeyUsage.digitalSignature)
        val summary = CertificateSummary("Leaf", "Intermediate", notBefore.toInstant(), notAfter.toInstant())
        return UnlockedIdentity(leafKey.private, leaf, listOf(leaf, intermediate, root), summary)
    }
}
