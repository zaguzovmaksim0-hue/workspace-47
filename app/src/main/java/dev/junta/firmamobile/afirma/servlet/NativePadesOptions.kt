package dev.junta.firmamobile.afirma.servlet

/** A implemented PDF property is either honored or rejected, never silently
 * treated as a different signing policy or a visible signature instruction. */
internal data class NativePadesOptions(
    val subFilter: String = "ETSI.CAdES.detached",
    val reason: String? = null,
    val location: String? = null,
    val contact: String? = null,
    /** Explicit or `expPolicy`-expanded PAdES-EPES policy signed into the embedded CMS. */
    val policy: NativeCadesPolicy? = null,
    val visiblePlacement: NativePadesVisiblePlacement? = null,
) {
    val effectiveSubFilter: String get() = if (policy != null) "ETSI.CAdES.detached" else subFilter

    override fun toString() = "NativePadesOptions(subFilter=$subFilter, " +
        "metadataPresent=${reason != null || location != null || contact != null}, " +
        "policyPresent=${policy != null}, visiblePlacementPresent=${visiblePlacement != null})"
    companion object {
        private const val ETSI_CADES_DETACHED = "ETSI.CAdES.detached"
        private val ALLOWED = setOf("mode", "format", "signatureSubFilter", "signReason",
            "signatureProductionCity", "signerContact", "headless", "signingCertificateV2") +
            NativePadesVisiblePlacement.properties
        fun acceptsFormat(format: String): Boolean = listOf("PAdES", "PAdES Detached", "Adobe PDF").any { it.equals(format, true) }
        fun parse(properties: Map<String, String>): NativePadesOptions? {
            if (properties.size > ALLOWED.size || properties.keys.any { it !in ALLOWED }) return null
            if (properties["format"]?.let { !acceptsFormat(it) } == true) return null
            if (properties["mode"]?.let { !it.equals("implicit", true) && !it.equals("explicit", true) } == true) return null
            if (properties["headless"]?.let { !it.equals("true", true) && !it.equals("false", true) } == true) return null
            if (properties["signingCertificateV2"]?.let { !it.equals("true", true) } == true) return null
            val subFilter = properties["signatureSubFilter"] ?: "ETSI.CAdES.detached"
            if (subFilter !in setOf("ETSI.CAdES.detached", "adbe.pkcs7.detached")) return null
            for (key in listOf("signReason", "signatureProductionCity", "signerContact")) {
                val value = properties[key] ?: continue
                if (value.length > 256 || value.any { Character.isISOControl(it) || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }) return null
            }
            val placement = runCatching { NativePadesVisiblePlacement.parse(properties) }.getOrElse { return null }
            return NativePadesOptions(subFilter, properties["signReason"], properties["signatureProductionCity"],
                properties["signerContact"], visiblePlacement = placement)
        }

        /** Explicit policies always use ETSI.CAdES.detached, including when Adobe was requested. */
        fun parseWithPolicy(properties: Map<String, String>): NativePadesOptions? = runCatching {
            val format = NativeSignaturePolicyExpansion.Format.PADES
            val expanded = requireNotNull(NativeSignaturePolicyExpansion.policyProperties(properties, format))
            val policy = NativeCadesPolicy.parse(expanded)
            checkNotNull(parse(expanded - NativeCadesPolicy.PROPERTY_NAMES)).let { options ->
                options.copy(
                    subFilter = if (policy != null) ETSI_CADES_DETACHED else options.subFilter,
                    policy = policy,
                )
            }
        }.getOrNull()
    }
}
