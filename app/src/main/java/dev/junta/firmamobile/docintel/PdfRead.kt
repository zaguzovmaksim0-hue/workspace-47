package dev.junta.firmamobile.docintel

import java.io.InputStream

/** Open a fresh stream only on explicit inspection. The reader closes the stream on all paths. */
internal fun interface OfficialPdfSource {
    fun open(): InputStream
}

internal sealed interface PdfRead {
    /** Text extraction is not signature verification. Non-text pages have not been interpreted. */
    data class Complete(val pages: Int, val textPages: Int) : PdfRead {
        init {
            require(pages in 1..PdfLimits.PAGES && textPages in 1..pages)
        }
    }

    enum class Refusal : PdfRead { READ_FAILED, UNSUPPORTED, ENCRYPTED, NO_TEXT, LIMIT, TIMEOUT }
}

internal object PdfLimits {
    const val BYTES = 8 * 1024 * 1024
    const val SCRATCH = 8L * 1024 * 1024
    const val PAGES = 24
    const val PAGE_CHARS = 12_000
    const val TOTAL_CHARS = 80_000
    const val TIME_MS = 6_000L
}
