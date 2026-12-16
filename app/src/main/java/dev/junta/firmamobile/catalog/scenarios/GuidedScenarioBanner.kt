package dev.junta.firmamobile.catalog.scenarios

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.catalog.search.CatalogTopic
import dev.junta.firmamobile.ui.AccessibleConsentDialog
import dev.junta.firmamobile.ui.ConsentActionLabel
import dev.junta.firmamobile.ui.consentActionModifier
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaPaper
import dev.junta.firmamobile.ui.theme.cobrePress
import java.net.URI

/** Guides never navigate by themselves. The existing public-address path owns all launches. */
@Composable
internal fun ScenarioPicker(topic: CatalogTopic?, open: (URI) -> Unit, poster: Boolean = false) {
    var expanded by remember(topic) { mutableStateOf(false) }
    var chosen by remember(topic) { mutableStateOf<GuidedScenario?>(null) }
    val options = GuidedScenarioCatalog.all.filter { topic == null || it.category.topic == topic }
    if (options.isEmpty()) return
    val target = Modifier.heightIn(min = 48.dp).testTag("catalog-guided-scenarios")
    if (poster) {
        ScenarioPoster(target) { expanded = true }
    } else {
        TextButton(onClick = { expanded = true }, modifier = target.cobrePress()) {
            Text(stringResource(R.string.v15_portal_guides), color = Firma.accentText)
        }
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
        containerColor = JuntaPaper,
        shape = RoundedCornerShape(26.dp),
        title = { Text(stringResource(chosen?.title ?: R.string.v15_portal_guides), color = JuntaInk) },
        text = {
            if (chosen == null) {
                options.forEach { scenario ->
                    TextButton(
                        onClick = { select(scenario) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).cobrePress()
                            .testTag("scenario-" + scenario.id.value),
                        colors = ButtonDefaults.textButtonColors(containerColor = Firma.surface),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Text(stringResource(scenario.title), Modifier.weight(1f), color = JuntaInk)
                        Icon(painterResource(R.drawable.ic_ui_chevron_right), null, Modifier.size(20.dp))
                    }
                }
            } else {
                ScenarioSteps(chosen)
            }
        },
        confirmButton = {
            if (chosen != null && open != null) {
                Button(
                    onClick = {
                        onDismiss()
                        open(chosen.officialUrl)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Firma.keyOrange, contentColor = Firma.keyOrangeInk,
                    ),
                    modifier = consentActionModifier(Modifier.cobrePress().testTag("scenario-open")),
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
    Column(verticalArrangement = Arrangement.spacedBy(17.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_ui_globe), null, Modifier.size(20.dp), tint = Firma.accentText)
            Text(scenario.officialUrl.host, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
        }
        Text(stringResource(scenario.summary), style = MaterialTheme.typography.bodyMedium)
        scenario.steps.forEachIndexed { index, step ->
            ScenarioStep(index + 1, stringResource(step))
        }
    }
}

@Composable
private fun ScenarioStep(number: Int, instruction: String) {
    val spoken = stringResource(R.string.v15_portal_step, number, instruction)
    Row(
        Modifier.fillMaxWidth().clearAndSetSemantics { text = AnnotatedString(spoken) },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.sizeIn(minWidth = 31.dp, minHeight = 31.dp).background(Firma.accentSoft, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                number.toString(),
                Modifier.padding(4.dp),
                color = Firma.accentText,
                style = MaterialTheme.typography.labelLarge,
            )
        }
        Text(instruction, Modifier.weight(1f), color = JuntaInk, style = MaterialTheme.typography.bodyMedium)
    }
}
