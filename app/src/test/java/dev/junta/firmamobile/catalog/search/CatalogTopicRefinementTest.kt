package dev.junta.firmamobile.catalog.search

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.junta.firmamobile.catalog.CatalogDiscoveryEngine
import dev.junta.firmamobile.catalog.PortalCatalogFilter
import dev.junta.firmamobile.catalog.PortalCatalogQuery
import dev.junta.firmamobile.catalog.PortalCatalogRepository
import dev.junta.firmamobile.catalog.PortalSupportStatus
import dev.junta.firmamobile.catalog.intentIndex
import dev.junta.firmamobile.catalog.loadBundledPublicPortalCatalog
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class CatalogTopicRefinementTest {
    private val repository = PortalCatalogRepository(
        BuiltInSiteProfiles.releaseRegistry, BuiltInSiteProfiles.catalog, loadBundledPublicPortalCatalog(),
    )
    private val resources = ApplicationProvider.getApplicationContext<Context>().resources
    private val index = checkNotNull(repository.intentIndex(resources))
    private val engine = CatalogDiscoveryEngine(index)
    private fun ids(query: PortalCatalogQuery) =
        engine.render(query).sections.flatMap { it.items }.map { it.portalId }.toSet()

    @Test fun everyLifeEventCanBeSelectedAndClearedWithoutLosingResults() {
        val all = PortalCatalogQuery()
        val before = ids(all)
        assertTrue(before.isNotEmpty())
        assertEquals(6, index.taxonomy.topics.size)
        for ((topic, members) in index.taxonomy.topics) {
            assertTrue(members.isNotEmpty())
            assertEquals(members.intersect(before), ids(all.copy(topic = topic)))
            assertEquals(before, ids(all))
        }
    }

    @Test fun selectingTopicNeverPromotesUnverifiedOrUnsavedCards() {
        val random = Random(0x15AC)
        val all = repository.portals()
        val verified = all.filter { it.supportStatus == PortalSupportStatus.VERIFIED_E2E }.map { it.portalId }.toSet()
        repeat(60) {
            val topic = CatalogTopic.entries.random(random)
            val filter = listOf(PortalCatalogFilter.ALL, PortalCatalogFilter.FAVORITES).random(random)
            val query = PortalCatalogQuery(
                searchText = listOf("", "modelo 303", "padrón", "dgt", "060").random(random),
                filter = filter,
                favoritePortalIds = all.filter { random.nextBoolean() }.map { it.portalId }.toSet(),
            )
            val matched = ids(query).intersect(index.taxonomy.topics.getValue(topic))
            assertEquals(matched, ids(query.copy(topic = topic)))
            assertEquals(matched.intersect(verified), ids(query.copy(topic = topic, verifiedOnly = true)))
        }
    }
}
