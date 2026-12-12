package dev.junta.firmamobile.afirma.servlet

import java.util.Locale

enum class NativeXadesPackaging {
    DETACHED, ENVELOPING, ENVELOPED, EXTERNALLY_DETACHED
}

internal data class NativeXadesOptions(
    val packaging: NativeXadesPackaging,
    val mimeType: String,
    val contentDescription: String?,
    val policy: NativeCadesPolicy? = null,
    val facturaeRole: FacturaeRole? = null,
) {
    // Facturae uses only the enveloped transform for URI="". XMLDSig then applies implicit C14N 1.0.
    val documentCanonicalization: String
        get() = if (facturaeRole != null) NativeSigningXml.INCLUSIVE_C14N else NativeSigningXml.C14N
    val documentTransforms: List<String>
        get() = if (facturaeRole == null) listOf(ENVELOPED, NativeSigningXml.C14N) else listOf(ENVELOPED)

    companion object {
        private const val ENVELOPED = NativeSigningXml.DS + "enveloped-signature"
        private val formats = mapOf(
            "xades detached" to NativeXadesPackaging.DETACHED,
            "xades enveloping" to NativeXadesPackaging.ENVELOPING,
            "xades enveloped" to NativeXadesPackaging.ENVELOPED,
            "xades externally detached" to NativeXadesPackaging.EXTERNALLY_DETACHED
        )
        private val allowedProperties = setOf(
            "format", "mode", "mimeType", "contentDescription", "headless", "validatePkcs1"
        )
        private val booleanProperties = listOf("headless", "validatePkcs1")
        private val mimePattern = Regex(
            "[A-Za-z0-9][A-Za-z0-9!#$&^_.+-]*/[A-Za-z0-9][A-Za-z0-9!#$&^_.+-]*"
        )

        fun acceptsFormat(format: String): Boolean {
            val name = format.lowercase(Locale.ROOT)
            return name == "xades" || name in formats
        }

        fun parse(format: String, properties: Map<String, String>): NativeXadesOptions? {
            val expanded = NativeSignaturePolicyExpansion.policyProperties(
                properties, NativeSignaturePolicyExpansion.Format.XADES
            ) ?: return null
            val policy = runCatching { NativeCadesPolicy.parse(expanded) }.getOrElse { return null }
            val options = parseOptions(format, expanded - NativeCadesPolicy.PROPERTY_NAMES) ?: return null
            // AutoFirma AGE 1.9 supports Detached and Enveloped; default other packages to Detached.
            val agePolicy = properties[NativeSignaturePolicyExpansion.PROPERTY] == NativeSignaturePolicyExpansion.AGE
            val packaging = if (agePolicy &&
                options.packaging != NativeXadesPackaging.ENVELOPED
            ) NativeXadesPackaging.DETACHED else options.packaging
            return options.copy(packaging = packaging, policy = policy)
        }

        private fun parseOptions(format: String, properties: Map<String, String>): NativeXadesOptions? {
            val packaging = parsePackaging(format, properties["format"]) ?: return null
            val mimeType = properties["mimeType"] ?: "application/octet-stream"
            val description = properties["contentDescription"]
            val valid = properties.keys.all { it in allowedProperties } &&
                validFlags(properties) && validMetadata(mimeType, description)
            return if (valid) NativeXadesOptions(packaging, mimeType, description) else null
        }

        private fun parsePackaging(format: String, property: String?): NativeXadesPackaging? {
            val name = format.lowercase(Locale.ROOT)
            val explicit = formats[name]
            val selector = property?.lowercase(Locale.ROOT)
            val selected = selector?.let { formats[it] ?: formats["xades $it"] }
            return when {
                name != "xades" && explicit == null -> null
                property != null && selected == null -> null
                explicit != null && selected != null && explicit != selected -> null
                else -> selected ?: explicit ?: NativeXadesPackaging.ENVELOPING
            }
        }

        private fun validMetadata(mimeType: String, description: String?): Boolean =
            mimeType.length <= 128 && mimePattern.matches(mimeType) && validDescription(description)

        private fun validDescription(value: String?): Boolean =
            value == null || (value.length <= 256 && value.none(::forbiddenDescriptionChar))

        private fun validFlags(properties: Map<String, String>): Boolean =
            properties["mode"] in setOf(null, "explicit", "implicit") &&
                booleanProperties.all { properties[it] in setOf(null, "true", "false") }

        private fun forbiddenDescriptionChar(c: Char): Boolean =
            c in '\u0000'..'\u001F' || c in '\u007F'..'\u009F' ||
                c == '\u061C' || c in '\u200E'..'\u200F' ||
                c in '\u202A'..'\u202E' || c in '\u2066'..'\u2069'
    }
}
