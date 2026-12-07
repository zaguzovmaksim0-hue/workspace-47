package dev.junta.firmamobile.browser

import java.util.Random
import org.junit.Assert.*
import org.junit.Test

class UploadAcceptTypesTest {
    private val known = listOf(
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
        "image/*" to "image/*",
    )

    @Test fun allCommonExtensionsMapToCanonicalTypes() {
        for ((extension, type) in known) {
            assertEquals(listOf(type), UploadAcceptTypes.resolve(arrayOf("  ${extension.uppercase()}  ")))
        }
    }

    @Test fun emptyWildcardUnknownMalformedOrTooManyTypesAreUnrestricted() {
        for (raw in listOf("", ", ,", "*/*", ".xsig", ".csig", ".p7s", ".p7m", ".weird", "*/pdf", "garbage")) {
            assertTrue(raw, UploadAcceptTypes.resolve(arrayOf(raw)).isEmpty())
            if (raw.isNotBlank() && raw != ", ,") {
                assertTrue(raw, UploadAcceptTypes.resolve(arrayOf("application/pdf,$raw")).isEmpty())
            }
        }
        assertTrue(UploadAcceptTypes.resolve(Array(17) { "application/x-test-$it" }).isEmpty())
        assertEquals(16, UploadAcceptTypes.resolve(Array(16) { "application/x-test-$it" }).size)
    }

    @Test fun nullPlatformEntriesAreIgnoredSafely() {
        val mixed: Array<out String?> = arrayOf(null, " .PDF ", null)
        assertEquals(listOf("application/pdf"), UploadAcceptTypes.resolve(mixed))
        assertTrue(UploadAcceptTypes.resolve(arrayOf<String?>(null)).isEmpty())
    }

    @Test fun seeded500CasesKeepEveryResolvableTypeOrFallBackWithoutTruncation() {
        val rng = Random(4706266L)
        repeat(500) { case ->
            val selected = List(1 + rng.nextInt(20)) { known[rng.nextInt(known.size)] }
            val tokens = selected.map { (extension, type) ->
                val token = if (rng.nextBoolean()) extension else type
                if (rng.nextBoolean()) " ${token.uppercase()} " else token
            }.toMutableList()
            val unknown = case % 3 == 0
            if (unknown) tokens.add(rng.nextInt(tokens.size + 1), listOf(".xsig", ".CSIG", ".p7s", ".p7m")[case % 4])
            val input = tokens.chunked(1 + rng.nextInt(5)).map { it.joinToString(",") }.toTypedArray()
            val expected = if (unknown) emptyList() else selected.map { it.second }.distinct()
            assertEquals("case $case", expected, UploadAcceptTypes.resolve(input))
        }
    }
}
