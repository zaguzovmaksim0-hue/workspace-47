package dev.junta.firmamobile.catalog

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.JuntaElevatedPanel
import dev.junta.firmamobile.ui.JuntaFieldShape
import dev.junta.firmamobile.ui.JuntaPrimaryButton
import dev.junta.firmamobile.ui.theme.JuntaInk

private const val LARGE_ADDRESS_FONT_SCALE = 1.3f

/** Small inline component, never a modal address dialog. */
@Composable
internal fun CatalogAddressCard(
    state: CatalogAddressInput,
    onEdit: (String) -> Unit,
    onPaste: () -> Unit,
    onClear: () -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    JuntaElevatedPanel(modifier = modifier, testTag = "catalog-address-card") {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(R.string.catalog_address_title),
                color = JuntaInk,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.fillMaxWidth().semantics { heading() },
            )
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val availableWidth = maxWidth
                val separateActions = availableWidth < 360.dp ||
                    LocalDensity.current.fontScale >= LARGE_ADDRESS_FONT_SCALE
                Column {
                    CatalogAddressField(state, onEdit, onSubmit, trailing = if (separateActions) null else {
                        { AddressEditAction(state, onClear, onPaste) }
                    })
                    if (separateActions) AddressEditAction(state, onClear, onPaste)
                }
            }
            AddressOpenButton(state, onSubmit, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun CatalogAddressField(
    state: CatalogAddressInput,
    onEdit: (String) -> Unit,
    onSubmit: () -> Unit,
    trailing: (@Composable () -> Unit)?,
) {
    OutlinedTextField(
        value = state.text,
        onValueChange = onEdit,
        label = { Text(stringResource(R.string.catalog_address_label)) },
        singleLine = true,
        enabled = !state.opening,
        isError = state.error != null,
        shape = JuntaFieldShape,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false,
            keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go,
        ),
        keyboardActions = KeyboardActions(onGo = { onSubmit() }),
        modifier = Modifier.fillMaxWidth().testTag("public-web-address"),
        trailingIcon = trailing,
        supportingText = { AddressGuidance(state) },
    )
}

@Composable
private fun AddressEditAction(state: CatalogAddressInput, onClear: () -> Unit, onPaste: () -> Unit) {
    val touchTarget = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
    if (state.showClearAction) {
        IconButton(
            onClick = onClear,
            enabled = !state.opening,
            modifier = touchTarget.testTag("catalog-address-clear"),
        ) {
            Icon(painterResource(R.drawable.ic_ui_close), stringResource(R.string.catalog_address_clear))
        }
    } else {
        TextButton(
            onClick = onPaste,
            enabled = !state.opening,
            modifier = touchTarget.testTag("catalog-address-paste"),
        ) {
            Text(stringResource(R.string.catalog_address_paste), style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun AddressGuidance(state: CatalogAddressInput) {
    val error = state.error
    val host = state.hostPreview
    when {
        error != null -> Text(
            stringResource(error.messageRes),
            modifier = Modifier.fillMaxWidth()
                .testTag("catalog-address-error")
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
        host != null -> Text(
            stringResource(R.string.catalog_address_destination, host),
            softWrap = true,
            modifier = Modifier.fillMaxWidth().testTag("catalog-address-host"),
        )
        state.text.isEmpty() -> Text(
            stringResource(R.string.wave12_catalog_address_example, CatalogAddressInput.EXAMPLE_HOST),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun AddressOpenButton(state: CatalogAddressInput, onSubmit: () -> Unit, modifier: Modifier) {
    JuntaPrimaryButton(
        text = stringResource(if (state.opening) R.string.catalog_address_opening else R.string.catalog_open_site),
        onClick = onSubmit,
        enabled = state.canSubmit,
        modifier = modifier.testTag("public-web-open-confirm"),
    )
}

/** Access is only called by the explicit paste action. Never coerce content
 * URIs, open clipboard Intents or perform a background clipboard read. */
internal fun readCatalogClipboardText(context: Context): CharSequence? = try {
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    val clip = clipboard?.primaryClip
    if (clip == null || clip.itemCount != 1) null else {
        clip.getItemAt(0).text?.let { text ->
            // One excess character records a length failure without retaining
            // a large clipboard payload or opening its truncated prefix.
            text.subSequence(0, minOf(text.length, CatalogAddressInput.MAX_INPUT_CHARS + 1)).toString()
        }
    }
} catch (_: SecurityException) { null }
