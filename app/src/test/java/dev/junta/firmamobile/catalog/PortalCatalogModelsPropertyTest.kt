package dev.junta.firmamobile.catalog

import dev.junta.firmamobile.profile.ProfileId
import java.net.URI
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PortalCatalogModelsPropertyTest {
    @Test
    fun portalIdAcceptsAllValidPatternsAndRejectsInvalidOnes() {
        val random = Random(13033)
        val headChars = "abcdefghijklmnopqrstuvwxyz0123456789"
        val bodyChars = "$headChars-"

        repeat(150) {
            val len = random.nextInt(1, 97)
            val raw = buildString(len) {
                append(headChars[random.nextInt(headChars.length)])
                repeat(len - 1) { append(bodyChars[random.nextInt(bodyChars.length)]) }
            }
            val first = PortalId(raw)
            val second = PortalId(raw)
            assertEquals(raw, first.value)
            assertEquals(first, second)
            assertEquals(first.hashCode(), second.hashCode())
        }

        val badChars = listOf('A', 'Z', '_', ' ', '.', '/', 'ñ', 'á', '@', ':')
        val fixedInvalid = listOf("", "-", "-abc", "a".repeat(97), "UPPER", "has_underscore", "has space")
        for (invalid in fixedInvalid) {
            assertPortalIdRejected(invalid)
        }
        repeat(100) {
            val badChar = badChars[random.nextInt(badChars.size)]
            val candidate = "portal-${random.nextInt(100)}$badChar${random.nextInt(100)}"
            assertPortalIdRejected(candidate)
        }
    }

    @Test
    fun regionCodeWireValuesFormExactCaseSensitiveBijection() {
        val random = Random(13033)
        val entries = PortalRegionCode.entries
        assertEquals(20, entries.size)
        assertEquals(19, PortalRegionCode.selectableRegions.size)
        assertFalse(PortalRegionCode.SPAIN in PortalRegionCode.selectableRegions)
        assertEquals(entries.filterNot { it == PortalRegionCode.SPAIN }, PortalRegionCode.selectableRegions)

        val wireValues = entries.map { it.wireValue }
        assertEquals(entries.size, wireValues.toSet().size)
        for (region in entries) {
            assertEquals(region, PortalRegionCode.fromWireValue(region.wireValue))
            assertNull(PortalRegionCode.fromWireValue(region.wireValue.lowercase()))
            assertNull(PortalRegionCode.fromWireValue(" ${region.wireValue}"))
            assertNull(PortalRegionCode.fromWireValue("${region.wireValue} "))
        }

        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-"
        repeat(120) {
            val candidate = buildString {
                repeat(random.nextInt(0, 8)) { append(alphabet[random.nextInt(alphabet.length)]) }
            }
            if (candidate !in wireValues) {
                assertNull(PortalRegionCode.fromWireValue(candidate))
            }
        }
    }

    @Test
    fun publicPortalEntryDestinationAndDelegatedHostAreDeterministicAndCaseInsensitive() {
        val random = Random(13033)
        val hosts = listOf(
            "sede.administracion.gob.es",
            "www.juntadeandalucia.es",
            "clave.gob.es",
            "sede.seg-social.gob.es",
            "sede.agenciatributaria.gob.es",
        )

        repeat(120) { index ->
            val entryHost = hosts[random.nextInt(hosts.size)]
            val entryUri = URI("https://$entryHost/portal/$index")
            val sameHostEntry = sampleEntry(entryUri, launchUrl = null)
            assertEquals(entryUri, sameHostEntry.destinationUrl)
            assertFalse(sameHostEntry.hasDelegatedHost)

            val mixedCaseSameHost = randomizeCase(entryHost, random)
            val launchSameHost = URI("https://$mixedCaseSameHost/tramite/$index")
            val nonDelegated = sampleEntry(entryUri, launchUrl = launchSameHost)
            val nonDelegatedCopy = sampleEntry(
                URI(entryUri.toASCIIString()),
                launchUrl = URI(launchSameHost.toASCIIString()),
            )
            assertEquals(launchSameHost, nonDelegated.destinationUrl)
            assertFalse(nonDelegated.hasDelegatedHost)
            assertEquals(nonDelegatedCopy.destinationUrl, nonDelegated.destinationUrl)
            assertEquals(nonDelegatedCopy.hasDelegatedHost, nonDelegated.hasDelegatedHost)

            val otherHost = hosts.first { !it.equals(entryHost, ignoreCase = true) }
            val launchOtherHost = URI("https://$otherHost/auth/$index")
            val delegated = sampleEntry(entryUri, launchUrl = launchOtherHost)
            val delegatedCopy = sampleEntry(
                URI(entryUri.toASCIIString()),
                launchUrl = URI(launchOtherHost.toASCIIString()),
            )
            assertEquals(launchOtherHost, delegated.destinationUrl)
            assertTrue(delegated.hasDelegatedHost)
            assertEquals(delegatedCopy.destinationUrl, delegated.destinationUrl)
            assertEquals(delegatedCopy.hasDelegatedHost, delegated.hasDelegatedHost)
        }
    }

    @Test
    fun portalCatalogItemCanOpenAndDefaultValuesFollowContract() {
        val entryUrl = URI("https://sede.ejemplo.gob.es/inicio")
        for (isEnabled in listOf(false, true)) {
            for (opensWithoutProfile in listOf(false, true)) {
                val item = PortalCatalogItem(
                    portalId = PortalId("portal-test"),
                    profileId = if (isEnabled) ProfileId("profile-test") else null,
                    displayName = "Portal de prueba",
                    organization = "Organismo",
                    territory = "España",
                    governmentLevel = PortalGovernmentLevel.STATE,
                    purpose = "Trámites",
                    observedMechanisms = setOf(PortalMechanism.AUTOFIRMA),
                    observedSignatureFormats = emptySet(),
                    capabilities = setOf(PortalServiceCapability.ELECTRONIC_SIGNATURE),
                    signatureFormats = emptySet(),
                    catalogStatus = PublicCatalogStatus.IMPLEMENTED,
                    inventoryStatus = PortalInventoryStatus.VERIFIED_CONTRACT,
                    limitations = "",
                    supportStatus = PortalSupportStatus.VERIFIED_CONTRACT,
                    entryUrl = entryUrl,
                    isEnabled = isEnabled,
                    opensWithoutProfile = opensWithoutProfile,
                )
                assertEquals(isEnabled || opensWithoutProfile, item.canOpen)
                assertEquals(PortalRegionCode.SPAIN, item.regionCode)
                assertNull(item.lastVerifiedOn)
                assertEquals(entryUrl, item.destinationUrl)
            }
        }
    }

    @Test
    fun portalOpenTargetAndQueryDefaultsPreserveInvariants() {
        val uri = URI("https://sede.administracion.gob.es/tramite")
        val profileId = ProfileId("sede-estatal")
        val inApp: PortalOpenTarget = PortalOpenTarget.InApp(PortalLaunchTarget(profileId, uri))
        assertEquals(uri, inApp.entryUrl)
        assertEquals(profileId, inApp.profileId)

        val publicWeb: PortalOpenTarget = PortalOpenTarget.PublicWeb(uri)
        assertEquals(uri, publicWeb.entryUrl)
        assertNull(publicWeb.profileId)

        val defaultQuery = PortalCatalogQuery()
        assertEquals("", defaultQuery.searchText)
        assertEquals(PortalCatalogFilter.ALL, defaultQuery.filter)
        assertTrue(defaultQuery.favoritePortalIds.isEmpty())
        assertTrue(defaultQuery.recentPortalIds.isEmpty())
        assertNull(defaultQuery.selectedRegion)
        assertEquals(PortalCatalogRegionScope.ALL, defaultQuery.regionScope)
    }

    private fun assertPortalIdRejected(raw: String) {
        try {
            PortalId(raw)
            fail("Expected IllegalArgumentException for PortalId('$raw')")
        } catch (_: IllegalArgumentException) {
            // Expected rejection.
        }
    }

    private fun randomizeCase(host: String, random: Random): String = buildString(host.length) {
        for (ch in host) {
            append(if (ch.isLetter() && random.nextBoolean()) ch.uppercaseChar() else ch)
        }
    }

    private fun sampleEntry(entryUrl: URI, launchUrl: URI?): PublicPortalEntry = PublicPortalEntry(
        portalId = PortalId("portal-sample"),
        inventoryId = null,
        profileId = null,
        displayName = "Sample",
        organization = "Org",
        governmentLevel = PortalGovernmentLevel.STATE,
        regionCode = PortalRegionCode.SPAIN,
        territory = "España",
        purpose = "Testing",
        entryUrl = entryUrl,
        launchUrl = launchUrl,
        observedMechanisms = setOf(PortalMechanism.CLIENT_TLS_AUTH),
        observedSignatureFormats = emptySet(),
        protocolFamily = "tls",
        catalogStatus = PublicCatalogStatus.CATALOGED,
        inventoryStatus = PortalInventoryStatus.BROWSE_ONLY,
        discoveryState = PortalDiscoveryState.REVIEWED,
        evidenceIds = emptySet(),
        reviewedOn = null,
        limitations = "",
    )
}
