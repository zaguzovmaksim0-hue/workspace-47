package dev.junta.firmamobile.browser.download

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadHardeningTest {
    @Test fun activeMimeTypesAreDowngradedInPlansAndPolicy() {
        val dangerous = listOf(
            "text/html",
            "TEXT/HTML; charset=utf-8",
            "application/xhtml+xml",
            "image/svg+xml",
            "text/javascript",
            "application/javascript",
            "application/x-javascript",
            "application/vnd.android.package-archive",
            "application/x-sh",
            "application/java-archive",
            "application/x-msdownload",
            "application/x-dosexec",
            "application/wasm",
            "application/vnd.example+html",
            "application/vnd.example+svg",
        )
        val dir = Files.createTempDirectory("mime-hardening-").toFile()
        try {
            for (mime in dangerous) {
                assertEquals(DownloadMimePolicy.FALLBACK, DownloadMimePolicy.safe(mime))
                val networkPlan = requireNotNull(
                    DocumentDownloadPlan.create(PAGE, TARGET, "receipt.bin", mime, 16, "Agent"),
                )
                assertEquals(DownloadMimePolicy.FALLBACK, networkPlan.mimeType)
                val file = StagedDocument.createFile(dir).apply { writeText("data") }
                val inlinePlan = requireNotNull(
                    DocumentDownloadPlan.inline(PAGE, StagedDocument(file, 4, "hash"), "receipt.bin", mime, "Agent"),
                )
                assertEquals(DownloadMimePolicy.FALLBACK, inlinePlan.mimeType)
                inlinePlan.discard()
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun safeSpanishEadminDocumentsPreserveFileNameAndMimeMatrix() {
        val matrix = listOf(
            Triple("justificante.pdf", "application/pdf", "application/pdf"),
            Triple("justificante.pdf", "application/pdf; charset=binary", "application/pdf"),
            Triple("declaracion.xml", "application/xml", "application/xml"),
            Triple("declaracion.xml", "text/xml", "text/xml"),
            Triple("firma.xsig", "application/xml", "application/xml"),
            Triple("firma.csig", "application/pkcs7-signature", "application/pkcs7-signature"),
            Triple("firma.p7s", "application/pkcs7-signature", "application/pkcs7-signature"),
            Triple("expediente.zip", "application/zip", "application/zip"),
            Triple("contenedor.asice", "application/vnd.etsi.asic-e+zip", "application/vnd.etsi.asic-e+zip"),
            Triple("datos.bin", "application/octet-stream", "application/octet-stream"),
            Triple("nota.txt", "text/plain", "text/plain"),
            Triple("anexo.png", "image/png", "image/png"),
            Triple("foto.jpeg", "image/jpeg", "image/jpeg"),
        )
        for ((name, rawMime, expectedMime) in matrix) {
            assertEquals(expectedMime, DownloadMimePolicy.safe(rawMime))
            val plan = requireNotNull(
                DocumentDownloadPlan.create(PAGE, TARGET, name, rawMime, 16, "Agent"),
            )
            assertEquals(name, plan.fileName)
            assertEquals(expectedMime, plan.mimeType)
        }
    }

    @Test fun dangerousWebAndPackageExtensionsAreNeutralizedWhileSafeDocsArePreserved() {
        val activeNames = listOf(
            "page.html", "page.htm", "form.xhtml", "form.xht", "inc.shtml", "arch.mhtml", "arch.mht",
            "vector.svg", "vector.svgz", "script.js", "module.mjs", "common.cjs",
            "app.apk", "bundle.xapk", "split.apks", "classes.dex", "lib.jar", "help.chm",
        )
        for (name in activeNames) {
            val safe = DownloadFileName.safe(name)
            assertTrue("Expected .bin suffix for $name, got $safe", safe.endsWith(".bin"))
            assertNotEquals(name, safe)
        }
        val safeNames = listOf(
            "justificante.pdf", "firma.xsig", "firma.csig", "firma.p7s",
            "declaracion.xml", "expediente.zip", "nota.txt", "anexo.png", "foto.jpeg",
        )
        for (name in safeNames) {
            assertEquals(name, DownloadFileName.safe(name))
        }
    }

    @Test fun downloadPageScriptRequiresPerWebViewTokenAndHardensFormCache() {
        val tokenA = DownloadPageScript.newToken()
        val tokenB = DownloadPageScript.newToken()
        assertEquals(48, tokenA.length)
        assertNotEquals(tokenA, tokenB)

        val script = DownloadPageScript.source(tokenA)
        assertTrue(script.contains("var TOKEN = '$tokenA';"))
        assertFalse(script.contains("__FIRMA_DOWNLOAD_TOKEN__"))
        assertTrue(script.contains("FORM_AGE = ${DownloadPageScript.FORM_AGE_MS}"))
        assertTrue(script.contains("type === 'password'"))
        assertTrue(script.contains("window.addEventListener('pagehide', clearLastForm, true)"))
        assertTrue(script.contains("window.addEventListener('unload', clearLastForm, true)"))
        assertFalse(script.contains("window.addEventListener('beforeunload'"))
        assertTrue(script.contains("Object.freeze(Object.assign(Object.create(null), {"))
        assertTrue(script.contains("form: function (token, url)"))
        assertTrue(script.contains("read: function (token, url, id)"))
        assertTrue(script.contains("poll: function (token, id, url)"))
        assertTrue(script.contains("chunk: function (token, id, offset, length)"))
        assertTrue(script.contains("done: function (token, id)"))

        val formCall = DownloadPageScript.formCall(tokenA, "https://sede.example/a?x=\"1\"\\2")
        assertTrue(formCall.contains("'$tokenA'"))
        assertTrue(formCall.contains("\\\"1\\\"\\\\2"))
        assertTrue(DownloadPageScript.readCall(tokenA, "blob:https://sede.example/1", "id-1").contains("'$tokenA'"))
        assertTrue(DownloadPageScript.pollCall(tokenA, "id-1", "blob:https://sede.example/1").contains("'$tokenA'"))
        assertTrue(DownloadPageScript.chunkCall(tokenA, "id-1", 0L, 128).contains("'$tokenA'"))
        assertTrue(DownloadPageScript.doneCall(tokenA, "id-1").contains("'$tokenA'"))

        for (bad in listOf("", "short", "G".repeat(48), "'; alert(1); //")) {
            assertThrows(IllegalArgumentException::class.java) { DownloadPageScript.source(bad) }
            assertThrows(IllegalArgumentException::class.java) { DownloadPageScript.formCall(bad, TARGET) }
        }
    }

    private companion object {
        const val PAGE = "https://sede.example/tramite"
        const val TARGET = "https://sede.example/justificante"
    }
}
