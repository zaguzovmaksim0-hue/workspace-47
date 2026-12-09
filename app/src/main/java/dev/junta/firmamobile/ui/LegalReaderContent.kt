package dev.junta.firmamobile.ui

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.theme.JuntaHairline
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaMutedInk
import dev.junta.firmamobile.ui.theme.JuntaTeal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

@Composable
internal fun ColumnScope.legalDocumentReader(
    selected: LegalDocument,
    context: Context,
    loadError: String,
    documentSource: suspend (Context, String, String) -> String,
) {
    val content by produceState<String?>(null, selected.asset, loadError) {
        value = withContext(Dispatchers.IO) {
            documentSource(context, selected.asset, loadError)
        }
    }
    val chunks = remember(content) { content?.let(::legalTextChunks).orEmpty() }
    legalDocumentContent(selected.localizedTitle(), content, chunks)
}

@Composable
internal fun ColumnScope.legalLicenseReader(
    context: Context,
    state: LazyListState,
    onSelect: (LegalDocument) -> Unit,
) {
    val documents by produceState<List<LegalDocument>?>(null) {
        value = withContext(Dispatchers.IO) {
            readLegalDocuments(context)
        }
    }
    legalLicenseList(documents, state, onSelect)
}

private fun readLegalDocuments(context: Context): List<LegalDocument> =
    runCatching {
        val data = context.assets.open("legal/documents.json").bufferedReader().use { it.readText() }
        val array = JSONArray(data)
        List(array.length()) { i ->
            val item = array.getJSONObject(i)
            LegalDocument(item.getString("title"), item.getString("asset")).also {
                require(validLegalAsset(it.asset))
            }
        }
    }.getOrElse { emptyList() }

@Composable
private fun legalLoading() {
    val label = stringResource(R.string.local_signing_loading)
    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(
            modifier = Modifier.testTag("legal-loading").semantics {
                contentDescription = label
                liveRegion = LiveRegionMode.Polite
            },
            color = JuntaTeal,
        )
    }
}

@Composable
private fun ColumnScope.legalDocumentContent(title: String, content: String?, chunks: List<String>) {
    LazyColumn(
        Modifier.weight(1f).testTag("legal-document-text"),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                text = AnnotatedString(title),
                color = JuntaInk,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.fillMaxWidth().testTag("legal-document-title").semantics { heading() },
            )
        }
        if (content == null) {
            item { legalLoading() }
        } else {
            items(chunks.size) { index ->
                Text(
                    chunks[index],
                    color = JuntaInk,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.testTag("legal-document-chunk-$index"),
                )
            }
        }
    }
}

@Composable
private fun ColumnScope.legalLicenseList(
    list: List<LegalDocument>?,
    state: LazyListState,
    onSelect: (LegalDocument) -> Unit,
) {
    if (list == null) legalLoading()
    else if (list.isEmpty()) {
        Text(stringResource(R.string.legal_load_error), color = JuntaMutedInk, modifier = Modifier.padding(20.dp))
    } else LazyColumn(
        Modifier.weight(1f).testTag("legal-license-list"), state = state,
        contentPadding = PaddingValues(vertical = 8.dp),
    ) {
        items(list, key = { it.asset }) { item ->
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                    .clickable(role = Role.Button) { onSelect(item) }
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    item.localizedTitle(), modifier = Modifier.weight(1f).padding(end = 12.dp),
                    color = JuntaInk, style = MaterialTheme.typography.bodyLarge,
                )
                Icon(painterResource(R.drawable.ic_ui_chevron_right), contentDescription = null,
                    tint = JuntaMutedInk, modifier = Modifier.size(20.dp))
            }
            HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = JuntaHairline)
        }
    }
}
