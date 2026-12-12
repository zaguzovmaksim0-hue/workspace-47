package dev.junta.firmamobile.afirma.external

import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPhase
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentProblem
import dev.junta.firmamobile.afirma.servlet.AfirmaConsentPrompt
import dev.junta.firmamobile.afirma.servlet.AfirmaDeliveryResult
import dev.junta.firmamobile.afirma.servlet.AfirmaSaveOutcome
import dev.junta.firmamobile.afirma.servlet.FileStep
import dev.junta.firmamobile.afirma.servlet.InputStep
import dev.junta.firmamobile.afirma.servlet.LocalInputProblem
import dev.junta.firmamobile.ui.NativeConsentActions

internal class FileAction(val label: Int, val run: () -> Unit)
internal class DocumentPanel(
    val heading: Int,
    val notice: Int,
    val primary: FileAction? = null,
    val secondary: FileAction? = null,
    val detail: Int? = null,
)

/** A UI description only: selecting a document and resuming never execute an action. */
internal class AfirmaDocumentStage(
    private val prompt: AfirmaConsentPrompt,
    private val callbacks: NativeConsentActions,
    private val launcher: AfirmaDocumentLauncher,
) {
    private val close = FileAction(R.string.native_afirma_close, callbacks.onDismiss)
    private val cancel = FileAction(R.string.cancel,
        if (prompt.phase == AfirmaConsentPhase.REVIEW) callbacks.onDismiss else callbacks.onCancel)

    fun panel(input: InputStep?, output: FileStep?): DocumentPanel = when (prompt.phase) {
        AfirmaConsentPhase.FINISHED -> finished()
        AfirmaConsentPhase.CANCELLING, AfirmaConsentPhase.SENDING ->
            DocumentPanel(R.string.native_consent_progress_title, R.string.native_afirma_sending, secondary = cancel)
        else -> when {
            input != null -> localInput(input)
            prompt.phase == AfirmaConsentPhase.REVIEW -> signing()
            output != null -> destination(output)
            else -> DocumentPanel(R.string.native_consent_progress_title, R.string.native_afirma_working,
                secondary = cancel)
        }
    }

    private fun localInput(step: InputStep): DocumentPanel {
        val input = checkNotNull(prompt.fileInput)
        val title = R.string.document_stage_open
        return when (step) {
            is InputStep.Choose -> DocumentPanel(title, R.string.document_stage_open_body,
                FileAction(title) { launcher.open(input, step.token) }, cancel)
            is InputStep.ConfirmRead -> DocumentPanel(R.string.document_stage_read, R.string.document_stage_read_body,
                FileAction(R.string.document_stage_read) { input.read(step.token) }, cancel)
            is InputStep.Stopped -> {
                if (step.reason.wire == null) DocumentPanel(title, R.string.document_stage_blocked, close)
                else DocumentPanel(R.string.document_stage_status, step.reason.notice(),
                    FileAction(R.string.document_stage_notify) { input.report(step.token) },
                    FileAction(R.string.document_stage_decline, callbacks.onDismiss),
                    R.string.document_stage_only_status)
            }
            else -> DocumentPanel(title, R.string.document_stage_reading, secondary = cancel)
        }
    }

    private fun signing(): DocumentPanel {
        val saving = prompt.fileTransfer != null
        val action = if (saving) R.string.document_stage_sign else R.string.native_afirma_sign_and_send
        val body = if (saving) R.string.document_stage_sign_body else R.string.document_stage_disclose
        val submit = if (prompt.canConfirm) FileAction(action, callbacks.onConfirm)
        else FileAction(R.string.interactive_tls_unlock, callbacks.onUnlock)
        return DocumentPanel(R.string.native_consent_review_title, body, submit, cancel)
    }

    private fun destination(step: FileStep): DocumentPanel {
        val output = checkNotNull(prompt.fileTransfer)
        return when (step) {
            is FileStep.ChooseTarget -> DocumentPanel(R.string.document_stage_target, R.string.document_stage_ready,
                FileAction(R.string.document_stage_target) { launcher.create(output, step.token) }, cancel)
            is FileStep.ConfirmTarget -> DocumentPanel(R.string.document_stage_write,
                R.string.document_stage_write_body,
                FileAction(R.string.document_stage_write) { output.write(step.token) }, cancel)
            is FileStep.Writing -> DocumentPanel(R.string.document_stage_write, R.string.document_stage_writing,
                secondary = cancel)
            is FileStep.Reply -> {
                val saved = step.outcome == AfirmaSaveOutcome.SAVED
                val label = if (saved) R.string.document_stage_send else R.string.document_stage_notify
                DocumentPanel(R.string.document_stage_status, step.outcome.notice(),
                    FileAction(label) { output.reply(step.token, send = true) },
                    FileAction(R.string.document_stage_decline) { output.reply(step.token, send = false) },
                    if (saved) R.string.document_stage_disclose else R.string.document_stage_only_status)
            }
            else -> DocumentPanel(R.string.native_consent_progress_title, R.string.native_afirma_working,
                secondary = cancel)
        }
    }

    private fun finished(): DocumentPanel {
        val local = prompt.fileTransfer?.outcome?.notice() ?: prompt.fileInput?.problem?.notice()
        val remote = when (prompt.fileTransfer?.delivery ?: prompt.fileInput?.delivery) {
            AfirmaDeliveryResult.ACKNOWLEDGED -> R.string.document_stage_ack
            AfirmaDeliveryResult.HANDED_TO_PAGE -> R.string.document_stage_handoff
            AfirmaDeliveryResult.REJECTED -> R.string.native_afirma_rejected
            AfirmaDeliveryResult.UNCERTAIN -> R.string.native_afirma_uncertain
            else -> prompt.problem.returnMessage()
        }
        return DocumentPanel(R.string.native_consent_result_title, local ?: remote, close,
            detail = if (local != null) remote else null)
    }
}

private fun AfirmaConsentProblem?.returnMessage(): Int = when (this) {
    AfirmaConsentProblem.ACKNOWLEDGED -> R.string.document_stage_ack
    AfirmaConsentProblem.HANDED_TO_PAGE -> R.string.document_stage_handoff
    AfirmaConsentProblem.REJECTED -> R.string.native_afirma_rejected
    AfirmaConsentProblem.UNCERTAIN, AfirmaConsentProblem.CANCEL_UNCERTAIN -> R.string.native_afirma_uncertain
    else -> R.string.document_stage_not_sent
}

private fun LocalInputProblem.notice() = when (this) {
    LocalInputProblem.CANCELLED -> R.string.document_stage_open_cancelled
    LocalInputProblem.READ_FAILED -> R.string.document_stage_open_failed
    LocalInputProblem.NOT_SUPPORTED -> R.string.document_stage_blocked
}

private fun AfirmaSaveOutcome.notice() = when (this) {
    AfirmaSaveOutcome.CANCELLED -> R.string.document_stage_save_cancelled
    AfirmaSaveOutcome.FAILED -> R.string.document_stage_save_failed
    AfirmaSaveOutcome.SAVED -> R.string.document_stage_saved
}
