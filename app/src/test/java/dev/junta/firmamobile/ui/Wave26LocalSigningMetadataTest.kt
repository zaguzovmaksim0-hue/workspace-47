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
