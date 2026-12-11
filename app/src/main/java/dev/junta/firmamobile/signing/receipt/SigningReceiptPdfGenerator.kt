package dev.junta.firmamobile.signing.receipt

import android.graphics.Canvas
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.Locale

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
    ): ByteArray {
        val validated = SigningReceiptValidator.validateReceiptData(data)
        val prepared = PreparedReceiptPage(
            data = data,
            validated = validated,
            shaLines = SigningReceiptFormatter.formatSha256Lines(validated.sha256Hex),
            auditPayload = SigningReceiptFormatter.formatVerificationPayload(data),
        )
        val labels = SigningReceiptStrings.forLocale(locale)
        val document = PdfDocument()
        var openPage: PdfDocument.Page? = null
        val renderResult = runCatching {
            val pageInfo = PdfDocument.PageInfo.Builder(
                PAGE_WIDTH_PT,
                PAGE_HEIGHT_PT,
                ReceiptLayout.FIRST_PAGE_NUMBER,
            ).create()
            val page = document.startPage(pageInfo)
            openPage = page
            renderReceiptPage(page.canvas, prepared, labels)
            document.finishPage(page)
            openPage = null
            ByteArrayOutputStream().also { document.writeTo(it) }.toByteArray()
        }
        val primaryError = renderResult.exceptionOrNull()
        val cleanupError = closeDocumentSafely(document, openPage, primaryError)
        if (primaryError != null) {
            throw primaryError
        }
        if (cleanupError != null) {
            throw cleanupError
        }
        return renderResult.getOrThrow()
    }

    fun generate(
        data: SigningReceiptData,
        locale: SigningReceiptLocale = SigningReceiptLocale.ES,
        outputStream: OutputStream,
    ) {
        val pdfBytes = generateToBytes(data = data, locale = locale)
        outputStream.write(pdfBytes)
        outputStream.flush()
    }

    private fun renderReceiptPage(
        canvas: Canvas,
        prepared: PreparedReceiptPage,
        labels: SigningReceiptLabels,
    ) {
        val data = prepared.data
        val signatureFormat = SigningReceiptFormatter.sanitizeSingleLine(data.signatureFormat)
            .uppercase(Locale.ROOT)
            .ifEmpty { labels.emptyValue }
        drawReceiptHeader(canvas = canvas, labels = labels, signatureFormat = signatureFormat)

        var cursorY = ReceiptLayout.HEADER_TOP + ReceiptLayout.HEADER_HEIGHT + ReceiptLayout.HEADER_BOTTOM_GAP
        val docRows = buildDocumentRows(data, prepared.validated, labels)
        cursorY = drawMetadataSection(canvas, labels.sectionDocument, docRows, cursorY)
        cursorY += ReceiptLayout.SECTION_GAP_SMALL

        cursorY = drawMetadataSection(canvas, labels.sectionSigner, buildSignerRows(data, labels), cursorY)
        cursorY += ReceiptLayout.SECTION_GAP_MEDIUM

        cursorY = drawChecksumBlock(
            canvas = canvas,
            spec = ChecksumBlockSpec(
                title = labels.sectionChecksum,
                shaLines = prepared.shaLines,
                auditLabel = labels.auditPayloadLabel,
                auditPayload = prepared.auditPayload,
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
        drawReceiptFooter(canvas = canvas, labels = labels)
    }

    private fun buildDocumentRows(
        data: SigningReceiptData,
        validated: ValidatedReceiptData,
        labels: SigningReceiptLabels,
    ): List<Pair<String, String>> {
        val originValue = validated.originDomain ?: labels.localOriginFallback
        return listOf(
            labels.documentName to displayOrFallback(data.documentName, labels.emptyValue),
            labels.signedFileName to displayOrFallback(data.signedFileName, labels.emptyValue),
            labels.signatureFormat to displayOrFallback(data.signatureFormat, labels.emptyValue),
            labels.signedAtUtc to validated.signedAtUtcIso,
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
}
