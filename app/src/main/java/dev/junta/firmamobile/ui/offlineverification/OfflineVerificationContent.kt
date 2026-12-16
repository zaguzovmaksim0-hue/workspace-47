package dev.junta.firmamobile.ui.offlineverification

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.docintel.DocumentIntelligenceSheet
import dev.junta.firmamobile.ui.shell.LocalReduceMotion
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaMutedInk
import dev.junta.firmamobile.ui.theme.cobrePress
import dev.junta.firmamobile.verification.OfflineDocumentSignature

@Suppress("FunctionNaming") // Unit-returning Compose UI follows the framework naming convention.
@Composable
internal fun OfflineVerificationContent(
    state: OfflineVerificationState,
    controller: OfflineVerificationController,
    onPickCms: () -> Unit,
    onPickOriginal: () -> Unit,
) {
    val presentation = OfflineVerificationPresentation.from(state)
    val scroll = rememberScrollState()
    LaunchedEffect(presentation?.let { state.verdictGeneration }) {
        if (presentation != null) scroll.scrollTo(0)
    }
    Column(
        modifier = Modifier.verticalScroll(scroll),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OfflineVerificationStage(state)
        if (state.busy) {
            TextButton(
                onClick = controller::cancel,
                modifier = Modifier.heightIn(min = 48.dp).testTag("offline-verification-cancel"),
            ) {
                Text(stringResource(R.string.offline_verification_cancel))
            }
        }
        if (presentation != null) {
            OfflineVerificationResult(
                presentation, onPickOriginal, controller::clearOriginal, state.picking == null && !state.busy,
            )
            SupplementalChecks(state, controller, presentation.isPdf)
        }
        OfflineVerificationInputs(state, onPickCms, onPickOriginal, controller::clearOriginal)
        AdditionalEvidenceInputs(state)
        if (presentation == null) {
            Text(
                text = stringResource(R.string.offline_verification_intro),
                style = MaterialTheme.typography.bodyMedium,
            )
            OfflineVerificationNote(stringResource(R.string.wave11_verdict_offline_note))
        }
        if (presentation != null && !presentation.needsOriginalRemoval) {
            TextButton(
                onClick = controller::verify,
                enabled = state.canVerify,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("offline-verification-verify"),
            ) {
                Text(
                    text = AnnotatedString(stringResource(R.string.wave20_offline_verify_again)),
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center,
                )
            }
        }
        if (!state.busy && (state.hasSelection || state.picking != null)) {
            TextButton(
                onClick = controller::cancel,
                modifier = Modifier.heightIn(min = 48.dp).testTag("offline-verification-cancel"),
            ) {
                Text(stringResource(R.string.offline_verification_cancel))
            }
        }
        OfflineVerificationDetails(showScope = presentation == null)
    }
}

@Suppress("FunctionNaming") // Unit-returning Compose UI follows the framework naming convention.
@Composable
private fun OfflineVerificationDetails(showScope: Boolean) {
    var visible by rememberSaveable { mutableStateOf(false) }
    val description = stringResource(if (visible) R.string.dv_expanded else R.string.dv_collapsed)
    TextButton(
        onClick = { visible = !visible },
        modifier = Modifier.heightIn(min = 48.dp).testTag("offline-verification-details").cobrePress()
            .semantics { stateDescription = description },
    ) {
        Text(
            stringResource(
                if (visible) R.string.more_information_hide else R.string.more_information_show,
            ),
        )
    }
    if (visible) {
        if (showScope) OfflineVerificationNote(stringResource(R.string.signature_verification_scope))
        OfflineVerificationNote(stringResource(R.string.signature_verification_limits))
        OfflineVerificationNote(stringResource(R.string.offline_verification_original_hint))
        OfflineVerificationNote(stringResource(R.string.offline_verification_cancellation_note))
    }
}

@Suppress("FunctionNaming") // Unit-returning Compose UI follows the framework naming convention.
@Composable
private fun OfflineVerificationNote(text: String) {
    Text(
        text = text,
        color = JuntaMutedInk,
        style = MaterialTheme.typography.bodySmall,
    )
}

@Suppress("FunctionNaming") // Unit-returning Compose UI follows the framework naming convention.
@Composable
private fun OfflineVerificationInputs(
    state: OfflineVerificationState,
    onPickCms: () -> Unit,
    onPickOriginal: () -> Unit,
    onClearOriginal: () -> Unit,
) {
    val cmsLabel = if (state.cmsSelected) {
        R.string.offline_verification_cms_selected
    } else {
        R.string.offline_verification_cms_missing
    }
    OfflineFileChoice(
        action = stringResource(
            if (state.cmsSelected) R.string.wave20_offline_choose_another else R.string.signature_verification_pick,
        ),
        status = stringResource(cmsLabel),
        selected = state.cmsSelected,
        enabled = state.picking == null && !state.busy,
        onClick = onPickCms,
        testTag = "offline-verification-pick-cms",
    )
    // The result supplies the single corrective action, next to the explanation.
    if (state.outcome == OfflineVerificationOutcome.DETACHED_CONTENT_REQUIRED || state.needsOriginalRemoval) return
    val originalLabel = if (state.originalSelected) {
        R.string.offline_verification_original_selected
    } else {
        R.string.offline_verification_original_missing
    }
    TextButton(
        onClick = onPickOriginal,
        enabled = state.picking == null && !state.busy,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("offline-verification-pick-original"),
    ) { OfflineOriginalLabel(R.string.offline_verification_pick_original) }
    OfflineVerificationNote(stringResource(originalLabel))
    if (state.originalSelected) {
        TextButton(
            onClick = onClearOriginal,
            enabled = state.picking == null && !state.busy,
            modifier = Modifier.heightIn(min = 48.dp).testTag("offline-verification-clear-original"),
        ) { Text(stringResource(R.string.offline_verification_clear_original)) }
    }
}

@Composable
private fun OfflineOriginalLabel(label: Int) {
    Text(
        text = AnnotatedString(stringResource(label)),
        modifier = Modifier.fillMaxWidth(),
        textAlign = TextAlign.Center,
        softWrap = true,
    )
}

@Suppress("LongParameterList", "FunctionNaming")
@Composable
private fun OfflineFileChoice(
    action: String,
    status: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    testTag: String,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            shape = RoundedCornerShape(18.dp),
            colors = ButtonDefaults.outlinedButtonColors(containerColor = Firma.elevated, contentColor = JuntaInk),
            modifier = Modifier
                .cobrePress()
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag(testTag),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_ui_document),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(text = action, modifier = Modifier.weight(1f))
        }
        Row(
            modifier = Modifier.padding(start = 6.dp, top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val color = if (selected) Firma.accentText else JuntaMutedInk
            if (selected) {
                Icon(
                    painter = painterResource(R.drawable.ic_ui_check_circle),
                    contentDescription = null,
                    tint = color,
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(text = status, color = color, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Suppress("FunctionNaming") // Unit-returning Compose UI follows the framework naming convention.
@Composable
private fun OfflineVerificationResult(
    presentation: OfflineVerificationPresentation,
    onPickOriginal: () -> Unit,
    onClearOriginal: () -> Unit,
    pickerEnabled: Boolean,
) {
    val resultModifier = if (presentation.isPdf) {
        Modifier.testTag("offline-verification-document-result")
    } else {
        Modifier
    }
    Column(modifier = resultModifier) {
        OfflineResultSurface(presentation.tone) {
            OfflineVerificationSummary(presentation)
            if (presentation.needsOriginalRemoval || presentation.requiresOriginal) {
                val remove = presentation.needsOriginalRemoval
                val tag = if (remove) "offline-verification-clear-original" else "offline-verification-pick-original"
                val label = if (remove) {
                    R.string.offline_verification_clear_original
                } else {
                    R.string.wave11_verdict_choose_original
                }
                Button(
                    onClick = if (remove) onClearOriginal else onPickOriginal,
                    enabled = pickerEnabled,
                    colors = verificationButtonColors(),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag).cobrePress(),
                ) { OfflineOriginalLabel(label) }
            }
            if (presentation.showUnsignedChanges) {
                Text(stringResource(R.string.signature_verification_unsigned_changes), fontWeight = FontWeight.Medium)
            }
            // Scope and any unsigned-revision warning stay outside every collapsible signer row.
            Text(stringResource(presentation.scopeRes), style = MaterialTheme.typography.bodySmall)
            presentation.document?.let { document ->
                if (document.signatures.isEmpty()) Text(stringResource(R.string.signature_verification_no_signatures))
                key(document) {
                    document.signatures.forEachIndexed { i, signature ->
                        OfflineSignerSection.SignerRow(i + 1, signature)
                    }
                }
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun OfflineVerificationSummary(presentation: OfflineVerificationPresentation) {
    Text(
        text = stringResource(presentation.tone.titleRes),
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.semantics { heading() },
    )
    Text(
        text = stringResource(presentation.headlineRes),
        fontWeight = FontWeight.Medium,
        modifier = Modifier.testTag("offline-verification-result").semantics { liveRegion = LiveRegionMode.Polite },
    )
    if (presentation.isPdf) {
        val count = presentation.pdfCount
        val label = if (count != null) {
            stringResource(R.string.offline_verification_pdf_signer_count, count.verified, count.total)
        } else {
            stringResource(R.string.offline_verification_pdf_count_unavailable)
        }
        Text(label, style = MaterialTheme.typography.bodySmall)
    }
    presentation.cmsCount?.let {
        Text(
            stringResource(R.string.offline_verification_signer_count, it),
            style = MaterialTheme.typography.bodySmall,
        )
    }
    Text(stringResource(presentation.hintRes), fontWeight = FontWeight.Medium)
}

@Suppress("FunctionNaming") // Unit-returning Compose UI follows the framework naming convention.
@Composable
private fun OfflineResultSurface(tone: OfflineVerdictTone, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    val (container, onContainer) = when (tone) {
        OfflineVerdictTone.VERIFIED -> Firma.status to Firma.statusText
        OfflineVerdictTone.INVALID -> colors.errorContainer to colors.onErrorContainer
        OfflineVerdictTone.ACTION_REQUIRED -> Firma.accentSoft to JuntaInk
        OfflineVerdictTone.NOT_CHECKED -> Firma.elevated to JuntaInk
    }
    CompositionLocalProvider(LocalContentColor provides onContainer) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(container, RoundedCornerShape(22.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            content = content,
        )
    }
}

private object OfflineSignerSection {
    private const val EXPANDED_ROTATION = 180f

    @Composable
    fun SignerRow(number: Int, signature: OfflineDocumentSignature) {
        // Do not persist signer identities or disclosure state across documents or process recreation.
        var expanded by remember(signature, number) { mutableStateOf(false) }
        val action = stringResource(
            if (expanded) R.string.wave11_verdict_hide_details else R.string.wave11_verdict_show_details,
        )
        val disclosureState = stringResource(
            if (expanded) R.string.wave17_signer_expanded else R.string.wave17_signer_collapsed,
        )
        val target = if (expanded) EXPANDED_ROTATION else 0f
        val angle = if (LocalReduceMotion.current) target else animateFloatAsState(target, label = "Signer").value
        Row(
            modifier = Modifier.fillMaxWidth().cobrePress()
                .clickable(role = Role.Button, onClickLabel = action) { expanded = !expanded }
                .heightIn(min = 48.dp)
                .testTag("offline-verification-signer-$number")
                .semantics { stateDescription = disclosureState },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SignerHeader(number, signature, Modifier.weight(1f).padding(vertical = 6.dp))
            Icon(
                painterResource(R.drawable.ic_ui_expand_more), contentDescription = null,
                modifier = Modifier.size(24.dp).rotate(angle),
            )
        }
        if (expanded) {
            Text(
                stringResource(
                    R.string.signature_verification_date,
                    signature.claimedTime ?: stringResource(R.string.signature_verification_unknown_time),
                ),
                style = MaterialTheme.typography.bodySmall,
            )
            val statusRes = if (signature.verified) {
                R.string.signature_verification_valid
            } else {
                R.string.offline_verification_revision_invalid
            }
            Text(stringResource(statusRes), style = MaterialTheme.typography.bodySmall)
            if (signature.laterChanges) {
                Text(
                    stringResource(R.string.signature_verification_later_changes),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }

    @Composable
    private fun SignerHeader(number: Int, signature: OfflineDocumentSignature, modifier: Modifier) {
        Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(R.string.signature_verification_signer, number, signature.signer),
                fontWeight = FontWeight.Medium,
            )
            val checkRes = if (signature.verified) {
                R.string.wave17_signer_local_checked
            } else {
                R.string.wave17_signer_local_not_verified
            }
            Text(stringResource(checkRes), style = MaterialTheme.typography.bodySmall)
            if (signature.laterChanges) {
                Text(
                    stringResource(R.string.wave17_signer_later_changes),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

@Composable
private fun SupplementalChecks(
    state: OfflineVerificationState,
    controller: OfflineVerificationController,
    isPdf: Boolean,
) {
    state.evidence?.let { Text(stringResource(it.label, it.count)) }
    if (isPdf && controller.state.collectAsState().value === state) {
        DocumentIntelligenceSheet(remember(controller, state) { controller.currentPdfSource })
    }
}
