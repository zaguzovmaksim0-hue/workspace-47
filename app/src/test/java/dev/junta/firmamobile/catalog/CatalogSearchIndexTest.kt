package dev.junta.firmamobile.catalog

import java.net.URI
import java.text.Collator
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class CatalogSearchIndexTest {
    private fun row(id: String, region: Int = 0, name: String = id, vararg fields: String) =
        CatalogSearchIndex.Row(id, region, name, listOf(name) + fields, id)

    @Test fun searchNormalizesPublicFieldsOnceAndTheQueryOnlyOncePerLookup() {
        var normalizations = 0; var comparisons = 0
        val index = CatalogSearchIndex((1..183).map { row("id-$it", it % 20, "Árbol $it", "Cádiz", "Firma") },
            normalize = { normalizations++; normalizeCatalogSearch(it) },
            compareNames = Comparator { a, b -> comparisons++; a.compareTo(b) })
        val precomputed = normalizations; val sorted = comparisons
        assertEquals(183 * 5, precomputed); assertTrue(sorted > 0)
        repeat(100) { assertEquals(183, index.find("  CADIZ  ", it % 20).size) }
        assertEquals(precomputed + 100, normalizations)
        assertEquals("No collation sort while typing or changing region", sorted, comparisons)
    }

    @Test fun regionPriorityNameAndTieBreakOrderMatchTheExistingContract() {
        val index = CatalogSearchIndex(listOf(row("b", 2, "Árbol"), row("a", 2, "arbol"), row("x", 1, "Zorro"), row("national", 0, "Final")))
        assertEquals(listOf("national", "x", "a", "b"), index.find("", null))
        assertEquals(listOf("a", "b", "national", "x"), index.find("", 2))
        assertEquals(listOf("national", "x", "a", "b"), index.find("", 99))
        assertEquals(listOf("a", "b"), index.find("ÁRBOL", 0))
    }

    @Test fun aliasAndMetadataFieldsAreSearchableAcrossTokensButNotMergedIntoOneToken() {
        val index = CatalogSearchIndex(listOf(row("one", 0, "Perfil interno", "Sede pública", "Universidad Cádiz")))
        assertEquals(listOf("one"), index.find("SEDE PUBLICA", null))
        assertEquals(listOf("one"), index.find("cadiz", null))
        assertEquals(listOf("one"), index.find("interno sede", null))
        assertTrue(index.find("internosede", null).isEmpty())
    }

    @Test fun multipleTokensMatchAcrossFieldsInEitherOrderWithAccentsAndWhitespace() {
        val index = CatalogSearchIndex(listOf(
            row("match", 1, "Cita previa", "Provincia de Cádiz"),
            row("only-city", 1, "Registro", "Cádiz"),
            row("only-service", 1, "Cita previa", "Sevilla"),
        ))
        for (query in listOf("cita cadiz", "cadiz cita", "  CÍTA\tCÁDIZ  ", "cita\u00a0cadiz")) {
            assertEquals(query, listOf("match"), index.find(query, 1))
        }
        assertTrue(index.find("cita cadiz extra", 1).isEmpty())
    }

    @Test fun seededTokenAndPropertiesMatchAnIndependentReferenceIn500Cases() {
        val random = Random(20261207)
        val vocabulary = listOf("cita", "Cádiz", "firma", "Árbol", "sede", "registro")
        repeat(500) { case ->
            val rows = List(24) { n ->
                val fields = List(random.nextInt(1, 5)) { vocabulary.random(random) }
                row("id-$n", random.nextInt(4), "Nombre $n", *fields.toTypedArray())
            }
            val index = CatalogSearchIndex(rows, compareNames = naturalOrder())
            val region = random.nextInt(4)
            val tokens = List(random.nextInt(5)) { (vocabulary + "missing").random(random) }
            val query = tokens.joinToString("  ")
            val actual = index.find(query, region)
            val expected = naiveMatches(rows, tokens, region)
            assertEquals("case $case", expected, actual)
            assertEquals(actual, index.find(tokens.shuffled(random).joinToString("\t"), region))
            val narrower = index.find((tokens + vocabulary.random(random)).joinToString(" "), region)
            assertTrue(actual.containsAll(narrower))
            assertEquals(actual.size, actual.distinct().size)
        }
    }

    private fun naiveMatches(
        rows: List<CatalogSearchIndex.Row<String>>,
        tokens: List<String>,
        region: Int,
    ): List<String> {
        val normalized = tokens.map(::referenceKey)
        return rows.filter { row ->
            normalized.all { token -> row.fields.any { referenceKey(it).contains(token) } }
        }.sortedWith(compareBy({ if (it.region == region && region != 0) -1 else it.region }, { it.name }, { it.id }))
            .map { it.value }
    }

    private fun referenceKey(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").lowercase(Locale.ROOT)

    @Test fun punctuationAroundACopiedTaskDoesNotChangeItsAuditedDestination() {
        val sepe = "age-sepe-sede-directa"
        val importass = "tgss-importass"
        val folder = "age-mi-carpeta-ciudadana"
        val index = CatalogSearchIndex(listOf(
            row(sepe, 0, "SEPE"), row(importass, 0, "TGSS"), row(folder, 0, "Carpeta"),
            row("unrelated", 1, "Amparo"),
        ))
        val tasks = listOf(
            "paro" to sepe, "prestació d’atur" to sepe, "langabezia‑prestazioa" to sepe,
            "employment history" to importass, "vida laboral" to importass, "lan‐bizitza" to importass,
            "os meus expedientes" to folder,
        )
        val random = Random(470214)
        repeat(160) {
            val (task, destination) = tasks.random(random)
            val (open, close) = listOf("¿" to "?", "«" to "»", "“" to "”", "¡" to "!", "\"" to "\"").random(random)
            val query = "$open $task $close"
            val result = index.find(query, random.nextInt(2))
            assertEquals(query, listOf(destination), result)
            assertEquals(result, index.find(canonicalCatalogSearch(query), null))
            assertTrue(index.find(query, null) { it != destination }.isEmpty())
            assertTrue(index.find("$open$task desconocido$close", null).isEmpty())
        }
        for (query in listOf("¿par?", "xparox", "https://example.invalid/?q=paro", "sede.example.es/paro")) {
            assertTrue(query, index.find(query, null).isEmpty())
        }
    }

    @Test fun publicIndexDoesNotCacheQueryResultsOrMutableFilterState() {
        val index = CatalogSearchIndex(listOf(row("one"), row("two")))
        var allowed = setOf("one")
        assertEquals(listOf("one"), index.find("", null) { it in allowed })
        allowed = setOf("two")
        assertEquals(listOf("two"), index.find("", null) { it in allowed })
        assertEquals(listOf("one", "two"), index.find("", null))
    }

    @Test fun constructionSnapshotsSearchFieldsWithoutGrantingMutableCallerChanges() {
        val fields = mutableListOf("Original")
        val rows = mutableListOf(CatalogSearchIndex.Row("one", 0, "one", fields, "one"))
        val index = CatalogSearchIndex(rows)
        fields[0] = "Modified"; rows.clear()
        assertEquals(listOf("one"), index.find("original", null))
        assertTrue(index.find("modified", null).isEmpty())
    }

    @Test fun duplicateIdsAreRejectedAndEmptyIndexesStayEmpty() {
        assertThrows(IllegalArgumentException::class.java) { CatalogSearchIndex(listOf(row("same"), row("same", 1))) }
        val empty = CatalogSearchIndex<String>(emptyList())
        assertTrue(empty.find("", null).isEmpty()); assertTrue(empty.find("query", 12).isEmpty())
    }

    @Test fun repeatedConcurrentLookupsNeverShareAMutableCollatorOrResultList() {
        val index = CatalogSearchIndex((0 until 183).map { row("id-$it", it % 20, "Nombre $it", "Firma") })
        val expected = (0..19).associateWith { index.find("firma", it) }
        val pool = Executors.newFixedThreadPool(4)
        try {
            val tasks = (0 until 160).map { n -> Callable { index.find("firma", n % 20) == expected[n % 20] } }
            assertTrue(pool.invokeAll(tasks).all { it.get() })
        } finally { pool.shutdownNow() }
    }

    @Test fun combiningMarksAndLocaleIndependentCaseArePreserved() {
        val index = CatalogSearchIndex(listOf(row("es", 0, "Renovación Cádiz"), row("composed", 0, "Cata\u0301logo")))
        assertEquals(listOf("es"), index.find("RENOVACION CADIZ", null))
        assertEquals(listOf("composed"), index.find("catalogo", null))
    }

    @Test fun pastedAddressesUseOnlyTheExactBundledHostIncludingDelegatedAndSharedHosts() {
        val aeat = portal("aeat-sede", "AEAT", AEAT_HOST)
        val dgt = portal("dgt-sede", "Sede electrónica de la DGT", DGT_HOST)
        val shared = portal("aeat-other", "Z Oficina", AEAT_HOST, PortalRegionCode.ANDALUSIA)
        val delegated = portal("delegated", "B Oficina", DGT_HOST).copy(destinationUrl = aeat.entryUrl)
        val decoy = portal("decoy", AEAT_HOST, DGT_HOST)
        val index = portalIndex(listOf(aeat, dgt, shared, delegated, decoy))
        val nationalFirst = listOf(aeat, delegated, shared)
        for (query in listOf(
            "https://$AEAT_HOST/Sede/procedimientoini/G413.shtml?foo=1#section",
            "HTTP://user:pass@$AEAT_HOST:8080/path?host=$DGT_HOST",
            " https://${AEAT_HOST.uppercase(Locale.ROOT)}./path ",
            AEAT_HOST.uppercase(Locale.ROOT) + ".",
            AEAT_HOST,
        )) {
            assertEquals(query, nationalFirst, index.find(query, null))
            assertEquals(query, nationalFirst, index.find(canonicalCatalogSearch(query), null))
            assertEquals(query, listOf(shared, aeat, delegated), index.find(query, PortalRegionCode.ANDALUSIA.ordinal))
            assertEquals(query, listOf(shared), index.find(query, null) { it.regionCode == PortalRegionCode.ANDALUSIA })
        }
        assertEquals(listOf(delegated, decoy, dgt), index.find(DGT_HOST, null))
        for (query in listOf(
            "agenciatributaria.gob.es", "$AEAT_HOST.example", "https://$AEAT_HOST@example.org/",
            "https://example.org/$AEAT_HOST?host=$AEAT_HOST", "https://$AEAT_HOST/bad path",
            "https://$AEAT_HOST/%ZZ", "https://$AEAT_HOST:99999/", "https://", "ftp://$AEAT_HOST/",
            "https:$AEAT_HOST", "sede..agenciatributaria.gob.es",
        )) {
            assertTrue(query, index.find(query, null).isEmpty())
            assertTrue(query, index.find(canonicalCatalogSearch(query), null).isEmpty())
        }
        assertEquals("https://$AEAT_HOST", canonicalCatalogSearch("https://user:secret@$AEAT_HOST/a?q=private#f"))
        assertEquals(5, index.find("  \t", null).size)
    }

    @Test fun schemeLessAddressesMatchLeadingAuthorityWithoutFoldingOrSearchingTheirSuffix() {
        val aeat = portal("aeat", "Agencia Tributaria", AEAT_HOST)
        val social = portal("social", "Seguridad Social", "sede.seg-social.gob.es")
        val decoy = portal("decoy", "$AEAT_HOST/Sede?foo=1", DGT_HOST)
        val index = portalIndex(listOf(aeat, social, decoy))
        for (query in listOf(
            "$AEAT_HOST/", "$AEAT_HOST/Sede?foo=1", "  $AEAT_HOST?foo=1  ",
            "$AEAT_HOST#top", "$AEAT_HOST:443/path#frag", "$AEAT_HOST?next=https://$DGT_HOST/",
            "${AEAT_HOST.uppercase(Locale.ROOT)}.:443/",
        )) {
            assertEquals(query, listOf(aeat), index.find(query, null))
            assertEquals("https://$AEAT_HOST", canonicalCatalogSearch(query))
        }
        assertEquals(listOf(social), index.find("sede.seg-social.gob.es:443/wps/portal#top", null))
        for (query in listOf(
            "séde.agenciatributaria.gob.es/Sede?foo=1", "se\u0301de.agenciatributaria.gob.es:443/",
            "ſede.agenciatributaria.gob.es/", "sede..agenciatributaria.gob.es/",
            "-sede.agenciatributaria.gob.es/", "$AEAT_HOST:65536/path",
            "$AEAT_HOST:abc/path", "$AEAT_HOST:/path",
        )) {
            assertTrue(query, index.find(query, null).isEmpty())
            assertEquals(query, "https://", canonicalCatalogSearch(query))
            assertTrue(query, index.find(canonicalCatalogSearch(query), null).isEmpty())
        }
        // Ordinary text retains substring matching, with the exact name ranked first.
        // The decoy is excluded only by address/host queries, not by free text.
        val textQuery = "AGENCIA TRIBUTARIA"
        assertEquals(listOf(aeat, decoy), index.find(textQuery, null))
        assertEquals(listOf(aeat, decoy), index.find(canonicalCatalogSearch(textQuery), null))
        assertEquals("agencia tributaria / sede", canonicalCatalogSearch("Agéncia Tributaria / sede"))
        assertEquals("registro/cadiz", canonicalCatalogSearch("Registro/Cádiz"))
        assertEquals("$AEAT_HOST: oficina", canonicalCatalogSearch("$AEAT_HOST: oficina"))
    }

    @Test fun pastedAddressRejectsZeroPortAndInteriorWhitespaceWithoutChangingTextSearch() {
        val item = portal("dgt", "Sede electrónica Cádiz", DGT_HOST)
        val index = portalIndex(listOf(item))
        for (prefix in listOf("", "https://")) {
            for (suffix in listOf(":0/path", "/bad path", "?q=bad\tpath", "#bad\u00a0path")) {
                val query = "$prefix$DGT_HOST$suffix"
                assertTrue(query, index.find(query, null).isEmpty())
                assertEquals(query, "https://", canonicalCatalogSearch(query))
                assertTrue(query, index.find(canonicalCatalogSearch(query), null).isEmpty())
            }
            for (suffix in listOf("/path", ":1/path", ":65535/path", "/bad%20path")) {
                val query = "  $prefix$DGT_HOST$suffix  "
                assertEquals(query, listOf(item), index.find(query, null))
                assertEquals(query, "https://$DGT_HOST", canonicalCatalogSearch(query))
            }
        }
        assertEquals(listOf(item), index.find("  SEDE\tELECTRÓNICA Cádiz  ", null))
    }

    @Test fun seededSchemeLessAuthorityVariantsMatchBundledHostsAndCanonicalKeys() {
        val random = Random(220506)
        val hosts = listOf(AEAT_HOST, DGT_HOST, "sede.seg-social.gob.es")
        val items = hosts.mapIndexed { n, host -> portal("id-$n", "Portal $n", host) }
        val index = portalIndex(items)
        repeat(500) { case ->
            val host = hosts.random(random)
            val spelling = if (random.nextBoolean()) host.uppercase(Locale.ROOT) else host
            val root = if (random.nextBoolean()) "$spelling." else spelling
            val port = if (random.nextBoolean()) ":${random.nextInt(1, 65536)}" else ""
            val suffix = listOf("", "/", "/p/${random.nextInt()}", "?q=$case", "#f$case",
                "/path?q=https://${hosts.random(random)}/#f$case").random(random)
            val query = " \t$root$port$suffix "
            val expected = items.filter { it.entryUrl.host == host }
            assertEquals("case $case / $query", expected, index.find(query, null))
            val canonical = canonicalCatalogSearch(query)
            assertEquals("https://$host", canonical)
            assertEquals(canonical, canonicalCatalogSearch(canonical))
            assertEquals(expected, index.find(canonical, null))
        }
    }

    @Test fun addressSpellingNeverUsesAccentFoldingButOrdinaryTextStillDoes() {
        val item = portal("dgt", "Sede electrónica Cádiz", DGT_HOST)
        val decoy = portal("decoy", DGT_HOST, AEAT_HOST)
        val index = portalIndex(listOf(item, decoy))
        for (query in listOf("séde.dgt.gob.es", "se\u0301de.dgt.gob.es.", "https://séde.dgt.gob.es/",
            "ſede.dgt.gob.es", "sede.dgt.gob.es..")) {
            assertTrue(query, index.find(query, null).isEmpty())
            val canonical = canonicalCatalogSearch(query)
            assertTrue(query, index.find(canonical, null).isEmpty())
            assertEquals(canonical, canonicalCatalogSearch(canonical))
        }
        assertEquals(listOf(item), index.find("SEDE.DGT.GOB.ES.", null))
        assertEquals("https://$DGT_HOST", canonicalCatalogSearch("SEDE.DGT.GOB.ES."))
        assertEquals(listOf(item), index.find("SEDE ELECTRONICA CADIZ", null))
        assertEquals(listOf(item), index.find(canonicalCatalogSearch("SÉDE ELECTRÓNICA CÁDIZ"), null))
    }

    @Test fun exactNormalizedNamesAndIdsRankBeforePartialRowsWithoutLosingRegionOrAliasOrder() {
        val index = CatalogSearchIndex(listOf(
            row("partial", 1, "A Cádiz oficina"),
            row("national", 0, "Cádiz"),
            row("regional", 1, "CA\u0301DIZ"),
            row("cadiz-id", 0, "Z Oficina"),
            row("contains-id", 1, "A cadiz-id oficina"),
            row("age-sepe-sede-directa", 0, "SEPE"),
            row("exact-paro", 1, "Páro"),
            row("incidental", 1, "Amparo"),
        ))
        assertEquals(listOf("regional", "national", "contains-id", "partial"), index.find(" CÁDIZ ", 1))
        assertEquals(listOf("cadiz-id", "contains-id"), index.find("CADIZ-ID", 1))
        assertEquals(listOf("exact-paro", "age-sepe-sede-directa", "incidental"), index.find("paro", 1))
        assertEquals(listOf("regional", "contains-id", "partial"), index.find("cadiz", 1) { it != "national" })
        val spaced = CatalogSearchIndex(listOf(row("one", 0, "Sede  electrónica"), row("two", 0, "A sede electrónica")))
        assertEquals(listOf("one", "two"), spaced.find("SEDE\u00a0ELECTRÓNICA", null))
    }

    @Test fun seededExactTextAndHostTiersMatchIndependentOracleIn500Cases() {
        val random = Random(2205)
        val names = listOf("Cádiz", "Árbol", "A Cádiz oficina", "Zorro", "Páro", "Amparo", "Sede electrónica")
        val regions = listOf(PortalRegionCode.SPAIN, PortalRegionCode.ANDALUSIA, PortalRegionCode.MADRID)
        val hosts = listOf(AEAT_HOST, DGT_HOST, "portal.seg-social.gob.es")
        val collator = Collator.getInstance(Locale.forLanguageTag("es-ES")).apply { strength = Collator.PRIMARY }
        repeat(500) { case ->
            val items = List(18) { n ->
                portal(
                    if (n == 0) "age-sepe-sede-directa" else "id-$n",
                    names.random(random), hosts.random(random), regions.random(random),
                ).copy(destinationUrl = URI("https://${hosts.random(random)}/"),
                    organization = listOf("Agencia Cádiz", "Oficina", "Páro").random(random),
                    territory = listOf("Madrid", "Árbol", "Galicia").random(random),
                    purpose = listOf("Registro", "Sede electrónica", "Cita previa").random(random),
                )
            }
            val selected = (regions.map { it.ordinal } + listOf(null, 99)).random(random)
            val allowed = items.filter { random.nextBoolean() }.map { it.portalId }.toSet()
            val target = items.random(random)
            val host = hosts.random(random)
            val kind = random.nextInt(11)
            val query = when (kind) {
                0 -> target.displayName.uppercase(Locale.ROOT)
                1 -> target.portalId.value.uppercase(Locale.ROOT)
                2 -> "cadiz"
                3 -> "paro"
                4 -> host.uppercase(Locale.ROOT) + "."
                5 -> "https://user:pw@$host/a?q=$AEAT_HOST#f"
                6 -> "https://$host.invalid/"
                7 -> "se\u0301de.dgt.gob.es"
                8 -> "registro madrid"
                9 -> "agencia cádiz"
                else -> " \t"
            }
            val text = referenceKey(query.trim()).replace(Regex("\\s+"), " ")
            val tiers = items.mapNotNull { item ->
                if (item.portalId !in allowed) return@mapNotNull null
                val tier = when (kind) {
                    4, 5 -> if (host == item.entryUrl.host || host == item.destinationUrl.host) 0 else null
                    6, 7 -> null
                    else -> referenceTextTier(item, text)
                }
                tier?.let { item to it }
            }
            val expected = tiers.sortedWith(
                compareBy<Pair<PortalCatalogItem, Int>>({ it.second }, {
                    if (selected != 0 && it.first.regionCode.ordinal == selected) -1 else it.first.regionCode.ordinal
                }).thenComparator { a, b ->
                    collator.compare(a.first.displayName, b.first.displayName)
                        .takeIf { it != 0 } ?: a.first.portalId.value.compareTo(b.first.portalId.value)
                },
            ).map { it.first }
            val index = portalIndex(items)
            val actual = index.find(query, selected) { it.portalId in allowed }
            assertEquals("case $case / $query", expected, actual)
            assertEquals(actual, index.find(canonicalCatalogSearch(query), selected) { it.portalId in allowed })
            assertEquals(actual.size, actual.map { it.portalId }.distinct().size)
            assertTrue(actual.all { it.portalId in allowed })
        }
    }

    private fun referenceTextTier(item: PortalCatalogItem, text: String): Int? {
        val name = referenceKey(item.displayName)
        if (text.isEmpty()) return 2
        if (text == name || text == item.portalId.value) return 0
        val fields = listOf(name, item.organization, item.territory, item.purpose).map(::referenceKey)
        if (text == "paro" && text in fields) return 0
        if (text == "paro" && item.portalId.value == "age-sepe-sede-directa") return 1
        return if (text.split(' ').all { token -> fields.any { token in it } }) 2 else null
    }

    private fun portalIndex(items: List<PortalCatalogItem>) = CatalogSearchIndex(items.map {
        CatalogSearchIndex.Row(it.portalId.value, it.regionCode.ordinal, it.displayName,
            listOf(it.displayName, it.organization, it.territory, it.purpose), it)
    })

    private fun portal(
        id: String, name: String, host: String, region: PortalRegionCode = PortalRegionCode.SPAIN,
    ) = PortalCatalogItem(
        portalId = PortalId(id),
        profileId = null,
        displayName = name,
        organization = "",
        territory = "",
        governmentLevel = PortalGovernmentLevel.STATE,
        purpose = "",
        observedMechanisms = emptySet(),
        observedSignatureFormats = emptySet(),
        capabilities = emptySet(),
        signatureFormats = emptySet(),
        catalogStatus = PublicCatalogStatus.CATALOGED,
        inventoryStatus = PortalInventoryStatus.BROWSE_ONLY,
        limitations = "",
        supportStatus = PortalSupportStatus.BROWSE_ONLY,
        entryUrl = URI("https://$host/"),
        isEnabled = true,
        regionCode = region,
    )

    private companion object {
        const val AEAT_HOST = "sede.agenciatributaria.gob.es"
        const val DGT_HOST = "sede.dgt.gob.es"
    }

}
