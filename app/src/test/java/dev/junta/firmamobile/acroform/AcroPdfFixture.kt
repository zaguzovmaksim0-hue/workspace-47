package dev.junta.firmamobile.acroform

/** One real page, an xref table, and numbered field/widget objects starting at 5. */
internal fun formPdf(
    vararg objects: String,
    roots: List<Int>? = objects.indices.map { it + 5 },
    form: String? = "",
): ByteArray {
    val reference = if (form == null) "" else "/AcroForm 4 0 R"
    val fields = roots?.joinToString(" ", prefix = "/Fields [", postfix = "]") { "$it 0 R" }.orEmpty()
    val bodies = listOf(
        "<< /Type /Catalog /Pages 2 0 R $reference >>",
        "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
        "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 600 800] >>",
        "<< $fields ${form.orEmpty()} >>",
    ) + objects
    val file = StringBuilder("%PDF-1.7\n")
    val entries = bodies.mapIndexed { index, body ->
        val offset = file.length.toString().padStart(10, '0')
        file.append("${index + 1} 0 obj\n$body\nendobj\n")
        "$offset 00000 n \n"
    }
    val start = file.length
    file.append("xref\n0 ${entries.size + 1}\n0000000000 65535 f \n")
    entries.forEach(file::append)
    file.append("trailer\n<< /Root 1 0 R /Size ${entries.size + 1} >>\nstartxref\n$start\n%%EOF\n")
    return file.toString().toByteArray(Charsets.ISO_8859_1)
}

/** Place the extra whitespace BEFORE xref, keep object offsets and recalculate startxref. */
internal fun paddedFormPdf(target: Int): ByteArray {
    val file = formPdf("<< /FT /Tx /T (datos) >>").toString(Charsets.US_ASCII)
    val oldOffset = file.indexOf("xref\n")
    val table = file.substring(oldOffset).substringBefore("startxref\n")
    val provisional = target - table.length - "startxref\n\n%%EOF\n".length
    val newOffset = provisional - provisional.toString().length
    val tail = "$table" + "startxref\n$newOffset\n%%EOF\n"
    check(newOffset >= oldOffset && newOffset + tail.length == target)
    val bytes = ByteArray(target) { ' '.code.toByte() }
    file.substring(0, oldOffset).toByteArray().copyInto(bytes)
    tail.toByteArray().copyInto(bytes, newOffset)
    return bytes
}
