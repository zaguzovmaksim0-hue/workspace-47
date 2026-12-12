package dev.junta.firmamobile.ui

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.OperationCanceledException
import android.provider.OpenableColumns
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.certificate.CertificateSession
import dev.junta.firmamobile.signing.LocalFileSigningController
import dev.junta.firmamobile.signing.LocalFileSigningState
import dev.junta.firmamobile.signing.LocalSigningFailure
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowContentResolver
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
class Wave26LocalSigningMetadataTest {
    @Test
    fun seededMetadataContract() {
        val random = Random(2602)
        val fixture = Fixture()
        val names = listOf(
            null to FALLBACK,
            "" to FALLBACK,
            " \u0000\u202e " to FALLBACK,
            "  café/署名\\.pdf  " to "café_署名_.pdf",
            "📝.pdf" to "📝.pdf",
            "a".repeat(180) to "a".repeat(160),
        )
        val sizes = listOf<Pair<Any?, Long?>>(
            null to null,
            -1L to null,
            Long.MIN_VALUE to null,
            0L to 0L,
            Long.MAX_VALUE to Long.MAX_VALUE,
            "not-a-number" to null,
            "42" to null,
            1.5 to null,
            byteArrayOf(1) to null,
        )
        repeat(260) { iteration ->
            val (rawName, expectedName) = names[iteration % names.size]
            val (rawSize, expectedSize) = sizes[(iteration / names.size) % sizes.size]
            val columns = listOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
                .filter { random.nextInt(4) != 0 }.shuffled(random)
            val rejection = when (iteration % 5) {
                0 -> IllegalArgumentException("unsupported projection")
                1 -> UnsupportedOperationException("unsupported projection")
                else -> null
            }
            val provider = fixture.provider
            provider.reset(columns, rawName, rawSize, rejection)
            val actual = fixture.read()
            assertEquals(if (OpenableColumns.DISPLAY_NAME in columns) expectedName else FALLBACK, actual.name)
            assertEquals(if (rejection == null && OpenableColumns.SIZE in columns) expectedSize else null, actual.size)
            assertEquals(listOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), provider.projections.first())
            assertEquals(if (rejection == null) 1 else 2, provider.projections.size)
            if (rejection != null) assertEquals(listOf(OpenableColumns.DISPLAY_NAME), provider.projections.last())
            assertEquals(1, provider.closedCursors)
            assertEquals(0, provider.streamOpens)
        }
    }

    @Test
    fun filenamePreservesCompleteCodePointsAtBothLimits() {
        val fixture = Fixture()
        val cases = listOf(
            "a".repeat(159) + "😀tail" to "a".repeat(159),
            "a".repeat(158) + "😀tail" to "a".repeat(158) + "😀",
            "漢".repeat(83) + "😀tail" to "漢".repeat(83),
            "漢".repeat(82) + "😀tail" to "漢".repeat(82) + "😀",
            "漢".repeat(200) to "漢".repeat(83),
            "a".repeat(159) + ".tail" to "a".repeat(159),
            "a".repeat(159) + " tail" to "a".repeat(159),
            "  informe.final.pdf  " to "informe.final.pdf",
            "café_署名😀.pdf" to "café_署名😀.pdf",
            "a/b\\c\u0000\u007f\u202ed.pdf" to "a_b_cd.pdf",
            "\uD800x\uDC00.pdf" to "x.pdf",
            "a\uDB40\uDC01b.pdf" to "ab.pdf",
            " \t\u0000\u202e " to FALLBACK,
            " ... " to FALLBACK,
            "" to FALLBACK,
        )
        cases.forEach { (raw, expected) ->
            val actual = fixture.readName(raw)
            assertEquals(expected, actual)
            assertPortableSignatureName(actual)
        }
    }

    @Test
    fun longProviderLabelsRetainDistinctDocumentTailsBeforeAndAfterSaving() {
        val fixture = Fixture()
        val prefix = "Justificante ".repeat(30)
        val first = fixture.readName(prefix + "2026-01.PDF")
        val second = fixture.readName(prefix + "2026-02.PDF")
        assertTrue(first != second)
        assertTrue(first.endsWith("2026-01.PDF"))
        assertTrue(second.endsWith("2026-02.PDF"))
        assertTrue('…' in first)
        assertEquals("$first.csig", fixture.readDestinationName("$first.csig"))
        val finalName = "申請".repeat(90) + "recibo-12.csig"
        val displayed = fixture.readDestinationName(finalName)
        assertTrue(displayed.endsWith("recibo-12.csig"))
        assertEquals(displayed, fixture.readDestinationName(null, finalName))
        assertPortableName(displayed, 165, 255)
        assertEquals("Acta enero final.pdf", fixture.readName("Acta\u2028enero\u2029final.pdf"))
    }

    @Test
    fun seededDocumentSuffixesSurviveBothBudgetsWithoutInventingAnExtension() {
        val fixture = Fixture()
        val random = Random(470255)
        val fragments = listOf("Trámite", "esmena", "申請", "📑", "abç", "ziurtagiria", "xestión")
        repeat(128) { index ->
            val suffix = "-$index." + listOf("PDF", "pdf", "xml", "xsig", "csig", "p7m", "p7s").random(random)
            val raw = fragments.random(random).repeat(random.nextInt(180, 241)) + suffix
            val visible = fixture.readName(raw)
            assertTrue(visible.endsWith(suffix))
            assertTrue('…' in visible)
            assertEquals(visible, fixture.readName(visible))
            assertPortableSignatureName(visible)
            assertEquals("$visible.csig", fixture.readDestinationName("$visible.csig"))
        }
        assertEquals("informe", fixture.readName("informe"))
        assertEquals("a".repeat(159), fixture.readName("a".repeat(159) + ".tail"))
    }

    @Test
    fun invisibleProviderPaddingDoesNotConsumeTheReceiptNumber() {
        val fixture = Fixture()
        val random = Random(432110)
        val start = "Recibo ".repeat(48)
        repeat(64) { index ->
            val padding = listOf("\u200B", "\u2060", "\u200E", "\u0000", "\uDB40\uDC01")
                .random(random).repeat(random.nextInt(26, 81))
            val name = "$start📄-$index"
            val display = fixture.readName("$name$padding.pdf")
            assertEquals(fixture.readName("$name.pdf"), display)
            assertEquals(fixture.readDestinationName("$name.csig"), fixture.readDestinationName("$name$padding.csig"))
            assertTrue(display.endsWith("📄-$index.pdf"))
            assertPortableSignatureName(display)
        }
    }

    @Test
    fun paddingDoesNotHideTheExtensionOrShortenAnOtherwiseExactFit() {
        val fixture = Fixture()
        val full = "a".repeat(156) + ".pdf"
        val multibyte = "漢".repeat(82) + ".pdf"
        for (name in listOf(full, multibyte)) {
            assertEquals(name, fixture.readName(" ".repeat(16) + name + "  "))
            assertEquals(name, fixture.readName(name + " ".repeat(90)))
            assertEquals("$name.csig", fixture.readDestinationName("$name.csig" + " ".repeat(90)))
        }
        for (suffix in listOf(".pdf", ".docx", ".odt", ".xlsx", ".csv", ".txt", ".png", ".jpg")) {
            val raw = "Informe_".repeat(60) + "2026-12-10" + suffix + " ".repeat(80)
            val name = fixture.readName(raw)
            assertTrue(name.endsWith("2026-12-10$suffix"))
            assertPortableSignatureName(name)
        }
    }

    @Test
    fun destinationPreservesCompleteSignatureSuffixAtBothLimits() {
        val fixture = Fixture()
        val names = listOf(
            "漢".repeat(83) + ".csig" to 254,
            "漢".repeat(83) + "a.csig" to 255,
            "a".repeat(160) + ".csig" to 165,
            ".hidden.csig" to 12,
            "document.csig.csig" to 18,
        )
        names.forEach { (name, expectedBytes) ->
            val actual = fixture.readDestinationName(name)
            assertEquals(name, actual)
            assertTrue(actual.endsWith(".csig"))
            assertEquals(expectedBytes, actual.toByteArray(Charsets.UTF_8).size)
            assertEquals(name, fixture.readDestinationName(null, name))
        }
        val source = fixture.readName("document.csig")
        assertEquals("document.csig", source)
        assertEquals("document.csig.csig", fixture.readDestinationName("$source.csig"))
    }

    @Test
    fun destinationSanitizesAndBoundsProviderNameAndFallbackIdentically() {
        val fixture = Fixture()
        val cases = listOf(
            "a".repeat(165) + "tail" to "a".repeat(165),
            "漢".repeat(85) + "tail" to "漢".repeat(85),
            "a".repeat(164) + "😀" to "a".repeat(164),
            "漢".repeat(84) + "😀" to "漢".repeat(84),
            "  .hidden/署名\\.csig  " to ".hidden_署名_.csig",
            ".".repeat(165) + "tail" to FALLBACK,
            " ".repeat(165) + "tail" to FALLBACK,
            " ... " to FALLBACK,
            "" to FALLBACK,
        )
        cases.forEach { (raw, expected) ->
            assertEquals(expected, fixture.readDestinationName(raw))
            assertEquals(expected, fixture.readDestinationName(null, raw))
        }
        assertEquals(FALLBACK, fixture.readName(".".repeat(160) + "tail"))
        assertEquals(FALLBACK, fixture.readName(" ".repeat(160) + "tail"))
        assertEquals(".hidden", fixture.readName(".hidden"))
    }

    @Test
    fun unsafeFallbackIsAlsoBoundedAndNonBlank() {
        val fixture = Fixture()
        val fallback = "漢".repeat(200) + "/\uD800"
        assertEquals("漢".repeat(83), fixture.readName("", fallback))
        assertEquals(FALLBACK, fixture.readName("", " .\u0000 "))
        assertPortableSignatureName(fixture.readName("", fallback))
    }

    @Test
    fun multilingualNamesRespectUtf8Budget() {
        val fixture = Fixture()
        val names = listOf(
            "información española y pingüino ",
            "col·lecció d’arxius i qüestió ",
            "agiriaren izena euskara ñ ",
            "documentación galega e mañá ",
            "a\u0301e\u0308n\u0303",
        )
        names.forEach { sample ->
            val raw = sample.repeat(150)
            val actual = fixture.readName(raw)
            assertTrue(raw.startsWith(actual))
            assertTrue(actual.length < raw.length)
            assertPortableSignatureName(actual)
        }
    }

    @Test
    fun seededUnicodeFilenameContract() {
        val fixture = Fixture()
        val random = Random(3201)
        val tokens = listOf(
            "a", "Z", "9", ".", " ", "ñ", "é", "ü", "\u0301", "\u0327", "漢", "署",
            "😀", "𐐷", "\u2028", "\u2029", "\u0000", "\u001f", "\u007f", "\u0085", "\u202e",
            "\uD800", "\uDC00", "\uDB40\uDC01", "/", "\\",
        )
        repeat(600) { iteration ->
            val count = when (iteration % 6) {
                0 -> 0
                1 -> random.nextInt(1, 25)
                2 -> random.nextInt(150, 170)
                3 -> random.nextInt(240, 270)
                4 -> random.nextInt(500, 2000)
                else -> random.nextInt(1, 500)
            }
            val raw = buildString {
                repeat(count) { append(tokens.random(random)) }
            }
            val stem = fixture.readName(raw)
            assertPortableSignatureName(stem)
            val saved = fixture.readDestinationName("$stem.csig")
            assertEquals("$stem.csig", saved)
            assertTrue(saved.endsWith(".csig"))
            assertPortableName(saved, 165, 255)

            val destination = fixture.readDestinationName(raw)
            assertPortableName(destination, 165, 255)
            assertEquals(destination, fixture.readDestinationName(null, raw))
        }
    }

    private fun assertPortableSignatureName(stem: String) {
        assertPortableName(stem, 160, 250)
        assertPortableName("$stem.csig", 165, 255)
    }

    private fun assertPortableName(name: String, maxChars: Int, maxBytes: Int) {
        assertTrue(name.isNotBlank())
        assertTrue(!name.first().isWhitespace())
        assertTrue(!name.endsWith('.') && !name.last().isWhitespace())
        assertTrue(name.length <= maxChars)
        assertTrue(Charsets.UTF_8.newEncoder().canEncode(name))
        assertTrue(name.toByteArray(Charsets.UTF_8).size <= maxBytes)
        assertTrue('/' !in name && '\\' !in name)
        assertTrue(name.codePoints().noneMatch {
            Character.isISOControl(it) || Character.getType(it) in setOf(
                Character.FORMAT.toInt(), Character.LINE_SEPARATOR.toInt(), Character.PARAGRAPH_SEPARATOR.toInt(),
            )
        })
    }

    @Test
    fun permissionDenialIsNotRetriedOrSwallowed() {
        val fixture = Fixture()
        val denied = SecurityException("denied")
        fixture.provider.queryFailure = denied
        assertSame(denied, assertThrows(SecurityException::class.java) { fixture.read() })
        assertEquals(1, fixture.provider.projections.size)
        assertEquals(0, fixture.provider.streamOpens)
    }

    @Test
    fun cancellationIsNotRetriedOrSwallowed() {
        val fixture = Fixture()
        val cancelled = CancellationException("cancelled")
        fixture.provider.queryFailure = cancelled
        assertSame(cancelled, assertThrows(CancellationException::class.java) { fixture.read() })
        assertEquals(1, fixture.provider.projections.size)
        assertEquals(0, fixture.provider.streamOpens)
    }

    @Test
    fun platformCancellationClosesCursor() {
        val fixture = Fixture()
        val cancelled = OperationCanceledException()
        fixture.provider.cursorFailure = cancelled
        assertSame(cancelled, assertThrows(OperationCanceledException::class.java) { fixture.read() })
        assertEquals(1, fixture.provider.projections.size)
        assertEquals(1, fixture.provider.closedCursors)
        assertEquals(0, fixture.provider.streamOpens)
    }

    @Test
    fun deferredProjectionFailureClosesBothCursorsAndRetriesOnce() {
        val fixture = Fixture()
        fixture.provider.cursorFailure = IllegalArgumentException("unsupported deferred projection")
        assertEquals(LocalSigningMetadata("document.pdf", null), fixture.read())
        assertEquals(2, fixture.provider.projections.size)
        assertEquals(2, fixture.provider.closedCursors)
        assertEquals(0, fixture.provider.streamOpens)
    }

    @Test
    fun fallbackPermissionDenialPropagatesWithoutThirdQuery() {
        val fixture = Fixture()
        val denied = SecurityException("denied")
        fixture.provider.rejection = UnsupportedOperationException("unsupported projection")
        fixture.provider.queryFailure = denied
        assertSame(denied, assertThrows(SecurityException::class.java) { fixture.read() })
        assertEquals(2, fixture.provider.projections.size)
        assertEquals(0, fixture.provider.streamOpens)
    }

    @Test
    fun emptyAndNullCursorsAreUnknownWithoutRetry() {
        val fixture = Fixture()
        fixture.provider.empty = true
        assertEquals(LocalSigningMetadata(FALLBACK, null), fixture.read())
        assertEquals(1, fixture.provider.closedCursors)
        fixture.provider.nullCursor = true
        assertEquals(LocalSigningMetadata(FALLBACK, null), fixture.read())
        assertEquals(2, fixture.provider.projections.size)
        assertEquals(1, fixture.provider.closedCursors)
        assertEquals(0, fixture.provider.streamOpens)
    }

    @Test
    fun metadataPermissionRevocationFailsSelectionWithoutOpeningStream() {
        val fixture = Fixture()
        fixture.provider.queryFailure = SecurityException("revoked")
        LocalFileSigningController(CertificateSession()).use { controller ->
            fixture.load(controller, controller.begin())
            assertEquals(LocalFileSigningState.Failed(LocalSigningFailure.ReadFailed), controller.state.value)
            assertEquals(1, fixture.provider.projections.size)
            assertEquals(0, fixture.provider.streamOpens)
        }
    }

    @Test
    fun metadataPlatformCancellationFailsSelectionAndClosesCursorWithoutOpeningStream() {
        val fixture = Fixture()
        fixture.provider.cursorFailure = OperationCanceledException()
        LocalFileSigningController(CertificateSession()).use { controller ->
            fixture.load(controller, controller.begin())
            assertEquals(LocalFileSigningState.Failed(LocalSigningFailure.ReadFailed), controller.state.value)
            assertEquals(1, fixture.provider.projections.size)
            assertEquals(1, fixture.provider.closedCursors)
            assertEquals(0, fixture.provider.streamOpens)
        }
    }

    @Test
    fun metadataCoroutineCancellationPropagatesAtLoadBoundary() {
        val fixture = Fixture()
        val cancelled = CancellationException("cancelled")
        fixture.provider.queryFailure = cancelled
        LocalFileSigningController(CertificateSession()).use { controller ->
            val token = controller.begin()
            assertSame(cancelled, assertThrows(CancellationException::class.java) {
                fixture.load(controller, token)
            })
            assertEquals(1, fixture.provider.projections.size)
            assertEquals(0, fixture.provider.streamOpens)
        }
    }

    @Test
    fun staleMetadataFailureDoesNotFailNewSelection() {
        val fixture = Fixture()
        fixture.provider.queryFailure = SecurityException("revoked")
        LocalFileSigningController(CertificateSession()).use { controller ->
            val stale = controller.begin()
            val current = controller.begin()
            fixture.load(controller, stale)
            assertSame(LocalFileSigningState.Loading, controller.state.value)
            fixture.load(controller, current)
            assertEquals(LocalFileSigningState.Failed(LocalSigningFailure.ReadFailed), controller.state.value)
            assertEquals(2, fixture.provider.projections.size)
            assertEquals(0, fixture.provider.streamOpens)
        }
    }

    private class Fixture {
        private val context = ApplicationProvider.getApplicationContext<Context>()
        val provider = MetadataProvider()

        init {
            provider.attachInfo(context, ProviderInfo().apply { authority = AUTHORITY })
            ShadowContentResolver.registerProviderInternal(AUTHORITY, provider)
        }

        private val uri = Uri.parse("content://$AUTHORITY/document/test")

        fun read() = localSigningMetadata(context, uri, FALLBACK)

        fun readName(raw: String, fallback: String = FALLBACK): String {
            provider.reset(listOf(OpenableColumns.DISPLAY_NAME), raw, null, null)
            return localSigningMetadata(context, uri, fallback).name
        }

        fun readDestinationName(raw: String?, fallback: String = FALLBACK): String {
            provider.reset(listOf(OpenableColumns.DISPLAY_NAME), raw, null, null)
            return localSigningName(context, uri, fallback)
        }

        fun load(controller: LocalFileSigningController, token: Long) =
            loadLocalSigningFile(controller, token, context, uri, FALLBACK)
    }

    private class MetadataProvider : ContentProvider() {
        val projections = mutableListOf<List<String>>()
        var closedCursors = 0
        var streamOpens = 0
        var rejection: RuntimeException? = null
        var queryFailure: RuntimeException? = null
        var cursorFailure: RuntimeException? = null
        var empty = false
        var nullCursor = false
        private var columns = listOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        private var name: String? = "document.pdf"
        private var size: Any? = 123L

        fun reset(columns: List<String>, name: String?, size: Any?, rejection: RuntimeException?) {
            projections.clear()
            closedCursors = 0
            streamOpens = 0
            this.columns = columns
            this.name = name
            this.size = size
            this.rejection = rejection
        }

        override fun onCreate() = true
        override fun getType(uri: Uri) = "application/octet-stream"

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? {
            val requested = checkNotNull(projection).toList()
            projections.add(requested)
            if (requested.size > 1) rejection?.let { throw it }
            queryFailure?.let { throw it }
            if (nullCursor) return null
            val returned = columns.filter { it in requested }
            return object : MatrixCursor(returned.toTypedArray()) {
                override fun getType(column: Int): Int {
                    cursorFailure?.let { throw it }
                    return super.getType(column)
                }

                override fun close() {
                    closedCursors++
                    super.close()
                }
            }.apply {
                if (!empty) {
                    addRow(returned.map { if (it == OpenableColumns.DISPLAY_NAME) name else size }.toTypedArray())
                }
            }
        }

        override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor {
            streamOpens++
            error("Metadata must not open document bytes")
        }

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }

    private companion object {
        const val AUTHORITY = "wave26-signing-metadata"
        const val FALLBACK = "unnamed"
    }
}
