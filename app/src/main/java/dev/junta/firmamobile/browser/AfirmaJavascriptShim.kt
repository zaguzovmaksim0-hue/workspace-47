package dev.junta.firmamobile.browser

import android.content.Context
import dev.junta.firmamobile.BuildConfig
import dev.junta.firmamobile.profile.ShimFeature
import java.io.InputStream
import java.io.InputStreamReader

internal data class AfirmaShimCompatibilityFlags(
    val ugr: Boolean = false,
    val cantabria: Boolean = false,
    val jccm: Boolean = false,
    val jccmRegistro: Boolean = false,
    val sevillaAtse: Boolean = false,
    val airef: Boolean = false,
    val cdti: Boolean = false,
    val policia: Boolean = false,
    val granCanaria: Boolean = false,
    val fuerteventura: Boolean = false,
    val canarias: Boolean = false,
    val aemet: Boolean = false,
    val mineco: Boolean = false,
    val melillaBatch: Boolean = false,
    val lugoBatch: Boolean = false,
    val caibBatch: Boolean = false,
    val isciiiCertificateSelection: Boolean = false,
    val valenciaCertificateSelection: Boolean = false,
    val xuntaGalicia: Boolean = false,
    val euskadiClientAuthPost: Boolean = false,
    val acceda: Boolean = false,
    val badajoz: Boolean = false,
) {
    companion object {
        private val FEATURE_FLAG_UPDATERS: Map<
            ShimFeature,
            AfirmaShimCompatibilityFlags.() -> AfirmaShimCompatibilityFlags,
            > = mapOf(
            ShimFeature.UGR_LOGIN to { copy(ugr = true) },
            ShimFeature.CANTABRIA_LOGIN to { copy(cantabria = true) },
            ShimFeature.JCCM_PROBE to { copy(jccm = true) },
            ShimFeature.JCCM_REGISTRO to { copy(jccmRegistro = true) },
            ShimFeature.SEVILLA_ATSE to { copy(sevillaAtse = true) },
            ShimFeature.AIREF_SIGN to { copy(airef = true) },
            ShimFeature.CDTI_SIGN to { copy(cdti = true) },
            ShimFeature.POLICIA_SIGN to { copy(policia = true) },
            ShimFeature.GRAN_CANARIA_SIGN to { copy(granCanaria = true) },
            ShimFeature.FUERTEVENTURA_SIGN to { copy(fuerteventura = true) },
            ShimFeature.CANARIAS_LOGIN to { copy(canarias = true) },
            ShimFeature.AEMET_LOGIN to { copy(aemet = true) },
            ShimFeature.MINECO_SIGN to { copy(mineco = true) },
            ShimFeature.ACCEDA_SIGN to { copy(acceda = true) },
            ShimFeature.BADAJOZ_SIGN to { copy(badajoz = true) },
            ShimFeature.ISCIII_SELECTION to { copy(isciiiCertificateSelection = true) },
            ShimFeature.VALENCIA_SELECTION to { copy(valenciaCertificateSelection = true) },
            ShimFeature.XUNTA_SIGN_SELECTION to { copy(xuntaGalicia = true) },
            ShimFeature.EUSKADI_CLIENT_AUTH_POST to { copy(euskadiClientAuthPost = true) },
            ShimFeature.STA_JSON_BATCH to { copy(melillaBatch = true) },
            ShimFeature.LUGO_XML_BATCH to { copy(lugoBatch = true) },
            ShimFeature.CAIB_PORTAFIB_BATCH to { copy(caibBatch = true) },
        )

        internal fun fromFeatures(features: Set<ShimFeature>): AfirmaShimCompatibilityFlags =
            features.fold(AfirmaShimCompatibilityFlags()) { flags, feature ->
                FEATURE_FLAG_UPDATERS.getValue(feature)(flags)
            }
    }
}

object AfirmaJavascriptShim {
    const val MAX_SCRIPT_CHARS = 96 * 1024

    fun load(context: Context): String = load(
        context,
        MiniAppletBridgeMode.FUNCTIONAL,
        BuildConfig.ALLOW_QA_PROFILES,
    )

    internal fun load(
        context: Context,
        mode: MiniAppletBridgeMode,
        qaDiagnosticsEnabled: Boolean = BuildConfig.ALLOW_QA_PROFILES,
        flags: AfirmaShimCompatibilityFlags = AfirmaShimCompatibilityFlags(),
        staBatchOrigin: String = MelillaBatchBridgeAdapter.SOURCE_ORIGIN,
    ): String {
        val configuration = AfirmaJavascriptShimConfiguration(mode, qaDiagnosticsEnabled, flags, staBatchOrigin)
        return scriptCache.getOrAssemble(configuration) {
            AfirmaJavascriptShimAssembler.readFragmentsAndAssemble(configuration) { fragment ->
                StaticBridgeJavascript.fragment(context.resources, fragment).reader()
            }
        }
    }

    /** Popup-specific names are applied after cache lookup and never retained. */
    internal fun forBridgeName(script: String, bridgeName: String): String =
        if (bridgeName == WebMessageBridge.BRIDGE_NAME) {
            script
        } else {
            script.replace("window.${WebMessageBridge.BRIDGE_NAME}", "window.$bridgeName")
        }

    private val scriptCache = AfirmaShimScriptCache()

    /** Decoder defaults to REPORT: a corrupt packaged fragment must not silently change its script. */
    internal fun strictUtf8Reader(input: InputStream) = InputStreamReader(input, Charsets.UTF_8.newDecoder()).buffered()
}

enum class MiniAppletBridgeMode {
    FUNCTIONAL,
    OBSERVATION,
}
