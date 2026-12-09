package dev.junta.firmamobile.ui

internal enum class PdfPreviewPageAction { FIRST, PREVIOUS, NEXT, LAST }

/** Zero is the initial/unknown page sentinel; known positive counts always have a valid index. */
@ConsistentCopyVisibility
internal data class PdfPreviewPagePolicy private constructor(
    val pageCount: Int,
    val page: Int,
    val attempt: Long,
) {
    val canGoPrev: Boolean get() = pageCount > 0 && page > 0
    val canGoNext: Boolean get() = pageCount > 0 && page < pageCount - 1

    fun withPageCount(count: Int): PdfPreviewPagePolicy {
        val validCount = count.coerceAtLeast(0)
        return copy(pageCount = validCount, page = page.coerceIn(0, (validCount - 1).coerceAtLeast(0)))
    }

    fun move(action: PdfPreviewPageAction, sessionClosed: Boolean = false): PdfPreviewPagePolicy {
        val last = (pageCount - 1).coerceAtLeast(0)
        val target = when (action) {
            PdfPreviewPageAction.FIRST -> 0
            PdfPreviewPageAction.PREVIOUS -> if (canGoPrev) page - 1 else page
            PdfPreviewPageAction.NEXT -> if (canGoNext) page + 1 else page
            PdfPreviewPageAction.LAST -> last
        }
        return navigate(target, sessionClosed)
    }

    /** Strict one-based page input; rejection leaves the caller's navigation unchanged. */
    fun jumpToPage(rawInput: String, sessionClosed: Boolean = false): PdfPreviewPagePolicy? {
        val target = rawInput.takeIf { it.isNotEmpty() && it.all { char -> char in '0'..'9' } }
            ?.toIntOrNull()
        return if (target != null && target in 1..pageCount) navigate(target - 1, sessionClosed) else null
    }

    /** Only a changed page on a terminal session starts a new materialization. */
    private fun navigate(target: Int, sessionClosed: Boolean): PdfPreviewPagePolicy =
        if (target != page && sessionClosed) copy(page = target).retry() else copy(page = target)

    fun retry(): PdfPreviewPagePolicy = copy(attempt = attempt + 1)

    companion object {
        fun initial(): PdfPreviewPagePolicy = PdfPreviewPagePolicy(0, 0, 0)
    }
}
