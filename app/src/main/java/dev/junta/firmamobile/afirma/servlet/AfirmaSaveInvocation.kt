package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.browser.download.DownloadFileName
import java.io.Closeable
import java.net.URI
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/** Save data is deliberately not a signing invocation and has no identity dependency. */
internal class AfirmaSaveInvocation(
    val details: AfirmaSaveDetails,
    private val sessionId: String?,
    private val endpoint: URI?,
    data: ByteArray,
    private val protocol: AfirmaSaveProtocol,
) : Closeable {
    init {
        require(data.size in 1..MAX_BYTES)
        require((sessionId == null) == (endpoint == null))
    }

    private var payload: ByteArray? = data.copyOf()
    val dataSize = data.size
    private val replied = AtomicBoolean(false)

    @Synchronized fun takePayload(): ByteArray {
        val bytes = checkNotNull(payload)
        payload = null
        return bytes
    }

    suspend fun reply(transport: suspend () -> AfirmaResultTransport, outcome: AfirmaSaveOutcome,
        authorize: () -> Boolean): AfirmaDeliveryResult? {
        check(replied.compareAndSet(false, true))
        close()
        if (!authorize()) return AfirmaDeliveryResult.NOT_SENT
        return if (endpoint != null && sessionId != null) {
            val channel = transport()
            if (!authorize()) AfirmaDeliveryResult.NOT_SENT
            else channel.store(endpoint, sessionId, protocol.wire(outcome))
        } else null
    }

    val replyEndpoint: URI? get() = endpoint
    val replySession: String? get() = sessionId

    @Synchronized override fun close() {
        payload?.fill(0)
        payload = null
    }

    override fun toString(): String = "AfirmaSaveInvocation(bytes=$dataSize)"

    companion object {
        const val MAX_BYTES = 524_288
        // Worst-case percent-encoding of Base64 with one CRLF per quartet, plus bounded metadata.
        const val MAX_URI_CHARS = 3_300_000
        val PARAMETERS = setOf("dat", "filename", "exts", "title", "desc", "extension", "description",
            "id", "stservlet", "op", "ver", "v", "jvc", "appname", "key", "cipher", "aw", "dlgload", "mcv")
    }
}

internal enum class AfirmaSaveOutcome { SAVED, CANCELLED, FAILED }

/** clienteafirma ProtocolInvocationLauncherErrorManager (pinned revision in parser).
 * Legacy SAF_05 and protocol 4.1 err-00/err-11 prefixes are intentionally distinct. */
internal enum class AfirmaSaveProtocol {
    LEGACY, CODED;

    fun wire(outcome: AfirmaSaveOutcome): String = when (outcome) {
        AfirmaSaveOutcome.SAVED -> "OK"
        AfirmaSaveOutcome.CANCELLED -> if (this == LEGACY) "CANCEL"
            else "err-11:=AF500001 - Operacion cancelada por el usuario"
        AfirmaSaveOutcome.FAILED -> if (this == LEGACY) "SAF_05: No se ha podido guardar el fichero en disco"
            else "err-00:=AF200301 - No se ha podido guardar el fichero en disco"
    }

    companion object {
        fun parse(ver: String?, v: String?): AfirmaSaveProtocol? {
            if (ver != null && v != null && ver != v) return null
            return when (ver ?: v) {
                null, "1", "2", "3", "4" -> LEGACY
                "4.1" -> CODED
                else -> null
            }
        }
    }
}

internal data class AfirmaSaveDetails(
    val sourceOrigin: String,
    val destination: String?,
    val fileName: String,
    val mimeType: String,
    val title: String?,
    val description: String?,
) {
    companion object {
        private const val MAX_METADATA = 512
        private const val MAX_FILENAME = 8192
        private const val MAX_EXTENSION_LIST = 176
        private const val MAX_EXTENSIONS = 16
        private val EXT = Regex("[A-Za-z0-9]{1,10}")

        fun create(source: String, storage: URI?, values: Map<String, String>): AfirmaSaveDetails {
            require((values["filename"]?.length ?: 0) <= MAX_FILENAME)
            val extensionList = alias(values, "exts", "extension")
            require((extensionList?.length ?: 0) <= MAX_EXTENSION_LIST)
            val extensions = extensionList?.split(',')?.map { it.trim().lowercase(Locale.ROOT) }.orEmpty()
            require(extensions.size <= MAX_EXTENSIONS && extensions.all { EXT.matches(it) && it in RECEIPT_EXTENSIONS })
            val proposed = DownloadFileName.safe(values["filename"])
            val fileName = matchExtension(proposed, extensions)
            require(fileName.split('.').drop(1).none(DownloadFileName::dangerousSuffix))
            return AfirmaSaveDetails(source, storage?.let {
                URI("https", null, it.host, it.port, it.path, null, null).toASCIIString()
            }, fileName, mimeFor(fileName), safeText(values["title"]), safeText(alias(values, "desc", "description")))
        }

        private fun alias(values: Map<String, String>, name: String, alternative: String): String? {
            require(!(values.containsKey(name) && values.containsKey(alternative)))
            return values[name] ?: values[alternative]
        }

        private fun matchExtension(name: String, extensions: List<String>): String {
            val extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            if (extension in extensions || extensions.isEmpty() && extension in RECEIPT_EXTENSIONS) return name
            // Do not preserve an unapproved trailing extension as the final suffix.
            val stem = name.substringBeforeLast('.', name)
            val target = extensions.firstOrNull() ?: "bin"
            val rewritten = DownloadFileName.safe("$stem.$target")
            return rewritten.takeIf { it.endsWith(".$target", ignoreCase = true) } ?: "documento.$target"
        }

        private val RECEIPT_EXTENSIONS = setOf("pdf", "xml", "xsig", "txt", "csig", "p7s", "p7m", "bin", "zip")

        private fun mimeFor(name: String): String = when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
            "pdf" -> "application/pdf"
            "xml", "xsig" -> "application/xml"
            "txt" -> "text/plain"
            "csig", "p7s", "p7m" -> "application/pkcs7-signature"
            else -> "application/octet-stream"
        }

        private fun safeText(value: String?): String? {
            if (value == null) return null
            require(value.length <= MAX_METADATA && value.codePoints().noneMatch {
                Character.isISOControl(it) || Character.getType(it) in
                    setOf(Character.FORMAT.toInt(), Character.SURROGATE.toInt())
            })
            return value.trim().takeIf(String::isNotEmpty)
        }
    }
}
