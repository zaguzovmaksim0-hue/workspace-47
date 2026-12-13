package dev.junta.firmamobile.ui.documents

import androidx.annotation.StringRes
import dev.junta.firmamobile.R

private const val BATCH_LIMIT = 12
private const val ROUTE_INPUTS = 3

/** Only the four primary cards sit outside these two shelves. Each tool declares its real inputs. */
internal enum class DocumentAction(
    @StringRes val title: Int,
    val slots: IntRange = 1..1,
    @StringRes val field: Int? = null,
    val mime: String = "application/pdf",
) {
    COMPRESS(R.string.dv_compress),
    CHECK_PAGES(R.string.dv_pages),
    PREFLIGHT(R.string.dv_preflight),
    COMPARE(R.string.dv_compare, 2..2),
    FIELDS(R.string.dv_fields),
    PROTECTED_COPY(R.string.dv_protect, field = R.string.dv_recipient),
    CODES(R.string.dv_codes),
    PAPER(R.string.dv_paper, 0..0, R.string.dv_paper_value),
    TIMESTAMP(R.string.dv_timestamp, 2..2, mime = "*/*"),
    CERTIFICATE(R.string.dv_issuer, mime = "*/*"),
    COORDINATE(R.string.dv_coordinate, ROUTE_INPUTS..ROUTE_INPUTS, mime = "*/*"),
    ZIP(R.string.dv_zip, 1..BATCH_LIMIT, mime = "*/*"),
    FIND(R.string.dv_find, 1..BATCH_LIMIT, R.string.dv_search, "*/*"),
    FILE_COPY(R.string.dv_rename, field = R.string.dv_agency),
    ACTIVITY(R.string.dv_ledger, 0..0, R.string.dv_entries),
}

internal class DocumentGroup(@StringRes val title: Int, val actions: List<DocumentAction>)

internal object DocumentToolRegistry {
    val verification = listOf(
        DocumentAction.CODES,
        DocumentAction.PAPER,
        DocumentAction.TIMESTAMP,
        DocumentAction.CERTIFICATE,
    )

    val groups = listOf(
        DocumentGroup(
            R.string.dv_lab,
            listOf(
                DocumentAction.COMPRESS,
                DocumentAction.CHECK_PAGES,
                DocumentAction.PREFLIGHT,
                DocumentAction.COMPARE,
                DocumentAction.FIELDS,
                DocumentAction.PROTECTED_COPY,
            ),
        ),
        DocumentGroup(
            R.string.dv_archive,
            listOf(
                DocumentAction.ZIP,
                DocumentAction.FILE_COPY,
                DocumentAction.FIND,
                DocumentAction.ACTIVITY,
                DocumentAction.COORDINATE,
            ),
        ),
    )
}
