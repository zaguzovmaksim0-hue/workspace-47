package dev.junta.firmamobile.ui.assistant

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R.string as S
import dev.junta.firmamobile.ui.theme.LocalFirmaColors
import dev.junta.firmamobile.ui.theme.cobrePress

private const val INLINE_CHOICES = 4
private const val MULTILINE_ROWS = 4

@Composable
internal fun AnswerField(field: InputField, value: String, update: (String) -> Unit) {
    val title = stringResource(field.label)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (field.kind == Entry.CHOICE) Choices(field, value, update) else Input(field, value, update)
    }
}

@Composable
private fun Input(field: InputField, value: String, update: (String) -> Unit) {
    val title = stringResource(field.label)
    val keyboard = when (field.kind) {
        Entry.COUNT -> KeyboardType.Number
        Entry.MONEY, Entry.RATE -> KeyboardType.Decimal
        Entry.SECRET, Entry.RECEIPT -> KeyboardType.Password
        else -> KeyboardType.Text
    }
    val mask = if (keyboard == KeyboardType.Password) PasswordVisualTransformation() else VisualTransformation.None
    val single = field.kind != Entry.RECEIPT && field.kind != Entry.HOLIDAYS
    var oversized by remember { mutableStateOf(false) }
    val invalid = oversized || (value.isNotEmpty() && !field.accepts(value))
    OutlinedTextField(
        value = value,
        onValueChange = {
            oversized = it.length > field.maxLength
            update(it)
        },
        isError = invalid,
        shape = RoundedCornerShape(16.dp),
        visualTransformation = mask,
        keyboardOptions = KeyboardOptions(
            autoCorrectEnabled = false, keyboardType = keyboard,
            imeAction = if (single) ImeAction.Done else ImeAction.Default,
        ),
        singleLine = single,
        maxLines = if (single) 1 else MULTILINE_ROWS,
        modifier = Modifier.fillMaxWidth().testTag("assistant-input-" + field.label).semantics {
            contentDescription = title
        },
    )
    if (field.kind == Entry.DATE) Muted(S.va_date_format)
    if (invalid) {
        val message = if (oversized) stringResource(S.va_too_long, field.maxLength) else stringResource(S.va_invalid)
        Text(message, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun Choices(field: InputField, value: String, update: (String) -> Unit) {
    val compact = field.options.size > INLINE_CHOICES
    var expanded by remember { mutableStateOf(false) }
    val selected = field.options.find { value == it.toString() }
    if (compact) {
        OutlinedButton(
            onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text(stringResource(selected ?: S.va_choose))
        }
    }
    if (expanded || !compact) {
        Column(Modifier.selectableGroup()) {
            field.options.forEach { option ->
                val colors = LocalFirmaColors.current
                val active = selected == option
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).cobrePress().clip(RoundedCornerShape(14.dp))
                        .background(if (active) colors.accentSoft else colors.surface)
                        .selectable(active, role = Role.RadioButton) {
                            update(option.toString())
                            expanded = false
                        }
                        .padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = active, onClick = null)
                    Text(stringResource(option))
                }
            }
        }
    }
}
