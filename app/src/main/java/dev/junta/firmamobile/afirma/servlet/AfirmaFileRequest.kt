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
) {
    fun output(metadata: AfirmaServletMetadata, encrypted: Boolean): AfirmaDocumentOutput {
        require(encrypted && metadata.operation == AfirmaServletOperation.SIGN)
        require(metadata.remoteOptions == null && metadata.precalculatedHash == null)
        require(metadata.algorithm != null && metadata.algorithm != SigningAlgorithm.SHA1_WITH_RSA)
        require(metadata.storageUrl.rawQuery == null)
        metadata.sourceOrigin?.let { require(sameOrigin(URI(it), metadata.storageUrl)) }
        val (suffix, mime) = when {
            metadata.padesOptions != null -> ".pdf" to "application/pdf"
            metadata.xadesOptions != null -> ".xsig" to "application/xml"
            else -> ".csig" to "application/pkcs7-signature"
        }
        val proposed = filename ?: "Firma$suffix"
        require(proposed.length > suffix.length && proposed.endsWith(suffix, ignoreCase = true))
        require(proposed == DownloadFileName.safe(proposed))
        require(proposed.split('.').drop(1).none(DownloadFileName::dangerousSuffix))
        return AfirmaDocumentOutput(proposed, mime, version)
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

        fun signAndSave(fields: Map<String, String>): AfirmaFileRequest {
            require(fields.keys.all { it in allowed })
            require(fields["cop"].equals("sign", true) && fields["op"] in setOf(null, "signandsave"))
            require(!fields["dat"].isNullOrBlank() && fields["aw"] in setOf(null, "false"))
            val name = fields["filename"]
            if (name != null) {
                require(name.length in 1..MAX_NAME && name == name.trim() && !name.startsWith('.'))
                require(name.none { it in "\\/:*?\"<>|" || it.isISOControl() || it.category == CharCategory.FORMAT })
            }
            // ProtocolInvocationLauncher.reviewProtocolVersion: AutoScript 1.10 still advertises ver=4.
            val script = fields["jvc"]
            require(script in setOf(null, "0", "1", "2", "3", "4"))
            val coded = fields["ver"] == "4" && script == "4"
            return AfirmaFileRequest(name, if (coded) AfirmaSaveProtocol.CODED else AfirmaSaveProtocol.LEGACY)
        }
    }
}
