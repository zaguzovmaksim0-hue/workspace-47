package dev.junta.firmamobile.browser.download

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URLDecoder
import java.util.Base64
import java.util.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadArtifactsHardeningPropertyTest {
    @Test fun oversizedDataReceiptNeverWritesAPrefix() {
        val content = ByteArray(20_001) { 'a'.code.toByte() }
        val cases = listOf(
            "data:application/pdf;base64," + Base64.getEncoder().encodeToString(content),
            "data:application/xml," + "%C3%B1".repeat(10_001),
        )
        for (uri in cases) {
            val out = ByteArrayOutputStream()
            assertThrows(IOException::class.java) { DataUrlDocument.write(uri, out, 20_000) }
            assertEquals(0, out.size())
        }
    }

    @Test fun seededReceiptsRetainExactBytesDespiteParametersEscapesAndLineWrapping() {
        val random = Random(470_316)
        val media = listOf("application/pdf", "application/xml", "application/pkcs7-signature", "text/xml")
        repeat(96) { index ->
            val bytes = ByteArray(random.nextInt(257)).also(random::nextBytes)
            val mime = media[index % media.size]
            val raw = Base64.getEncoder().encodeToString(bytes)
            val wrapped = raw.chunked(1 + random.nextInt(12)).joinToString(" %0A\t").replace("=", "%3D")
            val uri = "data:$mime;charset=utf-8;name=Resoluci%C3%B3n.xsig;BASE64,$wrapped#no-se-envia"
            val out = ByteArrayOutputStream()
            val result = DataUrlDocument.write(uri, out, bytes.size.toLong())
            assertEquals(mime, result.mimeType)
            assertEquals(bytes.size.toLong(), result.receipt.bytes)
            assertArrayEquals(bytes, out.toByteArray())
            if (bytes.isNotEmpty()) {
                val rejected = ByteArrayOutputStream()
                assertThrows(IOException::class.java) { DataUrlDocument.write(uri, rejected, bytes.lastIndex.toLong()) }
                assertEquals(0, rejected.size())
            }
        }
        val out = ByteArrayOutputStream()
        DataUrlDocument.write("data:application/xml;charset=utf-8;name=x.xml,Pe%C3%B1a+%23📄#ignorar", out)
        assertEquals("Peña+#📄", out.toString("UTF-8"))
        val literal = ByteArrayOutputStream()
        DataUrlDocument.write("data:application/xml,%１２%AB", literal)
        assertArrayEquals("%１２".toByteArray() + 0xab.toByte(), literal.toByteArray())
    }

    @Test fun reportsKeepTrueSuffixUnderTruncationButCannotOpenAsExecutables() {
        val suffixes = listOf(".pdf", ".xml", ".xsig", ".csig")
        val prefix = "Recepción " + "ñ".repeat(9_000)
        for (ext in suffixes) {
            val result = DownloadFileName.safe(prefix + ext)
            assertTrue(result.startsWith("Recepción "))
            assertTrue(result.endsWith(ext))
            assertTrue(result.toByteArray(Charsets.UTF_8).size <= 180)
        }
        for (name in listOf("recibo.pdf.APK", "../re\\cibo.ExE", "resolución.a\u202epk", "firma.exe. ")) {
            assertTrue(name, DownloadFileName.safe(name).endsWith(".bin"))
        }
        assertTrue(DownloadFileName.safe(prefix + ".csig" + "\t".repeat(90)).endsWith(".csig"))
        assertEquals("Peña.pdf", DownloadFileName.safe("Pen\u202e\u0303a.pdf"))
        val clipped = DownloadFileName.safe("a".repeat(176) + ".exe extra (sin extensión)")
        assertFalse(clipped.endsWith(".exe", ignoreCase = true))
    }

    @Test fun seededReceiptNamesAreSafeStableAndKeepRecognizedSuffixes() {
        val random = Random(470_317)
        val parts = listOf("á", "ñ", "ç", "ü", "C", "🙂", "\u202e", "\u0085", "\u2028", ".")
        repeat(160) { index ->
            val generated = List(random.nextInt(180)) { parts[random.nextInt(parts.size)] }.joinToString("")
            val suffix = listOf(".PDF", ".xml", ".csig", ".xsig", ".ApK")[index % 5]
            val safe = DownloadFileName.safe("../Peña\\" + generated + suffix)
            assertTrue(safe.endsWith(if (suffix == ".ApK") ".bin" else suffix))
            assertEquals(safe, DownloadFileName.safe(safe))
            assertTrue(safe.toByteArray(Charsets.UTF_8).size <= 180)
            assertFalse(safe.any { it.isISOControl() || it in "/\\\u202e\u2028\u2029" })
        }
    }

    @Test fun boundedCopyAcceptsAnEmptyReceiptWithoutAllowingAnOverflowByte() {
        val empty = ByteArrayOutputStream()
        assertEquals(0L, BoundedDocumentCopy.copy(byteArrayOf().inputStream(), empty, 0, 0).bytes)
        assertThrows(IOException::class.java) { BoundedDocumentCopy.copy(byteArrayOf(1).inputStream(), empty, 0) }
        assertEquals(0, empty.size())
        val longer = ByteArrayOutputStream()
        assertThrows(IOException::class.java) {
            BoundedDocumentCopy.copy("abc".byteInputStream(), longer, 100, expectedLength = 1)
        }
        assertTrue(longer.size() <= 1)
    }

    @Test fun seededStreamsNeverWritePastEitherDeclaredCeiling() {
        val random = Random(470_319)
        repeat(96) {
            val size = random.nextInt(480)
            val limit = (size + random.nextInt(3) - 1).coerceAtLeast(0)
            val declared = listOf(-1, size, size + 1, (size - 1).coerceAtLeast(0))[random.nextInt(4)]
            val bytes = ByteArray(size).also(random::nextBytes)
            val out = ByteArrayOutputStream()
            val copy = {
                BoundedDocumentCopy.copy(bytes.inputStream(), out, limit.toLong(), declared.toLong())
            }
            if (size <= limit && (declared == -1 || declared == size)) {
                assertEquals(size.toLong(), copy().bytes)
                assertArrayEquals(bytes, out.toByteArray())
            } else {
                assertThrows(IOException::class.java) { copy() }
                assertTrue(out.size() <= limit)
                assertTrue(declared < 0 || out.size() <= declared)
            }
        }
    }

    @Test fun fragmentDoesNotChangeTheRequestKeyOrItsLengthBudget() {
        val url = "https://sede.example/solicitud?expediente=niño"
        val evidence = DownloadRequestEvidence { 42 }
        evidence.record(url + "#" + "a".repeat(9_000), "POST")
        assertEquals(ObservedMethod.POST, evidence.methodOf(url))
        assertEquals(ObservedMethod.POST, evidence.methodOf(url + "#otro"))
        assertNull(evidence.methodOf("https://sede.example/" + "a".repeat(9_000)))
        assertNull(DownloadRequestEvidence.key("#solo"))
    }

    @Test fun eachMethodObservationUsesOneInstantForItsHistoryAndNewEntry() {
        var ticks = 0L
        val evidence = DownloadRequestEvidence { ++ticks }
        val url = "https://sede.example/cita"
        evidence.record(url, "GET")
        evidence.record(url, "POST")
        assertEquals(2L, ticks)
        assertEquals(ObservedMethod.POST, evidence.methodOf(url))
    }

    @Test fun distinctUnidentifiablePostActionsCannotMatchByAccident() {
        val invalid = listOf("", "#solo", "a".repeat(8193), "b".repeat(8194))
        for (first in invalid) for (second in invalid) {
            assertFalse(DownloadRequestEvidence.sameRequest(first, second))
        }
        val url = "https://sede.example/expediente?año=2026"
        assertTrue(DownloadRequestEvidence.sameRequest(url, "$url#solicitante"))
        assertFalse(DownloadRequestEvidence.sameRequest(url, "$url&otro=1"))
    }

    @Test fun legacyPageCharsetAndMultipartKeepTheFormContract() {
        val entries = listOf(FormEntry.Text("sede", "Peña & €"), FormEntry.Text("x", "✓"))
        requireNotNull(FormSubmission.encode(null, "ISO-8859-1", entries)).use {
            assertEquals("sede=Pe%F1a+%26+%80&x=%26%2310003%3B", it.body().toString(Charsets.US_ASCII))
        }
        requireNotNull(FormSubmission.encode("multipart/form-data", "UTF-8", entries)).use {
            val value = it.body().toString(Charsets.UTF_8)
            assertTrue(value.contains("name=\"sede\"\r\n\r\nPeña & €\r\n"))
            assertTrue(value.endsWith("--" + it.contentType.substringAfter("boundary=") + "--\r\n"))
        }
        val tooManyEscapes = "ñ".repeat(FormSubmission.MAX_BODY / 6 + 1)
        assertNull(FormSubmission.encode(null, null, listOf(FormEntry.Text("A", tooManyEscapes))))
    }

    @Test fun exactFormBodyLimitAndSpanishNamesSurviveRoundTrip() {
        val value = "a".repeat(FormSubmission.MAX_BODY - 2)
        val exact = requireNotNull(FormSubmission.encode(null, "UTF-8", listOf(FormEntry.Text("n", value))))
        exact.use { assertEquals(FormSubmission.MAX_BODY, it.size) }
        assertNull(FormSubmission.encode(null, "UTF-8", listOf(FormEntry.Text("n", value + "a"))))
        requireNotNull(FormSubmission.encode(null, null, emptyList())).use { assertEquals(0, it.size) }
        val random = Random(470_318)
        val alphabet = "ñÑçáéíóúü+ &="
        repeat(100) {
            val text = List(random.nextInt(48)) { alphabet[random.nextInt(alphabet.length)] }.joinToString("")
            val form = requireNotNull(FormSubmission.encode(null, "UTF-8", listOf(FormEntry.Text("año", text))))
            form.use {
                val body = it.body().toString(Charsets.US_ASCII)
                assertEquals("año", URLDecoder.decode(body.substringBefore('='), "UTF-8"))
                assertEquals(text, URLDecoder.decode(body.substringAfter('='), "UTF-8"))
            }
        }
    }
}
