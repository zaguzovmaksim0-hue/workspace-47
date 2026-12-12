package dev.junta.firmamobile.xadesinspector

import dev.junta.firmamobile.afirma.servlet.NativeSigningXml
import java.security.MessageDigest
import org.w3c.dom.Element
import org.w3c.dom.Node

private const val ENVELOPED = DS + "enveloped-signature"
private const val BASE64 = DS + "base64"
private const val EXTERNAL_ID = "urn:sha256:"
private const val MAX_TRANSFORMS = 2
private const val MAX_URI_LENGTH = 512
private val localUri = Regex("#[A-Za-z_][A-Za-z0-9_.-]*")
private val detachedUri = Regex("urn:sha256:[0-9a-f]{64}")

/** Never resolve a URL. The only detached object supported is an explicitly supplied SHA-256 URN. */
internal class ReferenceVerifier(
    private val signature: Element,
    private val budget: CanonicalBudget,
    private val original: ByteArray?,
) {
    fun check(reference: Element): ReferenceCheck {
        var coverage = XmlCoverage.UNKNOWN
        return inspected({ ReferenceCheck(coverage, it) }) {
            require(reference.hasAttribute("URI"))
            val uri = reference.getAttribute("URI")
            ensure(uri.length <= MAX_URI_LENGTH, XmlCheck.LIMIT_EXCEEDED)
            val transforms = readTransforms(reference)
            val detached = detachedUri.matches(uri)
            val target = when {
                detached -> null
                uri.isEmpty() -> signature.ownerDocument
                localUri.matches(uri) -> NativeSigningXml.findId(signature.ownerDocument, uri.drop(1))
                else -> throw InspectionFailure(XmlCheck.UNSUPPORTED_REFERENCE)
            }
            coverage = coverageOf(target, reference, transforms)
            val digest = reference.compareDigest {
                if (target == null) feedOriginal(it, uri) else feedLocal(it, target, transforms)
            }
            ReferenceCheck(coverage, digest)
        }
    }

    private fun readTransforms(reference: Element): List<String> {
        val container = reference.optional(DS, "Transforms")
        val expected = listOfNotNull(container, reference.only(DS, "DigestMethod"), reference.only(DS, "DigestValue"))
        require(reference.elements() == expected)
        return container?.elements()?.also { require(it.size in 1..MAX_TRANSFORMS) }?.map {
            require(it.isTag(DS, "Transform"))
            it.algorithm()
        }.orEmpty()
    }

    private fun coverageOf(target: Node?, ref: Element, transforms: List<String>): XmlCoverage {
        val type = ref.getAttribute("Type")
        val props = target is Element && target.isTag(XADES, "SignedProperties")
        require(props == (type == SIGNED_PROPERTIES_TYPE))
        ensure(type != DS + "Manifest", XmlCheck.UNSUPPORTED_REFERENCE)
        return when {
            target == null -> {
                ensure(transforms.isEmpty(), XmlCheck.UNSUPPORTED_TRANSFORM)
                XmlCoverage.DETACHED
            }
            target === signature.ownerDocument -> {
                ensure(signature !== signature.ownerDocument.documentElement, XmlCheck.UNSUPPORTED_REFERENCE)
                XmlCoverage.DOCUMENT
            }
            props -> XmlCoverage.SIGNED_PROPERTIES
            target === signature.only(DS, "KeyInfo") -> XmlCoverage.KEY_INFO
            else -> contentCoverage(target as Element, transforms)
        }
    }

    private fun contentCoverage(target: Element, transforms: List<String>): XmlCoverage {
        // Properties, KeyInfo and other signature metadata cannot stand in for a business document.
        val ancestors = generateSequence<Node>(target) { it.parentNode }.filterIsInstance<Element>().toList()
        val holder = ancestors.firstOrNull { it.isTag(DS, "Signature") }
        if (holder != null) {
            val owner = ancestors.firstOrNull { it.parentNode === holder }
            ensure(holder === signature && owner?.isTag(DS, "Object") == true, XmlCheck.UNSUPPORTED_REFERENCE)
            val properties = requireNotNull(owner).getElementsByTagNameNS(XADES, "QualifyingProperties")
            ensure(properties.length == 0, XmlCheck.UNSUPPORTED_REFERENCE)
        }
        ensure(!target.isTag(DS, "Manifest"), XmlCheck.UNSUPPORTED_REFERENCE)
        return if (transforms == listOf(BASE64)) XmlCoverage.BASE64_CONTENT else XmlCoverage.ELEMENT
    }

    private fun feedOriginal(digest: MessageDigest, uri: String) {
        val bytes = original ?: throw InspectionFailure(XmlCheck.ORIGINAL_REQUIRED)
        budget.consume(bytes.size)
        val hash = digestFor(SHA_256).digest(bytes).joinToString("") { "%02x".format(it) }
        ensure(uri == EXTERNAL_ID + hash, XmlCheck.MISMATCH)
        digest.update(bytes)
    }

    private fun feedLocal(digest: MessageDigest, target: Node, steps: List<String>) {
        if (steps == listOf(BASE64)) {
            val encoded = (target as Element).binary(XadesInspector.MAX_BYTES)
            budget.consume(encoded.size)
            digest.update(encoded)
            return
        }
        val enveloped = steps.firstOrNull() == ENVELOPED
        val canonical = if (enveloped) steps.drop(1) else steps
        ensure(canonical.size <= 1, XmlCheck.UNSUPPORTED_TRANSFORM)
        val algorithm = canonical.singleOrNull() ?: NativeSigningXml.INCLUSIVE_C14N
        val contains = generateSequence(signature.parentNode) { it.parentNode }.any { it === target }
        ensure(contains == enveloped, XmlCheck.UNSUPPORTED_TRANSFORM)
        val parent = signature.parentNode
        val next = signature.nextSibling
        if (enveloped) parent.removeChild(signature)
        try {
            budget.stream(target, algorithm, digest::update)
        } finally {
            if (enveloped) parent.insertBefore(signature, next)
        }
    }
}
