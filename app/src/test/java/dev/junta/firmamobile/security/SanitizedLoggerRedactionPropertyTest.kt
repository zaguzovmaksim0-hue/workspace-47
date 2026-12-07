package dev.junta.firmamobile.security

import dev.junta.firmamobile.afirma.AfirmaOperation
import dev.junta.firmamobile.afirma.AfirmaParameter
import dev.junta.firmamobile.afirma.AfirmaRequest
import dev.junta.firmamobile.network.TrustedOrigin
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SanitizedLoggerRedactionPropertyTest {
    @get:Rule val folder = TemporaryFolder()
    private val clock = Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC)

    @Test
    fun seededUntrustedValuesCannotBecomeDiagnosticVocabularyOrHostLabels() {
        val random = Random(0x5EED47)
        val file = folder.newFile()
        val exported = mutableListOf<String>()
        val disk = QaDiagnosticFileSink(file)
        val logger = SanitizedLogger(clock, sink = SanitizedLogSink { exported.add(it); disk.emit(it) })
        repeat(64) {
            val word = (1..16).map { ('a'..'z').random(random) }.joinToString("")
            val digits = random.nextInt(10_000_000, 99_999_999).toString()
            val token = Base64.getEncoder().encodeToString(word.toByteArray())
            val secrets = listOf(word, "${digits}Z", "X${digits.drop(1)}L", token, "Bearer $word",
                "-----BEGIN CERTIFICATE-----$token", "jsessionid=$word", "SAMLResponse=$word")
            for (secret in secrets) {
                logger.recordMiniAppletObservation(secret, "$word.portal.es", secret, secret, listOf(4), secret, secret)
                logger.recordMiniAppletBridge(secret, "$word.portal.es", secret, secret, secret)
                logger.recordPortalCallback("vea-auth-return-shape-$word", "$word.portal.es")
                logger.recordNavigationEvent(DiagnosticEventCode.PAGE_STARTED,
                    "https://$word.portal.es/sign?ticket=$word#sensitive", secret, true, secret)
                logger.recordAfirmaRequest(fakeRequest(word, secret))
            }
            val combined = (exported + logger.snapshot()).joinToString("\n") + file.readText()
            secrets.forEach { assertFalse("Unexpected input in diagnostics", combined.contains(it, ignoreCase = true)) }
            exported.clear()
            logger.clear()
        }
    }

    @Test
    fun validEventPrefixCannotAuthorizeAdditionalFieldsOrLineBreaksAtDiskBoundary() {
        val file = folder.newFile()
        val disk = QaDiagnosticFileSink(file)
        val prefix = "timestamp=2030-01-01T00:00:00Z event=PAGE_STARTED"
        disk.emit("$prefix host=ws072.juntadeandalucia.es")
        val expected = file.readText()
        assertTrue(expected.endsWith("host=ws072.juntadeandalucia.es\n"))
        val fields = listOf("dat", "cert", "key", "fileid", "stservlet", "password",
            "jsessionid", "ticket", "SAMLResponse", "SAMLRequest", "Authorization", "unrecognized")
        fields.forEach { disk.emit("$prefix $it=synthetic-secret") }
        listOf("\r", "\n", "\u0085", "\u2028", "\u2029").forEach { disk.emit(prefix + it + "event=PAGE_FINISHED") }
        disk.emit("$prefix host=synthetic-secret.portal.es")
        disk.emit("$prefix stage=syntheticSecret")
        disk.emit("$prefix event=PAGE_FINISHED")
        assertEquals(expected, file.readText())
    }

    @Test
    fun boundedRotationDropsPartialAndUntrustedLinesAndRecoversAfterIoFailure() {
        val parent = folder.newFile()
        val file = File(parent, "qa.log")
        val sink = QaDiagnosticFileSink(file, maxBytes = 256)
        val good = "event=PAGE_FINISHED host=ws072.juntadeandalucia.es"
        sink.emit(good)
        sink.clear()
        assertTrue(parent.delete() && parent.mkdir())
        file.writeText("stale-session\n")
        sink.emit(good)
        assertEquals("$good\n", file.readText())
        file.writeText("x".repeat(8192) + "\nevent=PAGE_STARTED password=synthetic-secret\n" + good.take(10))
        sink.emit(good)
        assertEquals("$good\n", file.readText())
    }

    @Test
    fun seededQueueStaysBoundedWhileWriterIsNotRunning() {
        val random = Random(0xB047)
        repeat(24) {
            val queue = mutableListOf<Runnable>()
            val actual = mutableListOf<String>()
            val capacity = random.nextInt(1, 24)
            val sink = AsyncSanitizedLogSink(SanitizedLogSink(actual::add), { queue.add(it) }, capacity)
            val expected = List(capacity + random.nextInt(50)) { index -> "record-$index" }
            expected.forEach(sink::emit)
            assertTrue(actual.isEmpty())
            queue.single().run()
            assertEquals(expected.takeLast(capacity), actual)
        }
        assertTrue(runCatching { AsyncSanitizedLogSink(SanitizedLogSink {}, capacity = Int.MAX_VALUE) }.isFailure)
    }

    private fun fakeRequest(key: String, data: String): AfirmaRequest {
        val parameter = listOf(AfirmaParameter(data, data))
        return AfirmaRequest("afirma://sign", TrustedOrigin("https", "$key.portal.es", 443),
            AfirmaOperation.SIGN, (listOf(key, "algorithm", "format", "dat", "key", "cert", "fileid", "stservlet"))
                .associateWith { parameter })
    }
}
