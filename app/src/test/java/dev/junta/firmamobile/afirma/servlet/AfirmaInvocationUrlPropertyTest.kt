package dev.junta.firmamobile.afirma.servlet

import java.net.URLEncoder
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AfirmaInvocationUrlPropertyTest {
    private val source = "https://sede.example/form"
    private val query = listOf(
        "id=Session123", "key=12345678", "format=CAdES", "algorithm=SHA256withRSA",
        "dat=cGF5bG9hZA%3D%3D", "stservlet=https%3A%2F%2Fstorage.example%2Fstore",
    )

    @Test
    fun authorityAndPathMutationsCannotBecomeSigningInvocations() {
        val random = Random(0x47_C0DE)
        val invalid = listOf(
            "afirma://user@sign", "afirma://sign:443", "afirma://sign:", "afirma://sign/%2f",
            "afirma://sign/%5C", "afirma://sign/../", "afirma://sign//", "afirma://sign/\n",
            "https://sign", "afirma://s%69gn",
        )
        repeat(24) {
            for (prefix in invalid.shuffled(random)) {
                val raw = prefix + "?" + query.shuffled(random).joinToString("&")
                assertTrue(prefix, AfirmaServletInvocationParser.parse(raw, source) is AfirmaServletParseResult.Invalid)
            }
        }
    }

    @Test
    fun decodedDuplicateKeysAndControlsFailClosed() {
        val random = Random(0x47_C0DF)
        repeat(48) {
            val name = query.random(random).substringBefore('=')
            val index = random.nextInt(name.length)
            val encoded = name.substring(0, index) + "%%%02X".format(name[index].code) + name.substring(index + 1)
            val raw = "afirma://sign?" + (query + "$encoded=other").shuffled(random).joinToString("&")
            assertTrue(name, AfirmaServletInvocationParser.parse(raw, source) is AfirmaServletParseResult.Invalid)
            val control = "%%%02X".format(random.nextInt(32))
            val corrupted = query.map { if (it.startsWith("id=")) it + control else it }
            val bad = "afirma://sign?" + corrupted.shuffled(random).joinToString("&")
            assertTrue(AfirmaServletInvocationParser.parse(bad, source) is AfirmaServletParseResult.Invalid)
        }
    }

    @Test
    fun sourceOriginCanonicalizesCaseAndRetainsNonDefaultPorts() {
        val random = Random(0x47_C0E0)
        repeat(48) {
            val port = listOf("", ":443", ":8443", ":4443").random(random)
            val scheme = listOf("afirma", "AFIRMA", "AfIrMa").random(random)
            val page = "HtTpS://SEDE.Example$port/path/../form?token=private#section"
            val raw = "$scheme://SIGN?" + query.shuffled(random).joinToString("&")
            val result = AfirmaServletInvocationParser.parse(raw, page)
            assertTrue(result is AfirmaServletParseResult.Accepted)
            (result as AfirmaServletParseResult.Accepted).invocation.use {
                val expectedPort = if (port == ":443") "" else port
                assertEquals("https://sede.example$expectedPort", it.sourceOrigin)
                assertEquals("https://storage.example/store", it.storageUrl.toString())
            }
        }
    }

    @Test
    fun unsafeSourceAndStorageAuthoritiesAreRejected() {
        val endpoints = listOf(
            "http://storage.example/", "https://user@storage.example/", "https://127.0.0.1/",
            "https://storage.example:0/", "https://storage.example:65536/", "https://%73torage.example/",
            "https://störage.example/", "https://storage.example.local/",
        )
        for (endpoint in endpoints) {
            val raw = "afirma://sign?" + query.joinToString("&")
            assertTrue(endpoint, AfirmaServletInvocationParser.parse(raw, endpoint) is AfirmaServletParseResult.Invalid)
            val encoded = URLEncoder.encode(endpoint, "UTF-8")
            val changed = query.map { if (it.startsWith("stservlet=")) "stservlet=$encoded" else it }
            val storage = "afirma://sign?" + changed.joinToString("&")
            val result = AfirmaServletInvocationParser.parse(storage, source)
            assertTrue(endpoint, result is AfirmaServletParseResult.Invalid)
        }
    }
}
