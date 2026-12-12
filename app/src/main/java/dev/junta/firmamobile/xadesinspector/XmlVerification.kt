package dev.junta.firmamobile.xadesinspector

import dev.junta.firmamobile.afirma.servlet.NativeSigningXml
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CancellationException
import org.apache.xml.security.Init
import org.apache.xml.security.c14n.Canonicalizer
import org.w3c.dom.Element
import org.w3c.dom.Node

internal const val DS = NativeSigningXml.DS
internal const val XADES = NativeSigningXml.XADES
internal const val SIGNED_PROPERTIES_TYPE = "http://uri.etsi.org/01903#SignedProperties"
internal const val MORE = "http://www.w3.org/2001/04/xmldsig-more#"
internal const val SHA_256 = "http://www.w3.org/2001/04/xmlenc#sha256"
internal const val SHA_384 = MORE + "sha384"
internal const val SHA_512 = "http://www.w3.org/2001/04/xmlenc#sha512"
private const val MAX_DIGEST = 64

internal class InspectionFailure(val check: XmlCheck) : Exception()

internal fun ensure(condition: Boolean, check: XmlCheck) {
    if (!condition) throw InspectionFailure(check)
}

/** Parser-specific failures and values from a private document are never propagated as UI text. */
internal inline fun <T> inspected(onError: (XmlCheck) -> T, inspect: () -> T): T = runCatching(inspect).getOrElse {
    if (it !is Exception || it is CancellationException) throw it
    onError((it as? InspectionFailure)?.check ?: XmlCheck.MALFORMED)
}

internal fun Element.isTag(ns: String, local: String) = namespaceURI == ns && localName == local
internal fun Element.elements() = NativeSigningXml.children(this)
internal fun Element.only(ns: String, local: String) = NativeSigningXml.one(this, ns, local)

internal fun Element.optional(ns: String, local: String): Element? =
    elements().filter { it.isTag(ns, local) }.also { require(it.size <= 1) }.singleOrNull()

internal fun Element.algorithm(): String {
    ensure(elements().isEmpty() && textContent.isBlank(), XmlCheck.UNSUPPORTED_TRANSFORM)
    return getAttribute("Algorithm").also { require(it.isNotEmpty()) }
}

internal fun Element.binary(max: Int): ByteArray {
    require(elements().isEmpty())
    val compact = textContent.filterNot { it == ' ' || it == '\r' || it == '\n' || it == '\t' }
    val bytes = Base64.getDecoder().decode(compact)
    ensure(bytes.size <= max, XmlCheck.LIMIT_EXCEEDED)
    require(bytes.isNotEmpty() && Base64.getEncoder().encodeToString(bytes) == compact)
    return bytes
}

internal fun digestFor(id: String): MessageDigest = MessageDigest.getInstance(
    when (id) {
        SHA_256 -> "SHA-256"
        SHA_384 -> "SHA-384"
        SHA_512 -> "SHA-512"
        else -> throw InspectionFailure(XmlCheck.UNSUPPORTED_ALGORITHM)
    },
)

internal fun Element.compareDigest(feed: (MessageDigest) -> Unit): XmlCheck {
    val digest = digestFor(only(DS, "DigestMethod").algorithm())
    val expected = only(DS, "DigestValue").binary(MAX_DIGEST)
    require(expected.size == digest.digestLength)
    feed(digest)
    return if (MessageDigest.isEqual(expected, digest.digest())) XmlCheck.MATCH else XmlCheck.MISMATCH
}

/** A shared cap on processing repeated references, in addition to XML byte/node/depth limits. */
internal class CanonicalBudget {
    private var remaining = MAX_TOTAL_BYTES

    fun consume(length: Int) {
        ensure(length in 0..remaining, XmlCheck.LIMIT_EXCEEDED)
        remaining -= length
    }

    fun stream(node: Node, algorithm: String, update: (ByteArray, Int, Int) -> Unit) {
        ensure(algorithm in supported, XmlCheck.UNSUPPORTED_ALGORITHM)
        Init.init()
        val sink = object : OutputStream() {
            private val one = ByteArray(1)

            override fun write(value: Int) {
                one[0] = value.toByte()
                write(one, 0, 1)
            }

            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                consume(length)
                update(bytes, offset, length)
            }
        }
        Canonicalizer.getInstance(algorithm).canonicalizeSubtree(node, sink)
    }

    private companion object {
        const val MAX_TOTAL_BYTES = 16 * 1024 * 1024
        val supported = setOf(
            NativeSigningXml.INCLUSIVE_C14N, NativeSigningXml.C14N, Canonicalizer.ALGO_ID_C14N11_OMIT_COMMENTS,
        )
    }
}
