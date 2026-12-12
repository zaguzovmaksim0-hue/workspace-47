package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.browser.download.DownloadFileName
import dev.junta.firmamobile.signing.SigningAlgorithm
import java.net.URI

/** Only the proposed name and MIME label cross into SAF. No service can supply a destination URI. */
internal class AfirmaDocumentOutput(
    val fileName: String,
    val mimeType: String,
    private val version: AfirmaSaveProtocol = AfirmaSaveProtocol.LEGACY,
) {
    /** ProtocolLauncher.5 (es_ES) is different from the description of AF200301. */
    fun problem(outcome: AfirmaSaveOutcome): String {
        require(outcome != AfirmaSaveOutcome.SAVED)
        return if (version == AfirmaSaveProtocol.LEGACY && outcome == AfirmaSaveOutcome.FAILED) {
            "SAF_05: No se ha podido guardar los datos"
        } else version.wire(outcome)
    }
}

/**
 * AutoFirma bd9254be: autoscript.js innerSignAndSaveFile, UrlParametersToSignAndSave,
 * ProtocolInvocationLauncherSignAndSave and NativeSignDataProcessor. No remote signing,
 * reloadable URL data, co-signing, sticky key selection or active network wait.
 */
internal class AfirmaFileRequest private constructor(
    private val filename: String?,
    private val version: AfirmaSaveProtocol,
    val saving: Boolean,
) {
    private fun validate(metadata: AfirmaServletMetadata, encrypted: Boolean) {
        require(encrypted && metadata.operation == AfirmaServletOperation.SIGN)
        require(metadata.remoteOptions == null && metadata.precalculatedHash == null)
        require(metadata.algorithm != null && metadata.algorithm != SigningAlgorithm.SHA1_WITH_RSA)
        require(metadata.storageUrl.rawQuery == null)
        metadata.sourceOrigin?.let { require(sameOrigin(URI(it), metadata.storageUrl)) }
    }

    /** Validate the request without fabricating a document, consent, certificate or response. */
    fun checkSelection(
        metadata: AfirmaServletMetadata, encrypted: Boolean, format: String, properties: Map<String, String>,
    ) {
        validate(metadata, encrypted)
        val suffix = when {
            format.equals("AUTO", true) -> {
                require(properties.isEmpty() && filename == null)
                return
            }
            NativeFacturaePolicy.acceptsFormat(format) -> {
                requireNotNull(NativeFacturaePolicy.options(properties))
                ".xsig"
            }
            NativeXadesOptions.acceptsFormat(format) -> {
                requireNotNull(NativeXadesOptions.parse(format, properties))
                ".xsig"
            }
            NativePadesOptions.acceptsFormat(format) -> {
                requireNotNull(NativePadesOptions.parseWithPolicy(properties))
                ".pdf"
            }
            format.equals("CAdES", true) -> {
                val algorithm = checkNotNull(metadata.algorithm)
                val options = AfirmaServletInvocationParser.cadesOptions(properties, true, algorithm)
                require(options.hash == null)
                ".csig"
            }
            else -> error("Unsupported local format")
        }
        proposedName(suffix)
    }

    fun output(metadata: AfirmaServletMetadata, encrypted: Boolean): AfirmaDocumentOutput? {
        validate(metadata, encrypted)
        if (!saving) return null
        val (suffix, mime) = when {
            metadata.padesOptions != null -> ".pdf" to "application/pdf"
            metadata.xadesOptions != null -> ".xsig" to "application/xml"
            else -> ".csig" to "application/pkcs7-signature"
        }
        return AfirmaDocumentOutput(proposedName(suffix), mime, version)
    }

    private fun proposedName(suffix: String): String {
        val proposed = filename ?: "Firma$suffix"
        require(proposed.length > suffix.length && proposed.endsWith(suffix, ignoreCase = true))
        require(proposed == DownloadFileName.safe(proposed))
        require(proposed.split('.').drop(1).none(DownloadFileName::dangerousSuffix))
        return proposed
    }

    private fun sameOrigin(page: URI, destination: URI): Boolean {
        val from = AfirmaEndpointPolicy.canonical(page)
        val to = AfirmaEndpointPolicy.canonical(destination)
        return from.scheme == to.scheme && from.host == to.host && from.port == to.port
    }

    companion object {
        private const val MAX_NAME = 120
        private val allowed = setOf(
            "op", "cop", "id", "key", "cipher", "format", "algorithm", "properties", "filename", "dat",
            "stservlet", "ver", "jvc", "appname", "dlgload", "aw",
        )

        private const val MAX_SELECTION_METADATA = 64 * 1024

        fun parse(fields: Map<String, String>, saving: Boolean): AfirmaFileRequest {
            require(fields.keys.all { it in allowed })
            require(fields["aw"] in setOf(null, "false"))
            if (saving) {
                require(fields["cop"].equals("sign", true) && fields["op"] in setOf(null, "signandsave"))
            } else {
                require(fields["op"] in setOf(null, "sign") && "cop" !in fields && "filename" !in fields)
            }
            if ("dat" !in fields) {
                // NativeSignDataProcessor appends a filename from v3. No implicit name disclosure.
                require(fields["ver"] in setOf("1", "2"))
                require(fields.values.sumOf { it.length } <= MAX_SELECTION_METADATA)
            } else require(saving && !fields["dat"].isNullOrBlank())
            val name = fields["filename"]
            if (name != null) {
                require(name.length in 1..MAX_NAME && name == name.trim() && !name.startsWith('.'))
                require(name.none { it in "\\/:*?\"<>|" || it.isISOControl() || it.category == CharCategory.FORMAT })
            }
            // ProtocolInvocationLauncher.reviewProtocolVersion: AutoScript 1.10 still advertises ver=4.
            val script = fields["jvc"]
            require(script in setOf(null, "0", "1", "2", "3", "4"))
            val coded = fields["ver"] == "4" && script == "4"
            val version = if (coded) AfirmaSaveProtocol.CODED else AfirmaSaveProtocol.LEGACY
            return AfirmaFileRequest(name, version, saving)
        }
    }
}
