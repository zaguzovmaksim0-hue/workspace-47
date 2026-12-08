package dev.junta.firmamobile.afirma.servlet

import java.io.ByteArrayInputStream
import java.io.Closeable
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Date
import java.util.Locale
import java.nio.ByteBuffer
import java.text.Normalizer
import org.bouncycastle.asn1.ASN1String
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x500.style.BCStyle

/** Request-local certificate-selection constraints, not trust validation or
 * permission to use a key. Certificate bytes and qualified serial numbers never
 * become diagnostic strings. */
internal class NativeCertificateConstraint private constructor(
    private val predicates: List<Predicate>,
    private val exactRequired: Boolean,
    private var exact: ByteArray?,
    private val groups: List<NativeCertificateConstraint> = emptyList(),
) : Closeable {
    private var closed = false

    val requiresExactCertificate: Boolean
        get() = exactRequired

    @Synchronized fun copy(): NativeCertificateConstraint {
        check(!closed) { "Certificate constraint is closed" }
        return NativeCertificateConstraint(predicates, exactRequired, exact?.copyOf(), groups.map { it.copy() })
    }

    @Synchronized fun matches(certificate: X509Certificate): Boolean {
        if (closed) return false
        return if (groups.isNotEmpty()) groups.any { it.matches(certificate) } else matchesClause(certificate)
    }

    private fun matchesClause(certificate: X509Certificate): Boolean {
        val expected = exact
        return predicates.all { predicate -> runCatching { predicate.matches(certificate) }.getOrDefault(false) } &&
            (expected == null || runCatching {
                val actual = certificate.encoded
                try { actual.size <= MAX_CERT_BYTES && MessageDigest.isEqual(expected, actual) }
                finally { actual.fill(0) }
            }.getOrDefault(false))
    }

    @Synchronized override fun close() {
        closed = true
        exact?.fill(0)
        exact = null
        groups.forEach { it.close() }
    }

    override fun toString(): String =
        "NativeCertificateConstraint(exactCertificate=$requiresExactCertificate, filters=${predicates.size})"

    private sealed interface Predicate {
        fun matches(certificate: X509Certificate): Boolean
    }

    /** Upstream maps a bare or true nonexpired value to hiding expired
     * certificates. NativeAfirmaOperation.certificateCompatible also rejects
     * expired certificates; retain that stricter behavior rather than weaken it. */
    private object NonExpired : Predicate {
        override fun matches(certificate: X509Certificate): Boolean =
            certificate.notAfter.after(Date())
    }

    /** Upstream AuthCertificateFilter accepts every certificate except a DNIe
     * signing certificate. */
    private object AuthCertificate : Predicate {
        override fun matches(certificate: X509Certificate): Boolean =
            !certificate.isDniCertificateWithUsage(SIGN_CERT_USAGE_INDEX)
    }

    /** AutoFirma excludes the DNIe authentication key, not every ordinary digital-signature key. */
    private object SigningCertificate : Predicate {
        override fun matches(certificate: X509Certificate): Boolean = !certificate.isDniCertificateWithUsage(0)
    }

    private class IssuerFilter(private val rule: IssuerRule) : Predicate {
        override fun matches(certificate: X509Certificate): Boolean = rule(certificate.issuerAttributes())
    }

    /** Upstream can substitute a paired signing certificate. This local shortcut
     * deliberately does not: another certificate is incompatible (fail closed). */
    private class QualifiedSerialNumber(private val expected: String) : Predicate {
        override fun matches(certificate: X509Certificate): Boolean =
            normalizeSerialNumber(certificate.serialNumber.toString(SERIAL_NUMBER_RADIX)) == expected
    }

    companion object {
        private const val MAX_CERT_BYTES = 16_384
        private const val SERIAL_NUMBER_RADIX = 16
        private const val SIGN_CERT_USAGE_INDEX = 1

        fun parseGroups(filters: List<String>): NativeCertificateConstraint? {
            val groups = mutableListOf<NativeCertificateConstraint>()
            return try {
                require(filters.isNotEmpty() && filters.size <= NativeJavaProperties.MAX_ENTRIES)
                for (filter in filters) {
                    val group = requireNotNull(parse(filter))
                    groups += group
                    require(group.predicates.isNotEmpty() || group.exactRequired)
                }
                NativeCertificateConstraint(emptyList(), groups.all { it.requiresExactCertificate }, null, groups)
            } catch (_: IllegalArgumentException) {
                groups.forEach { it.close() }
                null
            }
        }

        fun parse(filter: String): NativeCertificateConstraint? {
            var exact: ByteArray? = null
            return runCatching {
                require(filter.isNotEmpty())
                val predicates = mutableListOf<Predicate>()
                var sawElement = false
                for (element in filter.split(';')) {
                    if (element.isEmpty()) continue
                    sawElement = true
                    val separator = requireNotNull(element.indexOf(':').takeIf { it >= 0 }) {
                        "Malformed certificate filter element"
                    }
                    val type = element.substring(0, separator).lowercase(Locale.ROOT)
                    val value = element.substring(separator + 1)
                    when (type) {
                        "encodedcert" -> {
                            require(exact == null)
                            exact = parseExactCertificate(value)
                        }
                        "nonexpired" -> if (element.equals("nonexpired:", true) || value.equals("true", true)) {
                            predicates += NonExpired
                        }
                        "authcert" -> predicates += AuthCertificate
                        "signingcert" -> predicates += SigningCertificate
                        "issuer.rfc2254" -> predicates += IssuerFilter(BoundedIssuerFilter(value).parse())
                        "qualified" -> {
                            val serialNumber = normalizeSerialNumber(value)
                            require(serialNumber.isNotEmpty())
                            predicates += QualifiedSerialNumber(serialNumber)
                        }
                        else -> require(type in SUPPORTED_TYPES) {
                            "Unsupported certificate filter type"
                        }
                    }
                }
                require(sawElement) { "Empty certificate filter" }
                NativeCertificateConstraint(predicates, exact != null, exact)
            }.getOrElse {
                exact?.fill(0)
                exact = null
                null
            }
        }

        private val SUPPORTED_TYPES = setOf("encodedcert", "nonexpired", "authcert", "qualified")

        private fun parseExactCertificate(filter: String): ByteArray {
            val bytes = BoundedBase64.decode(filter, MAX_CERT_BYTES)
            return runCatching {
                require(bytes.isNotEmpty())
                val input = ByteArrayInputStream(bytes)
                val certificate = CertificateFactory.getInstance("X.509")
                    .generateCertificate(input) as X509Certificate
                val canonical = certificate.encoded
                try {
                    // CertificateFactory can otherwise ignore trailing material
                    // or accept a PEM wrapper. Bind exactly one DER certificate.
                    require(input.available() == 0 && bytes.contentEquals(canonical))
                } finally {
                    canonical.fill(0)
                }
                bytes
            }.getOrElse { error ->
                bytes.fill(0)
                throw error
            }
        }

        private fun normalizeSerialNumber(value: String): String =
            value.trim().replace(" ", "").replace("#", "")
                .trimStart('0').lowercase(Locale.ROOT)

        private fun X509Certificate.isDniCertificateWithUsage(index: Int): Boolean {
            val hasSelectedUsage = keyUsage?.getOrNull(index) == true
            // Upstream KeyUsageFilter.SIGN_CERT_USAGE asserts nonRepudiation
            // (index 1); SignatureDNIeFilter additionally requires the issuer
            // pattern &(cn=AC DNIE *)(ou=DNIE)(o=DIRECCION GENERAL DE LA
            // POLICIA)(c=ES).
            val issuer = issuerAttributes()
            return hasSelectedUsage &&
                issuer["cn"].orEmpty().any { it.startsWith("AC DNIE ", ignoreCase = true) } &&
                issuer["ou"].orEmpty().any { it.equals("DNIE", ignoreCase = true) } &&
                issuer["o"].orEmpty().any {
                    it.equals("DIRECCION GENERAL DE LA POLICIA", ignoreCase = true)
                } &&
                issuer["c"].orEmpty().any { it.equals("ES", ignoreCase = true) }
        }

        private fun X509Certificate.issuerAttributes(): Map<String, List<String>> {
            val attributes = linkedMapOf<String, MutableList<String>>()
            for (rdn in X500Name.getInstance(issuerX500Principal.encoded).getRDNs()) {
                for (attribute in rdn.typesAndValues) {
                    val value = attribute.value as? ASN1String ?: continue
                    val key = BCStyle.INSTANCE.oidToDisplayName(attribute.type)?.lowercase(Locale.ROOT)
                    if (key != null) attributes.getOrPut(key) { mutableListOf() } += value.string
                    attributes.getOrPut(attribute.type.id) { mutableListOf() } += value.string
                }
            }
            return attributes
        }
    }
}

private typealias IssuerRule = (Map<String, List<String>>) -> Boolean

/** Offline, bounded RFC 2254 equality/presence/substring and boolean predicates.
 * Unsupported matching rules are rejected rather than ignored. No JNDI or LDAP connection. */
private class BoundedIssuerFilter(private val text: String) {
    private var offset = 0
    private var nodes = 0

    fun parse(): IssuerRule {
        require(text.length in 1..MAX_CHARS)
        return node(0).also { require(offset == text.length) }
    }

    private fun node(depth: Int): IssuerRule {
        require(depth < MAX_DEPTH && ++nodes <= MAX_NODES && peek() == '(')
        offset++
        val rule = when (peek()) {
            '&', '|' -> compound(depth)
            '!' -> {
                offset++
                val child = node(depth + 1)
                val inverted: IssuerRule = { fields -> !child(fields) }
                inverted
            }
            else -> assertion()
        }
        require(peek() == ')')
        offset++
        return rule
    }

    private fun compound(depth: Int): IssuerRule {
        val all = text[offset++] == '&'
        val children = mutableListOf<IssuerRule>()
        while (peek() == '(') children += node(depth + 1)
        require(children.isNotEmpty())
        return { fields -> if (all) children.all { it(fields) } else children.any { it(fields) } }
    }

    private fun assertion(): IssuerRule {
        val start = offset
        while (peek()?.let { it.isLetterOrDigit() || it == '.' || it == '-' } == true) offset++
        require(offset > start && peek() == '=')
        val name = text.substring(start, offset).lowercase(Locale.ROOT)
        // Reject unknown attribute names up front, including under negation.
        val oid = BCStyle.INSTANCE.attrNameToOID(name).id
        offset++
        val from = offset
        while (peek() != ')' && peek() != null) {
            require(peek() != '(')
            offset++
        }
        val pieces = text.substring(from, offset).split('*').map(::decodeLiteral)
        return { fields -> fields[oid].orEmpty().any { matchPieces(canonical(it), pieces) } }
    }

    private fun peek(): Char? = text.getOrNull(offset)

    private fun decodeLiteral(value: String): String {
        val result = StringBuilder()
        var index = 0
        while (index < value.length) {
            if (value[index] != '\\') {
                require(!value[index].isISOControl())
                result.append(value[index++])
            } else {
                val octets = java.io.ByteArrayOutputStream()
                while (index < value.length && value[index] == '\\') {
                    require(index + 2 < value.length)
                    val high = requireNotNull(value[index + 1].digitToIntOrNull(HEX_RADIX))
                    val low = requireNotNull(value[index + 2].digitToIntOrNull(HEX_RADIX))
                    octets.write((high shl NIBBLE_BITS) or low)
                    index += ESCAPE_CHARS
                }
                result.append(Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(octets.toByteArray())))
            }
        }
        return canonical(result.toString())
    }

    private fun matchPieces(value: String, pieces: List<String>): Boolean {
        if (pieces.size == 1) return value == pieces.single()
        var position = pieces.first().length
        val end = value.length - pieces.last().length
        return value.startsWith(pieces.first()) && value.endsWith(pieces.last()) && position <= end &&
            (1 until pieces.lastIndex).all { i ->
                val next = value.indexOf(pieces[i], position)
                position = next + pieces[i].length
                next >= 0 && position <= end
            }
    }

    private fun canonical(value: String): String =
        Normalizer.normalize(value, Normalizer.Form.NFC).lowercase(Locale.ROOT)

    companion object {
        private const val ESCAPE_CHARS = 3
        private const val NIBBLE_BITS = 4
        private const val HEX_RADIX = 16
        private const val MAX_CHARS = 4096
        private const val MAX_DEPTH = 16
        private const val MAX_NODES = 128
    }
}
