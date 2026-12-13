package dev.junta.firmamobile.catalog.scenarios

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.catalog.search.CatalogTopic
import dev.junta.firmamobile.ui.AccessibleConsentDialog
import dev.junta.firmamobile.ui.ConsentActionLabel
import dev.junta.firmamobile.ui.consentActionModifier
import java.net.URI

/** Guides never navigate by themselves. The existing public-address path owns all launches. */
@Composable
internal fun ScenarioPicker(topic: CatalogTopic?, open: (URI) -> Unit) {
    var expanded by remember(topic) { mutableStateOf(false) }
    var chosen by remember(topic) { mutableStateOf<GuidedScenario?>(null) }
    val options = GuidedScenarioCatalog.all.filter { topic == null || it.category.topic == topic }
    if (options.isEmpty()) return
    TextButton(
        onClick = { expanded = true },
        modifier = Modifier.heightIn(min = 48.dp).testTag("catalog-guided-scenarios"),
    ) {
        Text(stringResource(R.string.v15_portal_guides))
    }
    if (expanded) {
        GuidedScenarioBanner(options, chosen, { chosen = it }, onDismiss = {
            chosen = null
            expanded = false
        }, open = open)
    }
}

@Composable
internal fun GuidedScenarioBanner(
    options: List<GuidedScenario>,
    chosen: GuidedScenario?,
    select: (GuidedScenario?) -> Unit,
    onDismiss: () -> Unit,
    open: ((URI) -> Unit)? = null,
) {
    AccessibleConsentDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(chosen?.title ?: R.string.v15_portal_guides)) },
        text = {
            if (chosen == null) {
                options.forEach { scenario ->
                    TextButton(
                        onClick = { select(scenario) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .testTag("scenario-" + scenario.id.value),
                    ) { Text(stringResource(scenario.title), Modifier.fillMaxWidth()) }
                }
            } else {
                ScenarioSteps(chosen)
            }
        },
        confirmButton = {
            if (chosen != null && open != null) {
                TextButton(
                    onClick = {
                        onDismiss()
                        open(chosen.officialUrl)
                    },
                    modifier = consentActionModifier(Modifier.testTag("scenario-open")),
                ) { ConsentActionLabel(stringResource(R.string.v15_portal_open)) }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = consentActionModifier()) {
                ConsentActionLabel(stringResource(R.string.close))
            }
        },
    )
}

@Composable
private fun ScenarioSteps(scenario: GuidedScenario) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(scenario.officialUrl.host, style = MaterialTheme.typography.labelLarge)
        Text(stringResource(scenario.summary), style = MaterialTheme.typography.bodyMedium)
        scenario.steps.forEachIndexed { index, step ->
            Text(stringResource(R.string.v15_portal_step, index + 1, stringResource(step)))
        }
    }
}
