package dev.junta.firmamobile.expediente

import java.io.InputStream
import java.time.Instant
import java.util.Locale

/**
 * One explicitly selected local source. Omit [metadata] unless the user chose to include it.
 * [open] transfers one stream to the packer; the source is never reopened for hashing or verification.
 * The display name is an extension hint only, never a path, identifier or MIME assertion.
 */
internal class ExpedienteDocument(
    val kind: Kind,
    displayName: String? = null,
    val expectedBytes: Long? = null,
    val metadata: ExpedienteMetadata? = null,
    val open: () -> InputStream,
) {
    enum class Kind(val label: String) { DOCUMENT("documento"), RECEIPT("justificante") }

    private val extension = displayName?.takeIf { it.length <= MAX_NAME_HINT }
        ?.substringAfterLast('.', "")?.lowercase(Locale.ROOT)?.takeIf { it in EXTENSIONS } ?: "bin"

    fun archiveName(position: Int): String =
        "${kind.label}-${position.toString().padStart(NUMBER_WIDTH, '0')}.$extension"

    private companion object {
        const val MAX_NAME_HINT = 512
        const val NUMBER_WIDTH = 3
        val EXTENSIONS = setOf("pdf", "xml", "xsig", "csig", "p7s", "p7m", "png", "jpg", "jpeg", "txt")
    }
}

/**
 * Opt-in information of a single provenance. No free-form text or inference from filenames or bytes.
 * Invalid identifiers fail rather than silently changing a case number or a código seguro de verificación.
 */
internal class ExpedienteMetadata(
    val origin: Origin,
    val date: Instant? = null,
    val caseNumber: String? = null,
    val csv: String? = null,
    val signature: Signature? = null,
) {
    enum class Origin(val description: String) {
        USER("usuario"),
        DOCUMENT("documento"),
        FILE("metadatos del archivo"),
        LOCAL_ANALYSIS("análisis local"),
    }

    enum class Signature(val description: String) {
        PRESENT("presencia indicada"),
        NOT_FOUND("no detectada"),
        INTEGRITY_MATCH("coincidencia de integridad indicada"),
        INTEGRITY_MISMATCH("discrepancia de integridad indicada"),
        INDETERMINATE("resultado no concluyente"),
    }

    init {
        require(caseNumber == null || CASE_NUMBER.matches(caseNumber))
        require(csv == null || CSV.matches(csv))
    }

    private companion object {
        val CASE_NUMBER = Regex("[A-Za-z0-9][A-Za-z0-9._/-]{0,95}")
        val CSV = Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,95}")
    }
}
