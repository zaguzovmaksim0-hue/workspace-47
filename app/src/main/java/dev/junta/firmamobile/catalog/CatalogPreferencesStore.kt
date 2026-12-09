package dev.junta.firmamobile.catalog

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen

enum class CatalogRegionSelectionSource { MANUAL, LOCATION }

data class CatalogPreferences(
    val selectedRegion: PortalRegionCode = PortalRegionCode.SPAIN,
    val selectionSource: CatalogRegionSelectionSource? = null,
    val favoritePortalIds: Set<PortalId> = emptySet(),
    val recentPortalIds: List<PortalId> = emptyList(),
)

interface CatalogPreferencesStore {
    fun preferences(validPortalIds: Set<PortalId>): Flow<CatalogPreferences>

    suspend fun selectRegion(region: PortalRegionCode, source: CatalogRegionSelectionSource)

    suspend fun toggleFavorite(portalId: PortalId)

    suspend fun recordRecent(portalId: PortalId)

    suspend fun sanitize(validPortalIds: Set<PortalId>)
}

val Context.catalogPreferencesDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "catalog_preferences",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

class PreferencesCatalogPreferencesStore(
    private val dataStore: DataStore<Preferences>,
) : CatalogPreferencesStore {
    override fun preferences(validPortalIds: Set<PortalId>): Flow<CatalogPreferences> = flow {
        // Each collector owns its cache and retry schedule; a failed read must never write to disk.
        var lastKnown = CatalogPreferences()
        var retryDelay = INITIAL_RETRY_DELAY_MS
        emitAll(
            dataStore.data
                .map { preferences -> preferences.toCatalogPreferences(validPortalIds) }
                .onEach { preferences ->
                    lastKnown = preferences
                    retryDelay = INITIAL_RETRY_DELAY_MS
                }
                .retryWhen { error, _ ->
                    if (error is IOException) {
                        emit(lastKnown)
                        delay(retryDelay)
                        retryDelay = (retryDelay * 2).coerceAtMost(MAX_RETRY_DELAY_MS)
                        true
                    } else {
                        false
                    }
                },
        )
    }

    override suspend fun selectRegion(
        region: PortalRegionCode,
        source: CatalogRegionSelectionSource,
    ) {
        dataStore.edit { preferences ->
            preferences[Keys.REGION] = region.wireValue
            preferences[Keys.REGION_SOURCE] = source.name
        }
    }

    override suspend fun toggleFavorite(portalId: PortalId) {
        dataStore.edit { preferences ->
            val favorites = favoriteIds(preferences, null).toMutableSet()
            if (!favorites.remove(portalId) && favorites.size < MAX_FAVORITE_PORTALS) favorites.add(portalId)
            preferences[Keys.FAVORITES] = favorites.mapTo(linkedSetOf(), PortalId::value)
        }
    }

    override suspend fun recordRecent(portalId: PortalId) {
        dataStore.edit { preferences ->
            val recent = recentIds(preferences, null).toMutableList()
            recent.remove(portalId)
            recent.add(0, portalId)
            preferences[Keys.RECENT] = encodeRecent(recent.take(MAX_RECENT_PORTALS))
        }
    }

    override suspend fun sanitize(validPortalIds: Set<PortalId>) {
        dataStore.edit { preferences ->
            val favorites = favoriteIds(preferences, validPortalIds).mapTo(linkedSetOf(), PortalId::value)
            if (favorites.isEmpty()) preferences.remove(Keys.FAVORITES)
            else preferences[Keys.FAVORITES] = favorites

            val recent = recentIds(preferences, validPortalIds)
            if (recent.isEmpty()) preferences.remove(Keys.RECENT)
            else preferences[Keys.RECENT] = encodeRecent(recent)

            if (preferences.text(Keys.REGION)?.let { PortalRegionCode.fromWireValue(it) } == null) {
                preferences.remove(Keys.REGION)
                preferences.remove(Keys.REGION_SOURCE)
            } else if (
                preferences.text(Keys.REGION_SOURCE)?.let(::selectionSourceOrNull) == null
            ) {
                preferences.remove(Keys.REGION_SOURCE)
            }
        }
    }

    private fun Preferences.toCatalogPreferences(validPortalIds: Set<PortalId>): CatalogPreferences {
        val region = text(Keys.REGION)?.let(PortalRegionCode::fromWireValue)
        return CatalogPreferences(
            region ?: PortalRegionCode.SPAIN,
            region?.let { text(Keys.REGION_SOURCE)?.let(::selectionSourceOrNull) },
            favoriteIds(this, validPortalIds),
            recentIds(this, validPortalIds),
        )
    }

    private fun favoriteIds(preferences: Preferences, valid: Set<PortalId>?): Set<PortalId> {
        val raw = preferences.asMap()[Keys.FAVORITES] as? Set<*> ?: return emptySet()
        return raw.asSequence()
            .filterIsInstance<String>()
            .mapNotNull(::portalIdOrNull)
            .filter { valid == null || it in valid }
            .take(MAX_FAVORITE_PORTALS)
            .toCollection(linkedSetOf())
    }

    private fun recentIds(preferences: Preferences, valid: Set<PortalId>?): List<PortalId> {
        val raw = preferences.text(Keys.RECENT)?.takeIf { it.length <= MAX_RECENT_WIRE_CHARS } ?: return emptyList()
        return raw.splitToSequence(RECENT_SEPARATOR)
            .mapNotNull(::portalIdOrNull)
            .filter { valid == null || it in valid }
            .distinct()
            .take(MAX_RECENT_PORTALS)
            .toList()
    }

    private fun encodeRecent(portalIds: List<PortalId>): String =
        portalIds.joinToString(RECENT_SEPARATOR) { it.value }

    private fun portalIdOrNull(raw: String): PortalId? = runCatching { PortalId(raw) }.getOrNull()

    private object Keys {
        val REGION = stringPreferencesKey("selected_region")
        val REGION_SOURCE = stringPreferencesKey("selected_region_source")
        val FAVORITES = stringSetPreferencesKey("favorite_portal_ids")
        val RECENT = stringPreferencesKey("recent_portal_ids")
    }

    private companion object {
        const val INITIAL_RETRY_DELAY_MS = 250L
        const val MAX_RETRY_DELAY_MS = 4_000L
        const val RECENT_SEPARATOR = "|"
        const val MAX_RECENT_PORTALS = 8
        const val MAX_FAVORITE_PORTALS = 256
        const val MAX_RECENT_WIRE_CHARS = 4_096
    }
}

// DataStore keys compare by name, even if an old or damaged preference has another type.
private fun Preferences.text(key: Preferences.Key<String>) = asMap()[key] as? String

private fun selectionSourceOrNull(raw: String): CatalogRegionSelectionSource? =
    CatalogRegionSelectionSource.entries.firstOrNull { it.name == raw }
