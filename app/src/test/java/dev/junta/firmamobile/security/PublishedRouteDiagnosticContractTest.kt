package dev.junta.firmamobile.security

import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PublishedRouteDiagnosticContractTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun persistentMetadataMustDescribeTheSamePublishedHostAndPath() {
        val file = folder.newFile()
        val sink = QaDiagnosticFileSink(file)
        val event = "event=NETWORK_REQUEST host=$HOST"
        val length = PUBLIC_PATH.length
        val fingerprint = MessageDigest.getInstance("SHA-256").digest(PUBLIC_PATH.encodeToByteArray())
            .take(4).joinToString("") { "%02x".format(Locale.ROOT, it) }
        val valid = "$event path_length=$length path_sha256_8=$fingerprint"
        sink.emit(valid)
        assertEquals(listOf(valid), file.readLines())

        sink.emit("$event path_length=${length + 1} path_sha256_8=$fingerprint")
        sink.emit(valid.replace(HOST, "external"))
        sink.emit("$event path_length=$length path_sha256_8=omitted")
        sink.emit("$event path_sha256_8=$fingerprint")
        sink.emit("$event path_length=$length")
        assertEquals(listOf(valid), file.readLines())
    }

    @Test
    fun seededPrivateAndEncodedSuffixesNeverGainPersistentRouteMetadata() {
        val random = Random(0x1D100)
        val file = folder.newFile()
        val disk = QaDiagnosticFileSink(file)
        val emitted = mutableListOf<String>()
        val clock = Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC)
        val logger = SanitizedLogger(clock, sink = SanitizedLogSink { emitted += it; disk.emit(it) })
        repeat(64) { index ->
            val suffix = random.nextInt(1000, 9999)
            val marker = "synthetic-$suffix"
            val url = when (index % 4) {
                0 -> "https://$HOST$PUBLIC_PATH?ticket=$marker"
                1 -> "https://$HOST$PUBLIC_PATH?ticket=%20$marker%0D%0A"
                2 -> "https://$HOST/receipt/$marker"
                else -> "https://$HOST$PUBLIC_PATH;id=$marker"
            }
            logger.recordNavigationEvent(DiagnosticEventCode.NETWORK_REQUEST, url, isMainFrame = true, method = "GET")
            val line = emitted.last()
            assertTrue(marker !in line)
            if (index % 4 >= 2) assertTrue(line.endsWith("path_length=0 path_sha256_8=omitted"))
            val length = random.nextInt(256, 65536)
            // A syntactically valid field alone does not prove it came from a published path.
            disk.emit("event=NETWORK_REQUEST host=external path_length=$length path_sha256_8=10203040")
        }
        assertEquals(emitted, file.readLines())
    }

    private companion object {
        const val HOST = "ws072.juntadeandalucia.es"
        const val PUBLIC_PATH = "/ofvirtual/auth/signInAutcertjs"
    }
}
