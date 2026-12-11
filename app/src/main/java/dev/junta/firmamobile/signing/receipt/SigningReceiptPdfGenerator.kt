package dev.junta.firmamobile.signing.receipt

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.Locale

private object ReceiptLayout {
    const val PAGE_WIDTH_PT = 595
    const val PAGE_HEIGHT_PT = 842
    const val MARGIN_X = 44f
    const val CONTENT_WIDTH = PAGE_WIDTH_PT - (MARGIN_X * 2f)
    const val HEADER_TOP = 36f
    const val HEADER_HEIGHT = 76f
    const val FOOTER_Y = PAGE_HEIGHT_PT - 68f
    const val LABEL_COL_WIDTH = 152f
    const val CELL_PAD_X = 10f
    const val CELL_PAD_Y = 7f
    const val CELL_PAD_TRIPLE = 3f
    const val HEADER_BOTTOM_GAP = 22f
    const val SECTION_GAP_SMALL = 16f
    const val SECTION_GAP_MEDIUM = 18f
    const val FOOTER_CLEARANCE = 12f
    const val CORNER_RADIUS_LG = 8f
    const val CORNER_RADIUS_MD = 6f
    const val CORNER_RADIUS_SM = 4f
    const val STROKE_THIN = 0.75f
    const val TEXT_TITLE = 16.5f
    const val TEXT_SECTION = 11f
    const val TEXT_MONO = 10.5f
    const val TEXT_SUBTITLE = 10f
    const val TEXT_BODY = 9.5f
    const val TEXT_AUDIT_LABEL = 8.5f
    const val TEXT_SMALL = 8f
    const val BADGE_PAD_X = 20f
    const val BADGE_MIN_WIDTH = 54f
    const val BADGE_MAX_WIDTH = 120f
    const val BADGE_RIGHT_INSET = 16f
    const val BADGE_TOP_OFFSET = 24f
    const val BADGE_BOTTOM_OFFSET = 48f
    const val BADGE_TEXT_BASELINE = 15.5f
    const val TITLE_RIGHT_GAP = 28f
    const val TITLE_LEFT_INSET = 16f
    const val TITLE_Y_OFFSET = 34f
    const val SUBTITLE_Y_OFFSET = 54f
    const val SECTION_TITLE_GAP = 8f
    const val LINE_HEIGHT_BODY = 13f
    const val LINE_HEIGHT_SHA = 15f
    const val LINE_HEIGHT_SMALL = 11f
    const val BOX_INNER_PAD_X = 12f
    const val BOX_INNER_PAD_DOUBLE = 24f
    const val CHECKSUM_TOP_PAD = 14f
    const val CHECKSUM_FIRST_Y = 20f
    const val CHECKSUM_MID_GAP = 12f
    const val CHECKSUM_AUDIT_GAP = 6f
    const val CHECKSUM_BOTTOM_PAD = 10f
    const val VERIFY_MIN_HEIGHT = 40f
    const val VERIFY_HEADER_HEIGHT = 24f
    const val VERIFY_LABEL_Y = 17f
    const val VERIFY_BODY_Y = 32f
    const val VERIFY_BOTTOM_PAD = 10f
    const val VERIFY_CLIP_MARGIN = 6f
    const val FOOTER_PAGE_COL_WIDTH = 90f
    const val FOOTER_TEXT_Y_OFFSET = 14f
    const val MAX_META_LINES = 3
    const val MAX_AUDIT_LINES = 3
    const val MAX_VERIFY_LINES = 4
    const val MAX_FOOTER_LINES = 2

    val COLOR_PRIMARY = Color.parseColor("#124E34")
    val COLOR_PRIMARY_SOFT = Color.parseColor("#EBF4EF")
    val COLOR_INK = Color.parseColor("#1C2226")
    val COLOR_MUTED = Color.parseColor("#5C666E")
    val COLOR_BORDER = Color.parseColor("#D0D8DC")
    val COLOR_ROW_ALT = Color.parseColor("#F6F8F9")
    val COLOR_CHECKSUM_BG = Color.parseColor("#F2F5F7")
}

private data class ChecksumBlockSpec(
    val title: String,
    val shaLines: List<String>,
    val auditLabel: String,
    val auditPayload: String,
    val startY: Float,
)

private data class VerificationBoxSpec(
    val sectionTitle: String,
    val statusLabel: String,
    val statusText: String,
    val startY: Float,
    val maxBottomY: Float,
)

/**
 * Generates a clean, legible 1-page A4 (595 x 842 pt) electronic signature receipt PDF
 * using Android's native [PdfDocument] API with zero external dependencies.
 */
object SigningReceiptPdfGenerator {
    const val PAGE_WIDTH_PT = ReceiptLayout.PAGE_WIDTH_PT
    const val PAGE_HEIGHT_PT = ReceiptLayout.PAGE_HEIGHT_PT

    fun generateToBytes(
        data: SigningReceiptData,
        locale: SigningReceiptLocale = SigningReceiptLocale.ES,
    ): ByteArray = ByteArrayOutputStream().use { buffer ->
        generate(data = data, locale = locale, outputStream = buffer)
        buffer.toByteArray()
    }

    fun generate(
        data: SigningReceiptData,
        locale: SigningReceiptLocale = SigningReceiptLocale.ES,
        outputStream: OutputStream,
    ) {
        val labels = SigningReceiptStrings.forLocale(locale)
        val document = PdfDocument()
        try {
            val pageInfo = PdfDocument.PageInfo.Builder(PAGE_WIDTH_PT, PAGE_HEIGHT_PT, 1).create()
            val page = document.startPage(pageInfo)
            renderReceiptPage(page.canvas, data, labels)
            document.finishPage(page)
            document.writeTo(outputStream)
        } finally {
            document.close()
        }
    }

    private fun renderReceiptPage(
        canvas: Canvas,
        data: SigningReceiptData,
        labels: SigningReceiptLabels,
    ) {
        val signatureFormat = SigningReceiptFormatter.sanitizeSingleLine(data.signatureFormat)
            .uppercase(Locale.ROOT)
            .ifEmpty { labels.emptyValue }
        drawHeader(canvas = canvas, labels = labels, signatureFormat = signatureFormat)

        var cursorY = ReceiptLayout.HEADER_TOP + ReceiptLayout.HEADER_HEIGHT + ReceiptLayout.HEADER_BOTTOM_GAP
        cursorY = drawMetadataSection(canvas, labels.sectionDocument, buildDocumentRows(data, labels), cursorY)
        cursorY += ReceiptLayout.SECTION_GAP_SMALL

        cursorY = drawMetadataSection(canvas, labels.sectionSigner, buildSignerRows(data, labels), cursorY)
        cursorY += ReceiptLayout.SECTION_GAP_MEDIUM

        cursorY = drawChecksumBlock(
            canvas = canvas,
            spec = ChecksumBlockSpec(
                title = labels.sectionChecksum,
                shaLines = SigningReceiptFormatter.formatSha256Lines(data.sha256Hex),
                auditLabel = labels.auditPayloadLabel,
                auditPayload = SigningReceiptFormatter.formatVerificationPayload(data),
                startY = cursorY,
            ),
        )
        cursorY += ReceiptLayout.SECTION_GAP_SMALL

        val verificationValue = SigningReceiptFormatter.sanitizeSingleLine(data.verificationSummary)
            .ifEmpty { labels.verificationDefault }
        drawVerificationBox(
            canvas = canvas,
            spec = VerificationBoxSpec(
                sectionTitle = labels.sectionVerification,
                statusLabel = labels.verificationSummary,
                statusText = verificationValue,
                startY = cursorY,
                maxBottomY = ReceiptLayout.FOOTER_Y - ReceiptLayout.FOOTER_CLEARANCE,
            ),
        )
        drawFooter(canvas = canvas, labels = labels)
    }

    private fun buildDocumentRows(
        data: SigningReceiptData,
        labels: SigningReceiptLabels,
    ): List<Pair<String, String>> {
        val originValue = SigningReceiptFormatter.sanitizeSingleLine(data.originDomain)
            .ifEmpty { labels.localOriginFallback }
        return listOf(
            labels.documentName to displayOrFallback(data.documentName, labels.emptyValue),
            labels.signedFileName to displayOrFallback(data.signedFileName, labels.emptyValue),
            labels.signatureFormat to displayOrFallback(data.signatureFormat, labels.emptyValue),
            labels.signedAtUtc to displayOrFallback(data.signedAtUtcIso, labels.emptyValue),
            labels.originDomain to originValue,
        )
    }

    private fun buildSignerRows(
        data: SigningReceiptData,
        labels: SigningReceiptLabels,
    ): List<Pair<String, String>> {
        val serialValue = SigningReceiptFormatter.formatCertificateSerial(data.certificateSerialHex)
            .ifEmpty { labels.emptyValue }
        return listOf(
            labels.signerCommonName to displayOrFallback(data.signerCommonName, labels.emptyValue),
            labels.signerIdentifier to displayOrFallback(data.signerIdentifier, labels.emptyValue),
            labels.issuerName to displayOrFallback(data.issuerName, labels.emptyValue),
            labels.certificateSerial to serialValue,
        )
    }

    private fun drawHeader(
        canvas: Canvas,
        labels: SigningReceiptLabels,
        signatureFormat: String,
    ) {
        val headerRect = RectF(
            ReceiptLayout.MARGIN_X,
            ReceiptLayout.HEADER_TOP,
            ReceiptLayout.MARGIN_X + ReceiptLayout.CONTENT_WIDTH,
            ReceiptLayout.HEADER_TOP + ReceiptLayout.HEADER_HEIGHT,
        )
        canvas.drawRoundRect(
            headerRect,
            ReceiptLayout.CORNER_RADIUS_LG,
            ReceiptLayout.CORNER_RADIUS_LG,
            fillPaint(ReceiptLayout.COLOR_PRIMARY),
        )

        val titlePaint = textPaint(Color.WHITE, ReceiptLayout.TEXT_TITLE, bold = true)
        val subtitlePaint = textPaint(ReceiptLayout.COLOR_PRIMARY_SOFT, ReceiptLayout.TEXT_SUBTITLE)
        val badgeTextPaint = textPaint(ReceiptLayout.COLOR_PRIMARY, ReceiptLayout.TEXT_BODY, bold = true)

        val badgeTextWidth = badgeTextPaint.measureText(signatureFormat)
        val badgeWidth = (badgeTextWidth + ReceiptLayout.BADGE_PAD_X)
            .coerceIn(ReceiptLayout.BADGE_MIN_WIDTH, ReceiptLayout.BADGE_MAX_WIDTH)
        val badgeRect = RectF(
            headerRect.right - ReceiptLayout.BADGE_RIGHT_INSET - badgeWidth,
            headerRect.top + ReceiptLayout.BADGE_TOP_OFFSET,
            headerRect.right - ReceiptLayout.BADGE_RIGHT_INSET,
            headerRect.top + ReceiptLayout.BADGE_BOTTOM_OFFSET,
        )
        canvas.drawRoundRect(
            badgeRect,
            ReceiptLayout.CORNER_RADIUS_SM,
            ReceiptLayout.CORNER_RADIUS_SM,
            fillPaint(ReceiptLayout.COLOR_PRIMARY_SOFT),
        )
        val badgeTextX = badgeRect.left + ((badgeRect.width() - badgeTextWidth) / 2f)
        canvas.drawText(signatureFormat, badgeTextX, badgeRect.top + ReceiptLayout.BADGE_TEXT_BASELINE, badgeTextPaint)

        val maxTitleWidth = (badgeRect.left - headerRect.left - ReceiptLayout.TITLE_RIGHT_GAP)
            .coerceAtLeast(ReceiptLayout.BADGE_MAX_WIDTH)
        canvas.drawText(
            fitSingleLine(labels.title, titlePaint, maxTitleWidth),
            headerRect.left + ReceiptLayout.TITLE_LEFT_INSET,
            headerRect.top + ReceiptLayout.TITLE_Y_OFFSET,
            titlePaint,
        )
        canvas.drawText(
            fitSingleLine(labels.subtitle, subtitlePaint, maxTitleWidth),
            headerRect.left + ReceiptLayout.TITLE_LEFT_INSET,
            headerRect.top + ReceiptLayout.SUBTITLE_Y_OFFSET,
            subtitlePaint,
        )
    }

    private fun drawMetadataSection(
        canvas: Canvas,
        title: String,
        rows: List<Pair<String, String>>,
        startY: Float,
    ): Float {
        val sectionPaint = textPaint(ReceiptLayout.COLOR_PRIMARY, ReceiptLayout.TEXT_SECTION, bold = true)
        val labelPaint = textPaint(ReceiptLayout.COLOR_MUTED, ReceiptLayout.TEXT_BODY, bold = true)
        val valuePaint = textPaint(ReceiptLayout.COLOR_INK, ReceiptLayout.TEXT_BODY)
        val rowBgPaint = fillPaint(ReceiptLayout.COLOR_ROW_ALT)
        val borderPaint = strokePaint(ReceiptLayout.COLOR_BORDER)

        canvas.drawText(title, ReceiptLayout.MARGIN_X, startY, sectionPaint)
        var y = startY + ReceiptLayout.SECTION_TITLE_GAP
        val tableTop = y
        val valueColWidth = ReceiptLayout.CONTENT_WIDTH -
            ReceiptLayout.LABEL_COL_WIDTH -
            (ReceiptLayout.CELL_PAD_X * ReceiptLayout.CELL_PAD_TRIPLE)
        val labelWidth = ReceiptLayout.LABEL_COL_WIDTH - (ReceiptLayout.CELL_PAD_X * 2f)

        val rightX = ReceiptLayout.MARGIN_X + ReceiptLayout.CONTENT_WIDTH
        val labelX = ReceiptLayout.MARGIN_X + ReceiptLayout.CELL_PAD_X
        rows.forEachIndexed { index, (label, value) ->
            val wrapped = wrapText(value, valuePaint, valueColWidth, ReceiptLayout.MAX_META_LINES)
            val rowHeight = (wrapped.size * ReceiptLayout.LINE_HEIGHT_BODY) + (ReceiptLayout.CELL_PAD_Y * 2f)
            if (index % 2 == 1) {
                canvas.drawRect(ReceiptLayout.MARGIN_X, y, rightX, y + rowHeight, rowBgPaint)
            }
            if (index > 0) {
                canvas.drawLine(ReceiptLayout.MARGIN_X, y, rightX, y, borderPaint)
            }
            val baseline = y + ReceiptLayout.CELL_PAD_Y + ReceiptLayout.TEXT_BODY
            canvas.drawText(fitSingleLine(label, labelPaint, labelWidth), labelX, baseline, labelPaint)
            wrapped.forEachIndexed { lineIdx, line ->
                val valueX = ReceiptLayout.MARGIN_X + ReceiptLayout.LABEL_COL_WIDTH + ReceiptLayout.CELL_PAD_X
                canvas.drawText(line, valueX, baseline + (lineIdx * ReceiptLayout.LINE_HEIGHT_BODY), valuePaint)
            }
            y += rowHeight
        }

        canvas.drawRect(ReceiptLayout.MARGIN_X, tableTop, rightX, y, borderPaint)
        val dividerX = ReceiptLayout.MARGIN_X + ReceiptLayout.LABEL_COL_WIDTH
        canvas.drawLine(dividerX, tableTop, dividerX, y, borderPaint)
        return y
    }

    private fun drawChecksumBlock(canvas: Canvas, spec: ChecksumBlockSpec): Float {
        val sectionPaint = textPaint(ReceiptLayout.COLOR_PRIMARY, ReceiptLayout.TEXT_SECTION, bold = true)
        val monoPaint = textPaint(ReceiptLayout.COLOR_INK, ReceiptLayout.TEXT_MONO, bold = true, mono = true)
        val auditLabelPaint = textPaint(ReceiptLayout.COLOR_MUTED, ReceiptLayout.TEXT_AUDIT_LABEL, bold = true)
        val auditMonoPaint = textPaint(ReceiptLayout.COLOR_MUTED, ReceiptLayout.TEXT_SMALL, mono = true)

        canvas.drawText(spec.title, ReceiptLayout.MARGIN_X, spec.startY, sectionPaint)
        val boxTop = spec.startY + ReceiptLayout.SECTION_TITLE_GAP
        val innerWidth = ReceiptLayout.CONTENT_WIDTH - ReceiptLayout.BOX_INNER_PAD_DOUBLE
        val auditLines = wrapText(spec.auditPayload, auditMonoPaint, innerWidth, ReceiptLayout.MAX_AUDIT_LINES)
        val boxHeight = ReceiptLayout.CHECKSUM_TOP_PAD +
            (spec.shaLines.size * ReceiptLayout.LINE_HEIGHT_SHA) +
            (ReceiptLayout.CHECKSUM_MID_GAP * 2f) +
            (auditLines.size * ReceiptLayout.LINE_HEIGHT_SMALL) +
            ReceiptLayout.CHECKSUM_BOTTOM_PAD
        val boxRect = RectF(
            ReceiptLayout.MARGIN_X,
            boxTop,
            ReceiptLayout.MARGIN_X + ReceiptLayout.CONTENT_WIDTH,
            boxTop + boxHeight,
        )

        canvas.drawRoundRect(
            boxRect,
            ReceiptLayout.CORNER_RADIUS_MD,
            ReceiptLayout.CORNER_RADIUS_MD,
            fillPaint(ReceiptLayout.COLOR_CHECKSUM_BG),
        )
        canvas.drawRoundRect(
            boxRect,
            ReceiptLayout.CORNER_RADIUS_MD,
            ReceiptLayout.CORNER_RADIUS_MD,
            strokePaint(ReceiptLayout.COLOR_BORDER),
        )

        val textX = ReceiptLayout.MARGIN_X + ReceiptLayout.BOX_INNER_PAD_X
        var y = boxTop + ReceiptLayout.CHECKSUM_FIRST_Y
        spec.shaLines.forEach { line ->
            canvas.drawText(line, textX, y, monoPaint)
            y += ReceiptLayout.LINE_HEIGHT_SHA
        }
        y += ReceiptLayout.CHECKSUM_AUDIT_GAP
        canvas.drawText(spec.auditLabel, textX, y, auditLabelPaint)
        y += ReceiptLayout.CHECKSUM_MID_GAP
        auditLines.forEach { line ->
            canvas.drawText(line, textX, y, auditMonoPaint)
            y += ReceiptLayout.LINE_HEIGHT_SMALL
        }
        return boxRect.bottom
    }

    private fun drawVerificationBox(canvas: Canvas, spec: VerificationBoxSpec) {
        if (spec.startY + ReceiptLayout.VERIFY_MIN_HEIGHT > spec.maxBottomY) return

        val sectionPaint = textPaint(ReceiptLayout.COLOR_PRIMARY, ReceiptLayout.TEXT_SECTION, bold = true)
        val labelPaint = textPaint(ReceiptLayout.COLOR_PRIMARY, ReceiptLayout.TEXT_BODY, bold = true)
        val bodyPaint = textPaint(ReceiptLayout.COLOR_INK, ReceiptLayout.TEXT_BODY)

        canvas.drawText(spec.sectionTitle, ReceiptLayout.MARGIN_X, spec.startY, sectionPaint)
        val boxTop = spec.startY + ReceiptLayout.SECTION_TITLE_GAP
        val innerWidth = ReceiptLayout.CONTENT_WIDTH - ReceiptLayout.BOX_INNER_PAD_DOUBLE
        val wrapped = wrapText(spec.statusText, bodyPaint, innerWidth, ReceiptLayout.MAX_VERIFY_LINES)
        val desiredHeight = ReceiptLayout.VERIFY_HEADER_HEIGHT +
            (wrapped.size * ReceiptLayout.LINE_HEIGHT_BODY) +
            ReceiptLayout.VERIFY_BOTTOM_PAD
        val boxBottom = (boxTop + desiredHeight).coerceAtMost(spec.maxBottomY)
        val rect = RectF(
            ReceiptLayout.MARGIN_X,
            boxTop,
            ReceiptLayout.MARGIN_X + ReceiptLayout.CONTENT_WIDTH,
            boxBottom,
        )

        canvas.drawRoundRect(
            rect,
            ReceiptLayout.CORNER_RADIUS_MD,
            ReceiptLayout.CORNER_RADIUS_MD,
            fillPaint(ReceiptLayout.COLOR_PRIMARY_SOFT),
        )
        canvas.drawRoundRect(
            rect,
            ReceiptLayout.CORNER_RADIUS_MD,
            ReceiptLayout.CORNER_RADIUS_MD,
            strokePaint(ReceiptLayout.COLOR_PRIMARY),
        )

        val textX = ReceiptLayout.MARGIN_X + ReceiptLayout.BOX_INNER_PAD_X
        canvas.drawText(spec.statusLabel, textX, boxTop + ReceiptLayout.VERIFY_LABEL_Y, labelPaint)
        var y = boxTop + ReceiptLayout.VERIFY_BODY_Y
        for (line in wrapped) {
            if (y > boxBottom - ReceiptLayout.VERIFY_CLIP_MARGIN) break
            canvas.drawText(line, textX, y, bodyPaint)
            y += ReceiptLayout.LINE_HEIGHT_BODY
        }
    }

    private fun drawFooter(canvas: Canvas, labels: SigningReceiptLabels) {
        val dividerPaint = strokePaint(ReceiptLayout.COLOR_BORDER)
        val notePaint = textPaint(ReceiptLayout.COLOR_MUTED, ReceiptLayout.TEXT_SMALL)
        val pagePaint = textPaint(ReceiptLayout.COLOR_MUTED, ReceiptLayout.TEXT_SMALL, bold = true).apply {
            textAlign = Paint.Align.RIGHT
        }

        canvas.drawLine(
            ReceiptLayout.MARGIN_X,
            ReceiptLayout.FOOTER_Y,
            ReceiptLayout.MARGIN_X + ReceiptLayout.CONTENT_WIDTH,
            ReceiptLayout.FOOTER_Y,
            dividerPaint,
        )
        val noteWidth = ReceiptLayout.CONTENT_WIDTH - ReceiptLayout.FOOTER_PAGE_COL_WIDTH
        val noteLines = wrapText(labels.footerNote, notePaint, noteWidth, ReceiptLayout.MAX_FOOTER_LINES)
        var y = ReceiptLayout.FOOTER_Y + ReceiptLayout.FOOTER_TEXT_Y_OFFSET
        noteLines.forEach { line ->
            canvas.drawText(line, ReceiptLayout.MARGIN_X, y, notePaint)
            y += ReceiptLayout.LINE_HEIGHT_SMALL
        }
        canvas.drawText(
            labels.pageIndicator,
            ReceiptLayout.MARGIN_X + ReceiptLayout.CONTENT_WIDTH,
            ReceiptLayout.FOOTER_Y + ReceiptLayout.FOOTER_TEXT_Y_OFFSET,
            pagePaint,
        )
    }
}

private fun textPaint(
    colorInt: Int,
    size: Float,
    bold: Boolean = false,
    mono: Boolean = false,
): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = colorInt
    textSize = size
    val family = if (mono) Typeface.MONOSPACE else Typeface.SANS_SERIF
    typeface = Typeface.create(family, if (bold) Typeface.BOLD else Typeface.NORMAL)
}

private fun fillPaint(colorInt: Int): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = colorInt
    style = Paint.Style.FILL
}

private fun strokePaint(colorInt: Int): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = colorInt
    style = Paint.Style.STROKE
    strokeWidth = ReceiptLayout.STROKE_THIN
}

private fun displayOrFallback(value: String?, fallback: String): String =
    SigningReceiptFormatter.sanitizeSingleLine(value).ifEmpty { fallback }

private fun fitSingleLine(text: String, paint: Paint, maxWidth: Float): String {
    if (paint.measureText(text) <= maxWidth) return text
    val ellipsis = "…"
    var end = text.length
    while (end > 1 && paint.measureText(text.substring(0, end) + ellipsis) > maxWidth) {
        end--
    }
    return text.substring(0, end).trimEnd() + ellipsis
}

private fun wrapText(text: String, paint: Paint, maxWidth: Float, maxLines: Int): List<String> {
    if (text.isEmpty()) return listOf("")
    val lines = mutableListOf<String>()
    var remaining = text
    while (remaining.isNotEmpty() && lines.size < maxLines) {
        val isLastAllowed = lines.size == maxLines - 1
        if (paint.measureText(remaining) <= maxWidth) {
            lines.add(remaining)
            remaining = ""
        } else if (isLastAllowed) {
            lines.add(fitSingleLine(remaining, paint, maxWidth))
            remaining = ""
        } else {
            val count = paint.breakText(remaining, true, maxWidth, null).coerceAtLeast(1)
            val candidate = remaining.substring(0, count)
            val spaceIdx = candidate.lastIndexOf(' ')
            val breakIdx = if (spaceIdx > count / 2) spaceIdx else count
            lines.add(remaining.substring(0, breakIdx).trimEnd())
            remaining = remaining.substring(breakIdx).trimStart()
        }
    }
    return lines.ifEmpty { listOf("") }
}
