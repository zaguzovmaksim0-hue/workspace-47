package dev.junta.firmamobile.shareintake

import java.util.Locale

internal fun pdf(comment: String = "A"): ByteArray {
    val body = StringBuilder("%PDF-1.7\n%$comment\n")
    val objects = listOf(
        "<< /Type /Catalog /Pages 2 0 R >>",
        "<< /Type /Pages /Count 1 /Kids [3 0 R] >>",
        "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 72 72] /Resources << >> >>",
    )
    val positions = objects.mapIndexed { index, value ->
        body.length.also { body.append("${index + 1} 0 obj\n$value\nendobj\n") }
    }
    val offset = body.length
    body.append("xref\n0 4\n0000000000 65535 f \n")
    positions.forEach { body.append(String.format(Locale.ROOT, "%010d 00000 n \n", it)) }
    body.append("trailer\n<< /Size 4 /Root 1 0 R >>\nstartxref\n$offset\n%%EOF\n")
    return body.toString().toByteArray(Charsets.US_ASCII)
}
