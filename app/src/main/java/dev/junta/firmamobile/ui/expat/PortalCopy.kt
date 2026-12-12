package dev.junta.firmamobile.ui.expat

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import dev.junta.firmamobile.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Display text and static entries only. No page, user input or language choice is saved. */
internal class PortalCopy(val glossary: ExpatGlossary, val language: String) {
    operator fun get(key: PortalLabel): String = glossary.label(key, language)
}

@Composable
internal fun rememberPortalCopy(): PortalCopy? {
    val resources = LocalContext.current.applicationContext.resources
    val language = LocalConfiguration.current.locales[0].language
    val glossary by produceState<ExpatGlossary?>(null, resources) {
        value = withContext(Dispatchers.IO) { bundledGlossary(resources) }
    }
    return remember(glossary, language) { glossary?.let { PortalCopy(it, language) } }
}

private fun bundledGlossary(resources: Resources): ExpatGlossary? = try {
    ExpatGlossary.read(resources.openRawResource(R.raw.expat_egov_glossary_v1))
} catch (_: Resources.NotFoundException) {
    null
}
