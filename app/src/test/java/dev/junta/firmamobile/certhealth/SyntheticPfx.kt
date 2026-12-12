package dev.junta.firmamobile.certhealth

import java.io.ByteArrayOutputStream
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.time.Instant
import java.util.Date
import java.util.concurrent.atomic.AtomicLong
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.DERBMPString
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers as Pkcs
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.CertificatePolicies
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.asn1.x509.PolicyInformation
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.pkcs.PKCS12PfxPduBuilder
import org.bouncycastle.pkcs.jcajce.JcaPKCS12SafeBagBuilder
import org.bouncycastle.pkcs.jcajce.JcePKCS12MacCalculatorBuilder
import org.bouncycastle.pkcs.jcajce.JcePKCSPBEOutputEncryptorBuilder

/** Ephemeral test PKI only. Fixed inputs, no files or installed provider changes. */
internal object SyntheticPfx {
    val now: Instant = Instant.parse("2030-01-01T00:00:00Z")
    val start: Instant = now.minusSeconds(86_400)
    val end: Instant = now.plusSeconds(86_400 * 30)
    const val PERSONAL = "1.3.6.1.4.1.5734.3.10.1"
    const val REPRESENTATIVE = "1.3.6.1.4.1.5734.3.11.2"
    const val DNIE_SIGNING = "2.16.724.1.2.2.2.3"
    const val DNIE_AUTH = "2.16.724.1.2.2.2.4"
    const val SUBJECT = "CN=Synthetic private subject,O=Examples,C=ES"
    const val ISSUER = "CN=AC FNMT Usuarios,O=Synthetic issuer,C=ES"
    const val ROOT = "CN=Unit root,O=Examples,C=ES"
    const val ALIAS = "not-a-public-identifier"

    private val bc = BouncyCastleProvider()
    private val serial = AtomicLong(1)
    private fun random(seed: Long) = SecureRandom.getInstance("SHA1PRNG").apply { setSeed(seed) }
    private fun curve(seed: Long) = KeyPairGenerator.getInstance("EC", bc).run {
        initialize(ECGenParameterSpec("secp256r1"), random(seed))
        generateKeyPair()
    }

    val rootKey: KeyPair = curve(70001)
    val issuerKey: KeyPair = curve(70002)
    val ec: KeyPair = curve(70003)
    val rsa: KeyPair by lazy {
        KeyPairGenerator.getInstance("RSA", bc).run {
            initialize(2048, random(70004))
            generateKeyPair()
        }
    }
    val root: X509Certificate by lazy { ca(ROOT, rootKey, pathLength = 1) }
    val issuer: X509Certificate by lazy { ca() }

    fun passphrase() = "synthetic-health-input".toCharArray()

    fun ca(
        subject: String = ISSUER,
        key: KeyPair = issuerKey,
        parent: String = ROOT,
        signer: KeyPair = rootKey,
        pathLength: Int = 0,
        usage: Int = KeyUsage.keyCertSign,
        expires: Instant = end.plusSeconds(86_400),
    ) = certificate(subject, key, parent, signer, start.minusSeconds(86_400), expires) {
        addExtension(Extension.basicConstraints, true, BasicConstraints(pathLength))
        addExtension(Extension.keyUsage, true, KeyUsage(usage))
    }

    fun leaf(
        key: KeyPair = rsa,
        policies: List<String> = listOf(PERSONAL),
        usage: Int? = KeyUsage.digitalSignature,
        clientPurposes: List<KeyPurposeId>? = listOf(KeyPurposeId.id_kp_clientAuth),
        before: Instant = start,
        after: Instant = end,
        parent: String = ISSUER,
        signer: KeyPair = issuerKey,
        extra: JcaX509v3CertificateBuilder.() -> Unit = {},
    ) = certificate(SUBJECT, key, parent, signer, before, after) {
        addExtension(Extension.basicConstraints, true, BasicConstraints(false))
        usage?.let { addExtension(Extension.keyUsage, true, KeyUsage(it)) }
        clientPurposes?.let { addExtension(Extension.extendedKeyUsage, false, ExtendedKeyUsage(it.toTypedArray())) }
        if (policies.isNotEmpty()) {
            val identifiers = policies.map { PolicyInformation(ASN1ObjectIdentifier(it)) }
            addExtension(Extension.certificatePolicies, false, CertificatePolicies(identifiers.toTypedArray()))
        }
        extra()
    }

    private fun certificate(
        name: String,
        key: KeyPair,
        parent: String,
        issuerPair: KeyPair,
        before: Instant,
        after: Instant,
        configure: JcaX509v3CertificateBuilder.() -> Unit,
    ): X509Certificate {
        val number = serial.getAndIncrement()
        val builder = JcaX509v3CertificateBuilder(
            X500Name(parent), number.toBigInteger(), Date.from(before), Date.from(after), X500Name(name), key.public,
        ).apply(configure)
        val signature = if (issuerPair.public.algorithm == "RSA") "SHA256withRSA" else "SHA256withECDSA"
        val signer = JcaContentSignerBuilder(signature).setProvider(bc)
            .setSecureRandom(random(98000 + number)).build(issuerPair.private)
        return JcaX509CertificateConverter().setProvider(bc).getCertificate(builder.build(signer))
    }

    /** An independent standard Java writer, including ordinary alias/localKeyId attributes. */
    fun platform(key: KeyPair, chain: List<X509Certificate>, variant: String? = null): ByteArray {
        val password = passphrase()
        val bytes = object : ByteArrayOutputStream() {
            fun clear() = buf.fill(0)
        }
        return try {
            val store = if (variant == null) KeyStore.getInstance("PKCS12") else KeyStore.getInstance(variant, bc)
            store.load(null, password)
            store.setKeyEntry(ALIAS, key.private, password, chain.toTypedArray())
            store.store(bytes, password)
            bytes.toByteArray()
        } finally {
            bytes.clear()
            password.fill('\u0000')
        }
    }

    fun pfx(
        certificates: List<X509Certificate>,
        keys: List<KeyPair> = emptyList(),
        certCipher: ASN1ObjectIdentifier? = NISTObjectIdentifiers.id_aes256_CBC,
        keyCipher: ASN1ObjectIdentifier = NISTObjectIdentifiers.id_aes256_CBC,
        separateKeyPassword: Boolean = false,
        separateSectionPassword: Boolean = false,
        more: PKCS12PfxPduBuilder.() -> Unit = {},
    ): ByteArray {
        val password = passphrase()
        val keyPassword = if (separateKeyPassword) "unused-key-secret".toCharArray() else password
        val certPassword = if (separateSectionPassword) "unavailable-section".toCharArray() else password
        fun encrypt(oid: ASN1ObjectIdentifier, pass: CharArray) = JcePKCSPBEOutputEncryptorBuilder(oid)
            .setProvider(bc).setIterationCount(2048).setRandom(random(82921)).build(pass)
        return try {
            val builder = PKCS12PfxPduBuilder()
            for (key in keys) {
                val bag = JcaPKCS12SafeBagBuilder(key.private, encrypt(keyCipher, keyPassword))
                    .addBagAttribute(Pkcs.pkcs_9_at_friendlyName, DERBMPString(ALIAS))
                builder.addData(bag.build())
            }
            val certs = certificates.map { JcaPKCS12SafeBagBuilder(it).build() }
            if (certCipher == null) certs.forEach(builder::addData)
            else builder.addEncryptedData(encrypt(certCipher, certPassword), certs.toTypedArray())
            builder.more()
            val mac = JcePKCS12MacCalculatorBuilder(NISTObjectIdentifiers.id_sha256)
                .setProvider(bc).setIterationCount(2048)
            builder.build(mac, password).encoded
        } finally {
            password.fill('\u0000')
            keyPassword.fill('\u0000')
            certPassword.fill('\u0000')
        }
    }
}
