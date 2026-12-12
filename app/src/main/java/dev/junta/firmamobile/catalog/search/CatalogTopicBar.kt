package dev.junta.firmamobile.catalog.search

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R

/** One row, no modal picker. Constrain each label to the viewport even at large type sizes. */
@Composable
internal fun CatalogTopicBar(facet: CatalogTopicFacet, onSelect: (CatalogTopic?) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val available = maxWidth
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (topic in CatalogTopic.entries) {
                CatalogTopicChip(
                    facet, topic, onSelect, modifier = Modifier.widthIn(max = available).heightIn(min = 48.dp),
                )
            }
        }
    }
}

@Composable
private fun CatalogTopicChip(
    facet: CatalogTopicFacet,
    topic: CatalogTopic,
    onSelect: (CatalogTopic?) -> Unit,
    modifier: Modifier,
) {
    val locale = LocalConfiguration.current.locales[0]
    val selected = facet.selected == topic
    val label = facet.label(topic, locale)
    val action = if (selected) facet.clearLabel(locale) else label
    FilterChip(
        selected = selected,
        onClick = { onSelect(facet.toggled(topic)) },
        label = { Text(label) },
        trailingIcon = if (selected) {
            {
                Icon(
                    painterResource(R.drawable.ic_ui_close),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }
        } else null,
        modifier = modifier.testTag("catalog-topic-${topic.key}").semantics { onClick(action, null) },
    )
}

@Composable
internal fun CatalogClearTopic(facet: CatalogTopicFacet, onSelect: (CatalogTopic?) -> Unit) {
    if (facet.selected == null) return
    TextButton(
        onClick = { onSelect(null) },
        modifier = Modifier.heightIn(min = 48.dp).testTag("catalog-remove-topic"),
    ) { Text(facet.clearLabel(LocalConfiguration.current.locales[0])) }
}
