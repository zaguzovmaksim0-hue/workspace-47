package dev.junta.firmamobile.docintel

import java.io.ByteArrayOutputStream
import java.util.Locale

/** Small, deterministic PDFs made solely from synthetic test labels, including page rotation. */
internal object SyntheticOfficialPdf {
    fun create(vararg pages: String, rotation: Int = 0): ByteArray {
        val data = ByteArrayOutputStream()
        val offsets = mutableListOf<Int>()
        fun put(value: String) = data.write(value.toByteArray(Charsets.ISO_8859_1))
        fun obj(value: String) {
            offsets += data.size()
            put("${offsets.size} 0 obj\n$value\nendobj\n")
        }
        put("%PDF-1.4\n")
        obj("<< /Type /Catalog /Pages 2 0 R >>")
        val indices = pages.indices.joinToString(" ") { "${4 + 2 * it} 0 R" }
        obj("<< /Type /Pages /Kids [$indices] /Count ${pages.size} >>")
        obj("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>")
        pages.forEachIndexed { index, page ->
            obj(
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Rotate $rotation " +
                    "/Resources << /Font << /F1 3 0 R >> >> /Contents ${5 + 2 * index} 0 R >>",
            )
            val body = if (page.isEmpty()) {
                "q 0.5 g 50 50 200 200 re f Q\n"
            } else {
                val lines = page.lines().joinToString("\n") {
                    val safe = it.replace("\\", "\\\\").replace("(", "\\(").replace(")", "\\)")
                    "($safe) Tj T*"
                }
                "BT /F1 11 Tf 40 745 Td 15 TL\n$lines\nET\n"
            }
            obj("<< /Length ${body.length} >>\nstream\n${body}endstream")
        }
        val xref = data.size()
        val size = offsets.size + 1
        put("xref\n0 $size\n0000000000 65535 f \n")
        offsets.forEach { put(String.format(Locale.ROOT, "%010d 00000 n \n", it)) }
        put("trailer\n<< /Size $size /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return data.toByteArray()
    }
}
