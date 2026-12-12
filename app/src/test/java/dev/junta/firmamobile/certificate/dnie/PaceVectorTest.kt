package dev.junta.firmamobile.certificate.dnie

import java.math.BigInteger
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** ICAO Doc 9303 part 11, Appendix G.1, worked public example (not card secrets). */
class PaceVectorTest {
    @Test fun ecdhGenericMappingAndBothTokensMatchIcao() {
        val encryptedNonce = "95A3A016522EE98D01E76CB6B98B42C3".bytes()
        val passwordKey = PaceCrypto.derive("7E2D2A41C74EA0B38CD36F863939BFA8E9032AAD".bytes(), PaceKey.PASSWORD)
        assertArrayEquals("89DED1B26624EC1E634C1989302849DD".bytes(), passwordKey)
        val nonce = PaceCrypto.crypt(false, passwordKey, ByteArray(16), encryptedNonce)
        assertArrayEquals("3F00C4D39D153F2B2A214A078D899B22".bytes(), nonce)
        val first = BigInteger("7F4EF07B9EA82FD78AD689B38D0BC78CF21F249D953BC46F4C6E19259C010F99", 16)
        val local = PaceCurve.generator.multiply(first).getEncoded(false)
        assertArrayEquals(
            ("047ACF3EFC982EC45565A4B155129EFBC74650DCBFA6362D896FC70262E0C2CC5E" +
                "544552DCB6725218799115B55C9BAA6D9F6BC3A9618E70C25AF71777A9C4922D").bytes(),
            local,
        )
        val chip = ("04824FBA91C9CBE26BEF53A0EBE7342A3BF178CEA9F45DE0B70AA601651FBA3F57" +
            "30D8C879AAA9C9F73991E61B58F4D52EB87A0A0C709A49DC63719363CCD13C54").bytes()
        val mapped = PaceCurve.map(nonce, first, PaceCurve.peer(chip, local))
        assertArrayEquals(
            ("048CED63C91426D4F0EB1435E7CB1D74A46723A0AF21C89634F65A9AE87A9265E2" +
                "8C879506743F8611AC33645C5B985C80B5F09A0B83407C1B6A4D857AE76FE522").bytes(),
            mapped.getEncoded(false),
        )
        val second = BigInteger("A73FB703AC1436A18E0CFA5ABB3F7BEC7A070E7A6788486BEE230C4A22762595", 16)
        val ephemeral = mapped.multiply(second).getEncoded(false)
        assertArrayEquals(
            ("042DB7A64C0355044EC9DF190514C625CBA2CEA48754887122F3A5EF0D5EDD301C" +
                "3556F3B3B186DF10B857B58F6A7EB80F20BA5DC7BE1D43D9BF850149FBB36462").bytes(),
            ephemeral,
        )
        val other = ("049E880F842905B8B3181F7AF7CAA9F0EFB743847F44A306D2D28C1D9EC65DF6DB" +
            "7764B22277A2EDDC3C265A9F018F9CB852E111B768B326904B59A0193776F094").bytes()
        val shared = PaceCurve.shared(second, PaceCurve.peer(other, ephemeral))
        assertArrayEquals("28768D20701247DAE81804C9E780EDE582A9996DB4A315020B2733197DB84925".bytes(), shared)
        assertArrayEquals("F5F0E35C0D7161EE6724EE513A0D9A7F".bytes(), PaceCrypto.derive(shared, PaceKey.ENCRYPT))
        val mac = PaceCrypto.derive(shared, PaceKey.AUTHENTICATE)
        assertArrayEquals("FE251C7858B356B24514B3BD5F4297D1".bytes(), mac)
        assertArrayEquals("C2B0BD78D94BA866".bytes(), PaceCrypto.token(mac, other))
        assertArrayEquals("3ABB9674BCE93C08".bytes(), PaceCrypto.token(mac, ephemeral))
    }

    @Test fun rejectsInfinityCompressedOffCurveAndReflectedPublicValues() {
        val own = PaceCurve.generator.getEncoded(false)
        val invalid = listOf(own, byteArrayOf(0), ByteArray(65), byteArrayOf(4) + ByteArray(64),
            PaceCurve.generator.getEncoded(true), own + 0)
        invalid.forEach { assertThrows(DnieFailure::class.java) { PaceCurve.peer(it, own) } }
    }
}

internal fun String.bytes(): ByteArray = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
