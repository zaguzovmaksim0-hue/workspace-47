package dev.junta.firmamobile.verifactuchain

import dev.junta.firmamobile.verifactuchain.Fixtures.chain
import dev.junta.firmamobile.verifactuchain.Fixtures.full
import dev.junta.firmamobile.verifactuchain.Fixtures.id
import dev.junta.firmamobile.verifactuchain.Fixtures.simple
import java.net.URI
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class RegistrationXmlTest {
    private val ns = "https://www2.agenciatributaria.gob.es/static_files/common/internet/dep/" +
        "aplicaciones/es/aeat/tike/cont/ws/SuministroInformacion.xsd"

    private fun parse(generated: String): Element {
        val root = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }.newDocumentBuilder().parse(generated.byteInputStream()).documentElement
        assertEquals(ns, root.namespaceURI)
        val nodes = root.getElementsByTagName("*")
        repeat(nodes.length) { assertEquals(ns, nodes.item(it).namespaceURI) }
        return root
    }

    private fun Element.children(names: String): List<Element> {
        val elements = List(childNodes.length) { childNodes.item(it) as Element }
        assertEquals(names.split(" "), elements.map { it.localName })
        return elements
    }

    private fun Element.values(names: String) = children(names).map { it.textContent }

    @Test fun exactQualifiedStandaloneRecordsFollowThePublishedSuministroInformacionSequence() {
        val c = chain()
        val first = c.append(full)
        val second = c.append(simple)
        val third = c.append(Anulacion(id))
        val a = parse(c.xml(0))
        assertEquals("RegistroAlta", a.localName)
        val common = "Encadenamiento SistemaInformatico FechaHoraHusoGenRegistro TipoHuella Huella"
        val top = "IDVersion IDFactura NombreRazonEmisor TipoFactura DescripcionOperacion "
        val money = "Desglose CuotaTotal ImporteTotal "
        val fields = a.children(top + "Destinatarios " + money + common)
        assertEquals("1.0", fields[0].textContent)
        assertEquals(
            listOf("89890001K", "A/0001", "12-01-2026"),
            fields[1].values("IDEmisorFactura NumSerieFactura FechaExpedicionFactura"),
        )
        assertEquals("Emisión & Prueba", fields[2].textContent)
        assertEquals("F1", fields[3].textContent)
        assertEquals(full.description, fields[4].textContent)
        assertEquals(
            listOf("Cliente <A>", "12345678Z"),
            fields[5].children("IDDestinatario").single().values("NombreRazon NIF"),
        )
        assertEquals(
            listOf("01", "01", "S1", "21.00", "100.00", "21.00"),
            fields[6].children("DetalleDesglose").single().values(
                "Impuesto ClaveRegimen CalificacionOperacion TipoImpositivo BaseImponibleOimporteNoSujeto CuotaRepercutida",
            ),
        )
        assertEquals(listOf("21.00", "121.00"), fields.slice(7..8).map { it.textContent })
        assertEquals(listOf("S"), fields[9].values("PrimerRegistro"))
        assertEquals(
            listOf("Emisión & Prueba", "89890001K", "Taller de prueba", "A5", "1.2", "Puesto-01", "S", "N", "N"),
            fields[10].values(
                "NombreRazon NIF NombreSistemaInformatico IdSistemaInformatico Version NumeroInstalacion " +
                    "TipoUsoPosibleSoloVerifactu TipoUsoPosibleMultiOT IndicadorMultiplesOT",
            ),
        )
        assertEquals(
            listOf("2026-01-12T12:22:33+01:00", "01", first.huella),
            fields.takeLast(3).map { it.textContent },
        )
        val f2 = parse(c.xml(1)).children(top + money + common)
        assertEquals("F2", f2[3].textContent)
        assertEquals(listOf("1.01", "11.06"), f2.slice(6..7).map { it.textContent })
        val cancel = parse(c.xml(2))
        assertEquals("RegistroAnulacion", cancel.localName)
        val cf = cancel.children("IDVersion IDFactura " + common)
        assertEquals(
            listOf("89890001K", "A/0001", "12-01-2026"),
            cf[1].values("IDEmisorFacturaAnulada NumSerieFacturaAnulada FechaExpedicionFacturaAnulada"),
        )
        assertEquals(
            listOf("89890001K", "S/0001", "12-01-2026", second.huella),
            cf[2].children("RegistroAnterior").single().values("IDEmisorFactura NumSerieFactura FechaExpedicionFactura Huella"),
        )
        assertEquals(third.huella, cf.last().textContent)
    }

    @Test fun optionalMacrodatoInItsSchemaPositionAndLargeEscapesStayBounded() {
        val c = chain()
        c.append(full.copy(
            description = "a" + "'".repeat(499),
            line = VatLine("EUR", "100000000", VatRate.STANDARD, "21000000", "121000000"),
        ))
        val xml = c.xml(0)
        assertTrue(xml.toByteArray().size <= 16_384)
        assertTrue(xml.contains("</DescripcionOperacion><Macrodato>S</Macrodato><Destinatarios>"))
        assertEquals("121000000.00", parse(xml).getElementsByTagNameNS(ns, "ImporteTotal").item(0).textContent)
    }

    @Test fun exactCopyCheckAlsoRejectsUnhashedAndNonCanonicalChangesWithoutParsingExternalInput() {
        val c = chain()
        c.append(full)
        c.append(Anulacion(id))
        val xml = c.xml(0)
        val valid = listOf(xml, c.xml(1))
        assertEquals(ChainCheck(ChainStatus.MATCHES_COPY), c.checkXml(valid))
        for (bad in listOf(
            xml.replace("Prueba &amp;", "Distinta &amp;"), xml.replace(ns, "urn:other"),
            xml.replace("121.00", "121.0"), xml.replace("<Huella>", "<Huella>EXTRA"),
            xml.replace("<IDVersion>", "<IDVersion>1.0</IDVersion><IDVersion>"),
            "<!DOCTYPE invoice>" + xml, xml + " ", "<".repeat(16_385),
        )) {
            assertEquals(ChainCheck(ChainStatus.XML, 0), c.checkXml(listOf(bad, valid.last())))
        }
        assertEquals(ChainCheck(ChainStatus.XML, 0), c.checkXml(valid.reversed()))
        assertEquals(ChainCheck(ChainStatus.SIZE), c.checkXml(valid.dropLast(1)))
    }

    @Test fun qrIsAnExplicitDisclosureOfOnlyFourEncodedParametersAtTheOfficialOrigin() {
        val special = id.copy(serial = "A &+%/\\#?;001")
        val c = chain()
        c.append(full.copy(id = special))
        val qr = c.qr(special)
        assertEquals("[fiscal data redacted]", qr.toString())
        val uri = URI(qr.revealUrl())
        assertEquals("https", uri.scheme)
        assertEquals("www2.agenciatributaria.gob.es", uri.host)
        assertEquals(-1, uri.port)
        assertNull(uri.userInfo)
        assertNull(uri.fragment)
        assertEquals("/wlpl/TIKE-CONT/ValidarQR", uri.path)
        assertEquals(
            "nif=89890001K&numserie=A+%26%2B%25%2F%5C%23%3F%3B001&fecha=12-01-2026&importe=121.00",
            uri.rawQuery,
        )
        assertFalse(qr.revealUrl().contains(c.records().first().huella))
        assertFalse(qr.revealUrl().contains("12345678Z"))
        assertEquals(special.serial, parse(c.xml(0)).getElementsByTagNameNS(ns, "NumSerieFactura").item(0).textContent)
    }
}
