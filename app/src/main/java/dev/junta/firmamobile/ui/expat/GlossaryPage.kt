package dev.junta.firmamobile.ui.expat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaMutedInk

internal sealed interface PortalReadResult {
    data object Manual : PortalReadResult
    data object Unavailable : PortalReadResult
    class Matches(val ids: List<Int>) : PortalReadResult
}

internal class GlossaryPage(
    val initialLanguage: GlossaryLanguage,
    val result: PortalReadResult,
    val request: (GlossaryLanguage) -> Unit,
) {
    fun entries(glossary: ExpatGlossary): List<GlossaryEntry> =
        (result as? PortalReadResult.Matches)?.ids.orEmpty().mapNotNull { glossary.entries.getOrNull(it - 1) }
}

@Composable
internal fun GlossaryIntro(copy: PortalCopy, page: GlossaryPage?, language: GlossaryLanguage, browse: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        if (page?.result is PortalReadResult.Matches && page.result.ids.isNotEmpty()) {
            Text(copy[PortalLabel.PAGE_TITLE], style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() })
            TextButton(onClick = browse, modifier = Modifier.testTag("expat-browse")) {
                Text(copy[PortalLabel.BROWSE])
            }
        } else {
            Text(copy[PortalLabel.TITLE], style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() })
            if (page != null) PageReadAction(copy, page, language)
            Text(copy[PortalLabel.SEARCH], color = JuntaInk)
            Text(copy[PortalLabel.SENSITIVE], color = JuntaMutedInk)
            Text(copy[PortalLabel.DESCRIPTION], color = JuntaMutedInk)
        }
    }
}

@Composable
private fun PageReadAction(copy: PortalCopy, page: GlossaryPage, language: GlossaryLanguage) {
    val notice = when (page.result) {
        PortalReadResult.Manual -> null
        PortalReadResult.Unavailable -> PortalLabel.SCAN_UNAVAILABLE
        is PortalReadResult.Matches -> PortalLabel.NO_VISIBLE_MATCHES
    }
    if (notice != null) {
        Text(copy[notice], color = JuntaInk, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
    Button(
        onClick = { page.request(language) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("expat-explain"),
    ) { Text(copy[PortalLabel.SCAN]) }
    Text(copy[PortalLabel.PRIVACY], color = JuntaMutedInk)
}
