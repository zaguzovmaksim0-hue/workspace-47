package dev.junta.firmamobile.browser

/** HTML accept is a picker hint, never a permission or a validation of selected content. */
internal object UploadAcceptTypes {
    private val extensions = mapOf(
        ".pdf" to "application/pdf",
        ".jpg" to "image/jpeg",
        ".jpeg" to "image/jpeg",
        ".png" to "image/png",
        ".gif" to "image/gif",
        ".webp" to "image/webp",
        ".xml" to "application/xml",
        ".txt" to "text/plain",
        ".csv" to "text/csv",
        ".doc" to "application/msword",
        ".docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        ".odt" to "application/vnd.oasis.opendocument.text",
        ".xls" to "application/vnd.ms-excel",
        ".xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        ".ods" to "application/vnd.oasis.opendocument.spreadsheet",
        ".zip" to "application/zip",
    )
    private val mime = Regex("[a-z0-9!#$&^_.+-]+/(?:[a-z0-9!#$&^_.+-]+|\\*)")
    private const val MAX_TYPES = 16

    private const val MAX_HINT_ENTRIES = 64
    private const val MAX_HINT_CHARS = 4096

    /** Empty means unrestricted: a provider may label .xsig or .csig as XML, binary, or an unknown type. */
    fun resolve(accept: Array<out String?>): List<String> {
        // A hint affects convenience only. On excess leave every document selectable.
        val bounded = accept.size <= MAX_HINT_ENTRIES && accept.sumOf { it?.length?.toLong() ?: 0L } <= MAX_HINT_CHARS
        return if (bounded) parseHints(accept) else emptyList()
    }

    private fun parseHints(accept: Array<out String?>): List<String> {
        val types = linkedSetOf<String>()
        for (raw in accept) {
            if (raw == null) continue
            for (part in raw.split(',', ';')) {
                val token = part.trim().lowercase()
                if (token.isEmpty()) continue
                val type = extensions[token] ?: token.takeIf(mime::matches)
                if (type == null || (types.size == MAX_TYPES && type !in types)) return emptyList()
                types.add(type)
            }
        }
        return types.toList()
    }
}
