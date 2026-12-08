package dev.junta.firmamobile.security

import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NavigationDiagnosticPrivacyTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun onlyAStaticPortalPathGetsAFingerprint() {
        val records = collect(
            listOf(
                PORTAL + PUBLIC_PATH + "?ticket=fictional-one",
                PORTAL + PUBLIC_PATH + "#fictional-two",
                PORTAL + PUBLIC_PATH + ";jsessionid=fictional-session",
                PORTAL + "/document/fictional-holder",
                "https://uncatalogued.example" + PUBLIC_PATH,
            ),
        )
        assertEquals(records[0], records[1])
        assertTrue(records[0].contains("path_length=31 "))
        assertTrue(Regex("path_sha256_8=[0-9a-f]{8}$").containsMatchIn(records[0]))
        assertTrue(records.drop(2).all { it.endsWith(OMITTED) })
        assertFalse(records.joinToString().contains("fictional"))
    }

    @Test
    fun seededIdentifiersAndEncodedMatrixValuesHaveNoPathMetadataInAnySink() {
        val random = Random(0x8024)
        val paths = List(48) {
            val marker = "fictional" + random.nextInt(1_000_000, 9_999_999)
            when (random.nextInt(4)) {
                0 -> PORTAL + PUBLIC_PATH + "%3Bticket=" + marker
                1 -> PORTAL + PUBLIC_PATH + "%3bjsessionid=" + marker
                2 -> PORTAL + "/certificate/CN=" + marker
                else -> "https://uncatalogued.example/" + marker + "?ticket=" + marker
            }
        }
        val records = collect(paths)
        assertTrue(records.all { it.endsWith(OMITTED) && "fictional" !in it })
    }

    private fun collect(urls: List<String>): List<String> {
        val file = folder.newFile()
        val disk = QaDiagnosticFileSink(file)
        val exported = mutableListOf<String>()
        val clock = Clock.fixed(Instant.parse("2030-01-01T00:00:00Z"), ZoneOffset.UTC)
        val logger = SanitizedLogger(clock, sink = SanitizedLogSink { exported.add(it); disk.emit(it) })
        urls.forEach {
            logger.recordNavigationEvent(DiagnosticEventCode.PAGE_STARTED, it, isMainFrame = true, method = "GET")
        }
        assertEquals(urls.size, exported.size)
        assertEquals(exported, logger.snapshot())
        assertEquals(exported, file.readLines())
        return exported
    }

    private companion object {
        const val PORTAL = "https://ws072.juntadeandalucia.es"
        const val PUBLIC_PATH = "/ofvirtual/auth/signInAutcertjs"
        const val OMITTED = "path_length=0 path_sha256_8=omitted"
    }
}
