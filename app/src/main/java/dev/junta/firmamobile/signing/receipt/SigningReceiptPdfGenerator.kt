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

/**
 * Generates a clean, legible 1-page A4 (595 x 842 pt) electronic signature receipt PDF
 * using Android's native [PdfDocument] API with zero external dependencies.
 */
object SigningReceiptPdfGenerator {
    const val PAGE_WIDTH_PT = 595
    const val PAGE_HEIGHT_PT = 842

    private const val MARGIN_X = 44f
    private const val CONTENT_WIDTH = PAGE_WIDTH_PT - (MARGIN_X * 2)
    private const val HEADER_TOP = 36f
    private const val HEADER_HEIGHT = 76f
    private const val FOOTER_Y = PAGE_HEIGHT_PT - 68f

    private const val LABEL_COL_WIDTH = 152f
    private const val CELL_PAD_X = 10f
    private const val CELL_PAD_Y = 7f

    private val COLOR_PRIMARY = Color.rgb(18, 78, 52)
    private val COLOR_PRIMARY_SOFT = Color.rgb(235, 244, 239)
    private val COLOR_INK = Color.rgb(28, 34, 38)
    private val COLOR_MUTED = Color.rgb(92, 102, 110)
    private val COLOR_BORDER = Color.rgb(208, 216, 220)
    private val COLOR_ROW_ALT = Color.rgb(246, 248, 249)
    private val COLOR_CHECKSUM_BG = Color.rgb(242, 245, 247)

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
        val shaLines = SigningReceiptFormatter.formatSha256Lines(data.sha256Hex)
        val auditPayload = SigningReceiptFormatter.formatVerificationPayload(data)
        val originValue = SigningReceiptFormatter.sanitizeSingleLine(data.originDomain)
            .ifEmpty { labels.localOriginFallback }
        val verificationValue = SigningReceiptFormatter.sanitizeSingleLine(data.verificationSummary)
            .ifEmpty { labels.verificationDefault }
        val serialValue = SigningReceiptFormatter.formatCertificateSerial(data.certificateSerialHex)
            .ifEmpty { labels.emptyValue }

        val document = PdfDocument()
        try {
            val pageInfo = PdfDocument.PageInfo.Builder(PAGE_WIDTH_PT, PAGE_HEIGHT_PT, 1).create()
            val page = document.startPage(pageInfo)
            val canvas = page.canvas

            drawHeader(
                canvas = canvas,
                labels = labels,
                signatureFormat = SigningReceiptFormatter.sanitizeSingleLine(data.signatureFormat)
                    .uppercase(Locale.ROOT)
                    .ifEmpty { labels.emptyValue },
            )

            var cursorY = HEADER_TOP + HEADER_HEIGHT + 22f

            val documentRows = listOf(
                labels.documentName to displayOrFallback(data.documentName, labels.emptyValue),
                labels.signedFileName to displayOrFallback(data.signedFileName, labels.emptyValue),
                labels.signatureFormat to displayOrFallback(data.signatureFormat, labels.emptyValue),
                labels.signedAtUtc to displayOrFallback(data.signedAtUtcIso, labels.emptyValue),
                labels.originDomain to originValue,
            )
            cursorY = drawMetadataSection(canvas, labels.sectionDocument, documentRows, cursorY)
            cursorY += 16f

            val signerRows = listOf(
                labels.signerCommonName to displayOrFallback(data.signerCommonName, labels.emptyValue),
                labels.signerIdentifier to displayOrFallback(data.signerIdentifier, labels.emptyValue),
                labels.issuerName to displayOrFallback(data.issuerName, labels.emptyValue),
                labels.certificateSerial to serialValue,
            )
            cursorY = drawMetadataSection(canvas, labels.sectionSigner, signerRows, cursorY)
            cursorY += 18f

            cursorY = drawChecksumBlock(
                canvas = canvas,
                title = labels.sectionChecksum,
                shaLines = shaLines,
                auditLabel = labels.auditPayloadLabel,
                auditPayload = auditPayload,
                startY = cursorY,
            )
            cursorY += 16f

            drawVerificationBox(
                canvas = canvas,
                sectionTitle = labels.sectionVerification,
                statusLabel = labels.verificationSummary,
                statusText = verificationValue,
                startY = cursorY,
                maxBottomY = FOOTER_Y - 12f,
            )

            drawFooter(canvas = canvas, labels = labels)

            document.finishPage(page)
            document.writeTo(outputStream)
        } finally {
            document.close()
        }
    }

    private fun drawHeader(
        canvas: Canvas,
        labels: SigningReceiptLabels,
        signatureFormat: String,
    ) {
        val headerRect = RectF(MARGIN_X, HEADER_TOP, MARGIN_X + CONTENT_WIDTH, HEADER_TOP + HEADER_HEIGHT)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_PRIMARY
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(headerRect, 8f, 8f, bgPaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 16.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_PRIMARY_SOFT
            textSize = 10f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }

        val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_PRIMARY_SOFT
            style = Paint.Style.FILL
        }
        val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_PRIMARY
            textSize = 9.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val badgeTextWidth = badgeTextPaint.measureText(signatureFormat)
        val badgeWidth = (badgeTextWidth + 20f).coerceIn(54f, 120f)
        val badgeRect = RectF(
            headerRect.right - 16f - badgeWidth,
            headerRect.top + 24f,
            headerRect.right - 16f,
            headerRect.top + 48f,
        )
        canvas.drawRoundRect(badgeRect, 4f, 4f, badgePaint)
        val badgeTextX = badgeRect.left + ((badgeRect.width() - badgeTextWidth) / 2f)
        canvas.drawText(signatureFormat, badgeTextX, badgeRect.top + 15.5f, badgeTextPaint)

        val maxTitleWidth = (badgeRect.left - headerRect.left - 28f).coerceAtLeast(120f)
        val titleLine = fitSingleLine(labels.title, titlePaint, maxTitleWidth)
        val subtitleLine = fitSingleLine(labels.subtitle, subtitlePaint, maxTitleWidth)

        canvas.drawText(titleLine, headerRect.left + 16f, headerRect.top + 34f, titlePaint)
        canvas.drawText(subtitleLine, headerRect.left + 16f, headerRect.top + 54f, subtitlePaint)
    }

    private fun drawMetadataSection(
        canvas: Canvas,
        title: String,
        rows: List<Pair<String, String>>,
        startY: Float,
    ): Float {
        val sectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_PRIMARY
            textSize = 11f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_MUTED
            textSize = 9.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_INK
            textSize = 9.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val rowBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_ROW_ALT
            style = Paint.Style.FILL
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_BORDER
            style = Paint.Style.STROKE
            strokeWidth = 0.75f
        }

        canvas.drawText(title, MARGIN_X, startY, sectionPaint)
        var y = startY + 8f
        val tableTop = y
        val valueColWidth = CONTENT_WIDTH - LABEL_COL_WIDTH - (CELL_PAD_X * 3)
        val lineHeight = 13f

        rows.forEachIndexed { index, (label, value) ->
            val wrappedValues = wrapText(value, valuePaint, valueColWidth, maxLines = 3)
            val rowHeight = (wrappedValues.size * lineHeight) + (CELL_PAD_Y * 2)
            if (index % 2 == 1) {
                canvas.drawRect(MARGIN_X, y, MARGIN_X + CONTENT_WIDTH, y + rowHeight, rowBgPaint)
            }
            if (index > 0) {
                canvas.drawLine(MARGIN_X, y, MARGIN_X + CONTENT_WIDTH, y, borderPaint)
            }

            val firstLineBaseline = y + CELL_PAD_Y + 9.5f
            canvas.drawText(
                fitSingleLine(label, labelPaint, LABEL_COL_WIDTH - (CELL_PAD_X * 2)),
                MARGIN_X + CELL_PAD_X,
                firstLineBaseline,
                labelPaint,
            )
            wrappedValues.forEachIndexed { lineIdx, line ->
                canvas.drawText(
                    line,
                    MARGIN_X + LABEL_COL_WIDTH + CELL_PAD_X,
                    firstLineBaseline + (lineIdx * lineHeight),
                    valuePaint,
                )
            }
            y += rowHeight
        }

        // Outer border and column divider
        canvas.drawRect(MARGIN_X, tableTop, MARGIN_X + CONTENT_WIDTH, y, borderPaint)
        canvas.drawLine(
            MARGIN_X + LABEL_COL_WIDTH,
            tableTop,
            MARGIN_X + LABEL_COL_WIDTH,
            y,
            borderPaint,
        )
        return y
    }

    private fun drawChecksumBlock(
        canvas: Canvas,
        title: String,
        shaLines: List<String>,
        auditLabel: String,
        auditPayload: String,
        startY: Float,
    ): Float {
        val sectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_PRIMARY
            textSize = 11f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val monoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_INK
            textSize = 10.5f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val auditLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_MUTED
            textSize = 8.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val auditMonoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_MUTED
            textSize = 8f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_CHECKSUM_BG
            style = Paint.Style.FILL
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_BORDER
            style = Paint.Style.STROKE
            strokeWidth = 0.75f
        }

        canvas.drawText(title, MARGIN_X, startY, sectionPaint)
        val boxTop = startY + 8f
        val innerWidth = CONTENT_WIDTH - 24f
        val auditLines = wrapText(auditPayload, auditMonoPaint, innerWidth, maxLines = 3)
        val boxHeight = 14f + (shaLines.size * 15f) + 12f + 12f + (auditLines.size * 11f) + 10f
        val boxRect = RectF(MARGIN_X, boxTop, MARGIN_X + CONTENT_WIDTH, boxTop + boxHeight)

        canvas.drawRoundRect(boxRect, 6f, 6f, bgPaint)
        canvas.drawRoundRect(boxRect, 6f, 6f, borderPaint)

        var y = boxTop + 20f
        shaLines.forEach { line ->
            canvas.drawText(line, MARGIN_X + 12f, y, monoPaint)
            y += 15f
        }
        y += 6f
        canvas.drawText(auditLabel, MARGIN_X + 12f, y, auditLabelPaint)
        y += 12f
        auditLines.forEach { line ->
            canvas.drawText(line, MARGIN_X + 12f, y, auditMonoPaint)
            y += 11f
        }
        return boxRect.bottom
    }

    private fun drawVerificationBox(
        canvas: Canvas,
        sectionTitle: String,
        statusLabel: String,
        statusText: String,
        startY: Float,
        maxBottomY: Float,
    ) {
        val sectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_PRIMARY
            textSize = 11f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_PRIMARY
            textSize = 9.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_INK
            textSize = 9.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_PRIMARY_SOFT
            style = Paint.Style.FILL
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_PRIMARY
            style = Paint.Style.STROKE
            strokeWidth = 0.75f
        }

        if (startY + 40f > maxBottomY) return

        canvas.drawText(sectionTitle, MARGIN_X, startY, sectionPaint)
        val boxTop = startY + 8f
        val wrapped = wrapText(statusText, bodyPaint, CONTENT_WIDTH - 24f, maxLines = 4)
        val desiredHeight = 24f + (wrapped.size * 13f) + 10f
        val boxBottom = (boxTop + desiredHeight).coerceAtMost(maxBottomY)
        val rect = RectF(MARGIN_X, boxTop, MARGIN_X + CONTENT_WIDTH, boxBottom)

        canvas.drawRoundRect(rect, 6f, 6f, bgPaint)
        canvas.drawRoundRect(rect, 6f, 6f, borderPaint)

        canvas.drawText(statusLabel, MARGIN_X + 12f, boxTop + 17f, labelPaint)
        var y = boxTop + 32f
        for (line in wrapped) {
            if (y > boxBottom - 6f) break
            canvas.drawText(line, MARGIN_X + 12f, y, bodyPaint)
            y += 13f
        }
    }

    private fun drawFooter(canvas: Canvas, labels: SigningReceiptLabels) {
        val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_BORDER
            strokeWidth = 0.75f
        }
        val notePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_MUTED
            textSize = 8f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val pagePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_MUTED
            textSize = 8f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.RIGHT
        }

        canvas.drawLine(MARGIN_X, FOOTER_Y, MARGIN_X + CONTENT_WIDTH, FOOTER_Y, dividerPaint)
        val noteLines = wrapText(labels.footerNote, notePaint, CONTENT_WIDTH - 90f, maxLines = 2)
        var y = FOOTER_Y + 14f
        noteLines.forEach { line ->
            canvas.drawText(line, MARGIN_X, y, notePaint)
            y += 11f
        }
        canvas.drawText(labels.pageIndicator, MARGIN_X + CONTENT_WIDTH, FOOTER_Y + 14f, pagePaint)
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
                break
            }
            if (isLastAllowed) {
                lines.add(fitSingleLine(remaining, paint, maxWidth))
                break
            }
            val count = paint.breakText(remaining, true, maxWidth, null).coerceAtLeast(1)
            val candidate = remaining.substring(0, count)
            val spaceIdx = candidate.lastIndexOf(' ')
            val breakIdx = if (spaceIdx > count / 2) spaceIdx else count
            lines.add(remaining.substring(0, breakIdx).trimEnd())
            remaining = remaining.substring(breakIdx).trimStart()
        }
        return lines.ifEmpty { listOf("") }
    }
}
