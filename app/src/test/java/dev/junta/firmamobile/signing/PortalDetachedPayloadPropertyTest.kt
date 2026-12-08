package dev.junta.firmamobile.signing

import dev.junta.firmamobile.afirma.servlet.NativeSigningXml
import java.security.Signature
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class PortalDetachedPayloadPropertyTest {
    private val identity = freshSyntheticIdentity()
    private val clock = Clock.fixed(Instant.parse("2030-01-02T03:04:05Z"), ZoneOffset.UTC)

    @Test fun repeatedApplicationIdsAreAllowedButReferenceAliasesAreNot() {
        val xml = "<solicitud xmlns:a='urn:a' xmlns:b='urn:b'><a:campo id='same'/><b:campo id='same'/></solicitud>"
        assertSignedXml(xml.toByteArray(), "", false)
        assertSignedXml(xml.toByteArray(), "", true)
    }

    @Test fun seededDuplicateIdsAndSpanishTextAcrossWireEncodings() {
        val random = Random(137681)
        for (charset in listOf(Charsets.UTF_8, Charsets.ISO_8859_1, Charsets.UTF_16, Charsets.UTF_16LE, Charsets.UTF_16BE)) {
            repeat(3) {
                val id = "campo-${random.nextInt(1000)}"
                val text = "Peña Ávila ${random.nextInt(1000)} €"
                val prolog = "<?xml version='1.0' encoding='${charset.name()}'?>"
                // The euro is not representable in ISO-8859-1; use an XML character reference.
                val wireText = if (charset == Charsets.ISO_8859_1) text.replace("€", "&#x20AC;") else text
                val xml = "$prolog<solicitud><a id='$id'/><b id='$id'/>$wireText</solicitud>"
                for (policia in listOf(false, true)) {
                    assertSignedXml(xml.toByteArray(charset), text, policia)
                    val dtd = "$prolog<!DOCTYPE solicitud [<!ENTITY x SYSTEM 'file:///never-read'>]><solicitud>&x;</solicitud>"
                    assertRejected(dtd.toByteArray(charset), policia)
                }
            }
        }
    }

    @Test fun malformedUndeclaredPoliciaHtmlRemainsOpaqueButUnsafeXmlFails() {
        val html = "<div>Peña<br>".toByteArray(Charsets.ISO_8859_1)
        assertOpaque(html)
        assertRejected("<!DOCTYPE div [<!ENTITY x SYSTEM 'file:///never-read'>]><div>Peña&x;"
            .toByteArray(Charsets.ISO_8859_1), true)
        assertRejected("<?xml version='1.0' encoding='UTF-8'?><div>Peña"
            .toByteArray(Charsets.ISO_8859_1), true)
        val random = Random(71331)
        repeat(12) {
            val payload = "<div>áñ ${random.nextInt()}<br>".toByteArray(Charsets.ISO_8859_1)
            assertOpaque(payload)
            assertRejected("<!ENTITY x 'unsafe'>".toByteArray() + payload, true)
        }
    }

    private fun assertSignedXml(input: ByteArray, expectedText: String, policia: Boolean) {
        val signed = if (policia) {
            val pre = PoliciaXadesDetachedCodec.createPreSign(input, identity.chain, clock)
            PoliciaXadesDetachedCodec.complete(pre.unsignedDocument, pre.signingCertificateFingerprint, sign(pre.signedInfo, policia = true))
        } else {
            val pre = XadesDetachedCodec.createPreSign(input, identity.chain, clock)
            XadesDetachedCodec.complete(pre.unsignedDocument, pre.signingCertificateFingerprint, sign(pre.signedInfo, policia = false))
        }
        val doc = NativeSigningXml.parse(signed, uniqueIds = false)
        val content = doc.getElementsByTagName("CONTENT").item(0) as Element
        assertEquals(expectedText, content.textContent)
        assertTrue(if (policia) PoliciaXadesDetachedCodec.validate(signed) else XadesDetachedCodec.validate(signed))
        // Root is outside all reference targets; adding an alias does not change their digests.
        for (attr in listOf("id", "ID", "Id")) {
            doc.documentElement.setAttribute(attr, content.getAttribute("Id"))
            val aliased = NativeSigningXml.serialize(doc)
            assertFalse(if (policia) PoliciaXadesDetachedCodec.validate(aliased) else XadesDetachedCodec.validate(aliased))
            doc.documentElement.removeAttribute(attr)
        }
    }

    private fun assertOpaque(input: ByteArray) {
        val pre = PoliciaXadesDetachedCodec.createPreSign(input, identity.chain, clock)
        val signed = PoliciaXadesDetachedCodec.complete(pre.unsignedDocument, pre.signingCertificateFingerprint, sign(pre.signedInfo, policia = true))
        assertTrue(PoliciaXadesDetachedCodec.validate(signed))
        assertArrayEquals(input, PoliciaXadesDetachedCodec.recoverSignedData(signed))
    }

    private fun assertRejected(input: ByteArray, policia: Boolean) {
        assertTrue(runCatching {
            if (policia) PoliciaXadesDetachedCodec.createPreSign(input, identity.chain, clock)
            else XadesDetachedCodec.createPreSign(input, identity.chain, clock)
        }.isFailure)
    }

    private fun sign(bytes: ByteArray, policia: Boolean): ByteArray = identity.withPrivateKey { key ->
        Signature.getInstance(if (policia) "SHA1withRSA" else "SHA512withRSA").run {
            initSign(key)
            update(bytes)
            sign()
        }
    }
}
