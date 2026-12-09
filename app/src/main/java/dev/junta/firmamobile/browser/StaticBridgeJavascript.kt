package dev.junta.firmamobile.browser

import android.content.res.Resources
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.NativeAfirmaLimits

/**
 * Bounded LRU of immutable strings. The loader runs once for each successful miss, even
 * under concurrent calls; failures are never cached. Neither loaders nor owners are retained.
 */
internal class BoundedJavascriptCache<K : Any>(private val capacity: Int) {
    init {
        require(capacity > 0)
    }

    private val scripts = linkedMapOf<K, String>()

    @Synchronized
    fun getOrLoad(key: K, load: () -> String): String {
        val script = scripts.remove(key) ?: load()
        scripts[key] = script
        if (scripts.size > capacity) {
            scripts.remove(scripts.keys.first())
        }
        return script
    }

    @Synchronized
    fun size(): Int = scripts.size
}

/**
 * Only configuration-independent, unqualified packaged JS resources enter the raw cache.
 * There is room for every fragment plus relay and frame, so no valid resource is evicted.
 * Resources are used only on a miss and never stored. Decoder semantics are unchanged.
 */
internal object StaticBridgeJavascript {
    private val fragmentResourceIds = mapOf(
        AfirmaJavascriptShimFragment.BOOTSTRAP to R.raw.afirma_shim_bootstrap,
        AfirmaJavascriptShimFragment.CANTABRIA to R.raw.afirma_shim_cantabria,
        AfirmaJavascriptShimFragment.JCCM to R.raw.afirma_shim_jccm,
        AfirmaJavascriptShimFragment.JCCM_REGISTRO to R.raw.afirma_shim_jccm_registro,
        AfirmaJavascriptShimFragment.AIREF to R.raw.afirma_shim_airef,
        AfirmaJavascriptShimFragment.CDTI to R.raw.afirma_shim_cdti,
        AfirmaJavascriptShimFragment.POLICIA to R.raw.afirma_shim_policia,
        AfirmaJavascriptShimFragment.GRAN_CANARIA to R.raw.afirma_shim_gran_canaria,
        AfirmaJavascriptShimFragment.FUERTEVENTURA to R.raw.afirma_shim_fuerteventura,
        AfirmaJavascriptShimFragment.MINECO to R.raw.afirma_shim_mineco,
        AfirmaJavascriptShimFragment.CANARIAS to R.raw.afirma_shim_canarias,
        AfirmaJavascriptShimFragment.AEMET to R.raw.afirma_shim_aemet,
        AfirmaJavascriptShimFragment.XUNTA to R.raw.afirma_shim_xunta,
        AfirmaJavascriptShimFragment.ACCEDA to R.raw.afirma_shim_acceda,
        AfirmaJavascriptShimFragment.SEVILLA_ATSE to R.raw.afirma_shim_sevilla_atse,
        AfirmaJavascriptShimFragment.UGR to R.raw.afirma_shim_ugr,
        AfirmaJavascriptShimFragment.BADAJOZ to R.raw.afirma_shim_badajoz,
        AfirmaJavascriptShimFragment.ISCIII_SELECTION to R.raw.afirma_shim_isciii_selection,
        AfirmaJavascriptShimFragment.VALENCIA_SELECTION to R.raw.afirma_shim_valencia_selection,
        AfirmaJavascriptShimFragment.REQUEST_IDS to R.raw.afirma_shim_request_ids,
        AfirmaJavascriptShimFragment.EUSKADI_POST to R.raw.afirma_shim_euskadi_post,
        AfirmaJavascriptShimFragment.HANDLERS to R.raw.afirma_shim_handlers,
        AfirmaJavascriptShimFragment.MELILLA_BATCH to R.raw.afirma_shim_melilla_batch,
        AfirmaJavascriptShimFragment.LUGO_BATCH to R.raw.afirma_shim_lugo_batch,
        AfirmaJavascriptShimFragment.CAIB_BATCH to R.raw.afirma_shim_caib_batch,
        AfirmaJavascriptShimFragment.BATCH_RESULTS to R.raw.afirma_shim_batch_results,
        AfirmaJavascriptShimFragment.INSTALLATION to R.raw.afirma_shim_installation,
    )
    private val raw = BoundedJavascriptCache<Int>(fragmentResourceIds.size + 2)
    private val frameScript = BoundedJavascriptCache<Unit>(1)

    fun fragment(resources: Resources, fragment: AfirmaJavascriptShimFragment): String {
        val resourceId = fragmentResourceIds.getValue(fragment)
        return raw.getOrLoad(resourceId) {
            AfirmaJavascriptShimAssembler.readFragment(
                AfirmaJavascriptShim.strictUtf8Reader(resources.openRawResource(resourceId)),
            )
        }
    }

    fun relay(resources: Resources): String = raw.getOrLoad(R.raw.afirma_relay) {
        readUtf8(resources, R.raw.afirma_relay)
    }

    fun frame(resources: Resources): String = frameScript.getOrLoad(Unit) {
        val source = raw.getOrLoad(R.raw.afirma_frame) { readUtf8(resources, R.raw.afirma_frame) }
        "(" + source + ")(" + NativeAfirmaLimits.URI_CHARS + ");"
    }

    private fun readUtf8(resources: Resources, resourceId: Int): String =
        resources.openRawResource(resourceId).use { it.readBytes().toString(Charsets.UTF_8) }
}

/**
 * Cache exact, immutable configuration keys only for compile-time portal origins.
 * Arbitrary origins and per-attachment bridge names are never retained. Output is
 * produced by the unchanged assembler; no WebView, listener, permission or session
 * data is stored here. Runtime-generated JS document IDs are created per document.
 */
internal class AfirmaShimScriptCache {
    private val scripts = BoundedJavascriptCache<AfirmaJavascriptShimConfiguration>(MAX_ENTRIES)

    fun getOrAssemble(configuration: AfirmaJavascriptShimConfiguration, assemble: () -> String): String =
        if (configuration.staBatchOrigin in PACKAGED_ORIGINS) {
            scripts.getOrLoad(configuration, assemble)
        } else {
            assemble()
        }

    fun size(): Int = scripts.size()

    companion object {
        // At most 16 * MAX_SCRIPT_CHARS UTF-16 code units, plus small fixed keys.
        internal const val MAX_ENTRIES = 16

        private val PACKAGED_ORIGINS = setOf(
            MelillaBatchBridgeAdapter.SOURCE_ORIGIN,
            ExtremaduraBatchBridgeAdapter.SOURCE_ORIGIN,
            LaPalmaBatchBridgeAdapter.SOURCE_ORIGIN,
            HuescaBatchBridgeAdapter.SOURCE_ORIGIN,
            LugoBatchBridgeAdapter.SOURCE_ORIGIN,
            CaibBatchBridgeAdapter.SOURCE_ORIGIN,
            BurgosBatchBridgeAdapter.SOURCE_ORIGIN,
        )
    }
}
