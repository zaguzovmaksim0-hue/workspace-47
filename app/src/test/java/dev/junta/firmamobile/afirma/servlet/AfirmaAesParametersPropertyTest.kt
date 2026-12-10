package dev.junta.firmamobile.afirma.servlet

import java.security.GeneralSecurityException
import java.util.Base64
import javax.crypto.BadPaddingException
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AfirmaAesParametersPropertyTest {
    @Test
    fun seededAesRoundTripAndDefensiveCopyInvariant() {
        val random = Random(13036)
        val keySizes = intArrayOf(16, 24, 32)
        repeat(180) { index ->
            val key = random.nextBytes(keySizes[index % keySizes.size])
            val iv = random.nextBytes(16)
            val keySnapshot = key.copyOf()
            val ivSnapshot = iv.copyOf()
            val payload = random.nextBytes(if (index == 0) 0 else random.nextInt(1, 513))
            AfirmaAesParameters(key, iv).use { params ->
                key.fill(0)
                iv.fill(0)
                val encoded = params.encode(payload)
                assertTrue(encoded.isNotEmpty())
                assertTrue(encoded.none { it.isWhitespace() || it == '+' || it == '/' })
                assertArrayEquals(payload, params.decode(encoded))
                AfirmaAesParameters(keySnapshot, ivSnapshot).use { peer ->
                    assertEquals(encoded, peer.encode(payload))
                    assertArrayEquals(payload, peer.decode(encoded))
                }
            }
        }
    }

    @Test
    fun keyAndIvLengthsEnforceStrictBoundaries() {
        val validIv = ByteArray(16) { it.toByte() }
        for (badKeySize in listOf(0, 8, 15, 17, 23, 25, 31, 33, 64)) {
            assertTrue(
                "Expected IllegalArgumentException for key size $badKeySize",
                runCatching { AfirmaAesParameters(ByteArray(badKeySize), validIv) }
                    .exceptionOrNull() is IllegalArgumentException,
            )
        }
        val validKey = ByteArray(16) { it.toByte() }
        for (badIvSize in listOf(0, 8, 12, 15, 17, 24, 32)) {
            assertTrue(
                "Expected IllegalArgumentException for IV size $badIvSize",
                runCatching { AfirmaAesParameters(validKey, ByteArray(badIvSize)) }
                    .exceptionOrNull() is IllegalArgumentException,
            )
        }
        for (validKeySize in listOf(16, 24, 32)) {
            AfirmaAesParameters(ByteArray(validKeySize), validIv).use { params ->
                assertArrayEquals(ByteArray(0), params.decode(params.encode(ByteArray(0))))
            }
        }
    }

    @Test
    fun closeLifecycleIsolatesCopiesAndRedactsToString() {
        val random = Random(13036 + 1)
        val original = AfirmaAesParameters(random.nextBytes(32), random.nextBytes(16))
        val clone = original.copy()
        val payload = "clave-afirma-payload".encodeToByteArray()
        val encoded = original.encode(payload)

        assertEquals("AfirmaAesParameters(redacted)", original.toString())
        assertEquals("AfirmaAesParameters(redacted)", clone.toString())

        original.close()
        original.close()
        assertTrue(runCatching { original.copy() }.exceptionOrNull() is IllegalStateException)
        assertTrue(runCatching { original.encode(payload) }.exceptionOrNull() is IllegalStateException)
        assertTrue(runCatching { original.decode(encoded) }.exceptionOrNull() is IllegalStateException)

        assertArrayEquals(payload, clone.decode(encoded))
        clone.close()
        assertTrue(runCatching { clone.decode(encoded) }.exceptionOrNull() is IllegalStateException)
    }

    @Test
    fun malformedAndWrongKeyCiphertextFailWithRedactedCarrierError() {
        val random = Random(13036 + 2)
        val key = random.nextBytes(16)
        val iv = random.nextBytes(16)
        val otherKey = key.copyOf().also { it[0] = (it[0].toInt() xor 0xFF).toByte() }
        val otherIv = iv.copyOf().also { it[0] = (it[0].toInt() xor 0xFF).toByte() }

        AfirmaAesParameters(key, iv).use { params ->
            val ciphertext = Base64.getUrlDecoder().decode(params.encode("documento".encodeToByteArray()))
            val badInputs = listOf(
                "",
                "not-base64!!!",
                Base64.getUrlEncoder().encodeToString(ByteArray(15)),
                Base64.getUrlEncoder().encodeToString(ByteArray(17)),
                Base64.getUrlEncoder().encodeToString(
                    ciphertext.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0x01).toByte() },
                ),
            )
            for (bad in badInputs) {
                val error = runCatching { params.decode(bad) }.exceptionOrNull()
                assertTrue(error is IllegalArgumentException)
                assertEquals("Invalid AutoFirma carrier", error?.message)
                assertNull(error?.cause)
            }
            val validEncoded = params.encode("documento".encodeToByteArray())
            AfirmaAesParameters(otherKey, iv).use { wrongKeyParams ->
                val error = runCatching { wrongKeyParams.decode(validEncoded) }.exceptionOrNull()
                assertTrue(error is IllegalArgumentException)
                assertEquals("Invalid AutoFirma carrier", error?.message)
                assertNull(error?.cause)
            }
            AfirmaAesParameters(key, otherIv).use { wrongIvParams ->
                val result = runCatching { wrongIvParams.decode(validEncoded) }
                assertTrue(result.isFailure || !result.getOrThrow().contentEquals("documento".encodeToByteArray()))
            }
        }
    }

    @Test
    fun decodeCarrierRedactsCryptoAndArgumentErrorsOnly() {
        assertEquals(42, decodeCarrier { 42 })

        val argErr = runCatching {
            decodeCarrier<Unit> { throw IllegalArgumentException("internal detail") }
        }.exceptionOrNull()
        assertTrue(argErr is IllegalArgumentException)
        assertEquals("Invalid AutoFirma carrier", argErr?.message)
        assertNull(argErr?.cause)

        val secErr = runCatching {
            decodeCarrier<Unit> { throw BadPaddingException("oracle detail") }
        }.exceptionOrNull()
        assertTrue(secErr is IllegalArgumentException)
        assertEquals("Invalid AutoFirma carrier", secErr?.message)
        assertNull(secErr?.cause)

        val genErr = runCatching {
            decodeCarrier<Unit> { throw GeneralSecurityException("provider detail") }
        }.exceptionOrNull()
        assertTrue(genErr is IllegalArgumentException)
        assertEquals("Invalid AutoFirma carrier", genErr?.message)
        assertNull(genErr?.cause)

        val stateErr = runCatching {
            decodeCarrier<Unit> { throw IllegalStateException("closed") }
        }.exceptionOrNull()
        assertTrue(stateErr is IllegalStateException)
        assertEquals("closed", stateErr?.message)
    }

    @Test
    fun seededCipherJsonRoundTripAndEscapes() {
        assertEquals(emptyMap<String, String>(), AfirmaCipherJson.parse(" \t\r\n{ \t\r\n} \t\r\n"))
        val random = Random(13036 + 3)
        val specialChars = listOf(
            'a', 'Z', '0', '"', '\\', '/', '\b', '\u000c', '\n', '\r', '\t', 'ñ', '€', 'á',
        )
        repeat(150) {
            val count = random.nextInt(1, 9)
            val expected = linkedMapOf<String, String>()
            for (i in 0 until count) {
                val key = "k${i}_${random.nextInt(10, 99)}"
                val len = random.nextInt(0, 24)
                val value = buildString(len) {
                    repeat(len) { append(specialChars[random.nextInt(specialChars.size)]) }
                }
                expected[key] = value
            }
            val json = expected.entries.joinToString(prefix = " { ", postfix = " } ", separator = " , ") { (k, v) ->
                "${encodeJsonString(k, random)} : ${encodeJsonString(v, random)}"
            }
            val parsed = AfirmaCipherJson.parse(json)
            assertEquals(expected, parsed)
            assertEquals(expected.keys.toList(), parsed.keys.toList())
        }
    }

    @Test
    fun cipherJsonRejectsLimitsDuplicatesSurrogatesAndMalformedSyntax() {
        val nineFields = (1..9).joinToString(prefix = "{", postfix = "}") { "\"k$it\":\"v\"" }
        val overMaxLength = "{\"a\":\"${"x".repeat(4092)}\"}"
        val malformed = listOf(
            "",
            "[]",
            "{\"a\":\"1\",}",
            "{\"a\":\"1\"} trailing",
            "{\"a\":1}",
            "{\"a\":true}",
            "{\"a\":null}",
            "{\"a\":{}}",
            "{\"a\":\"1\",\"a\":\"2\"}",
            "{\"key\":\"1\",\"KEY\":\"2\"}",
            nineFields,
            overMaxLength,
            "{\"a\":\"line\nbreak\"}",
            "{\"a\":\"ctrl\u0000char\"}",
            "{\"a\":\"\\x\"}",
            "{\"a\":\"\\u123\"}",
            "{\"a\":\"\\u123G\"}",
            "{\"a\":\"\\uD800\"}",
            "{\"a\":\"\\uDBFF\"}",
            "{\"a\":\"\\uDC00\"}",
            "{\"a\":\"\\uDFFF\"}",
            "{\"a\":\"unterminated",
        )
        for (candidate in malformed) {
            assertFalse(
                "Expected rejection for: $candidate",
                runCatching { AfirmaCipherJson.parse(candidate) }.isSuccess,
            )
        }
        assertEquals(mapOf("ok" to "\u0041\u00F1"), AfirmaCipherJson.parse("{\"ok\":\"\\u0041\\u00f1\"}"))
    }

    private fun encodeJsonString(value: String, random: Random): String = buildString {
        append('"')
        for (ch in value) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '/' -> append(if (random.nextBoolean()) "\\/" else "/")
                '\b' -> append("\\b")
                '\u000c' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code > 0x7F && random.nextBoolean()) {
                    append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    append(ch)
                }
            }
        }
        append('"')
    }
}
