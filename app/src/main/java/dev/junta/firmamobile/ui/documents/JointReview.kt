package dev.junta.firmamobile.ui.documents

import android.content.Context
import dev.junta.firmamobile.R
import dev.junta.firmamobile.cosign.CosignActor
import dev.junta.firmamobile.cosign.CosignMode
import dev.junta.firmamobile.cosign.CosignResult
import dev.junta.firmamobile.cosign.CosignRole
import dev.junta.firmamobile.cosign.CosignRoute
import dev.junta.firmamobile.cosign.CosignSigner
import dev.junta.firmamobile.cosign.CosignState
import java.util.UUID

/** Acknowledgements are signatures over the exported challenge, never signatures of the original. */
internal class JointReview(files: List<DocumentFile>) {
    private val document = files.first().bytes
    private val route = CosignRoute(
        CosignMode.SERIAL,
        files.drop(1).map { file ->
            val actor = CosignActor(UUID.randomUUID(), UUID.randomUUID())
            CosignSigner(actor, CosignRole.OTHER, file.certificate().publicKey)
        },
        VERSION,
        document,
    )

    fun next(context: Context, reply: ByteArray? = null): ToolReport {
        if (reply != null) {
            val actor = route.progress().single { it.state == CosignState.READY }.actor
            if (route.record(actor, VERSION, document, reply) != CosignResult.Recorded) {
                return challenge(context, context.getString(R.string.dv_wrong_reply))
            }
        }
        return if (route.isComplete) ToolReport(context.getString(R.string.dv_recorded)) else challenge(context)
    }

    private fun challenge(context: Context, previous: String? = null): ToolReport {
        val people = route.progress()
        val actor = people.single { it.state == CosignState.READY }
        val step = people.indexOf(actor) + 1
        val request = route.challenge(actor.actor, VERSION, document) as CosignResult.Ready
        val output = DocumentArtifact("acuse-$step.txt", "text/plain", request.payload)
        val text = listOfNotNull(previous, context.getString(R.string.dv_challenge, step)).joinToString("\n")
        return ToolReport(text, output, this)
    }

    private companion object {
        const val VERSION = 1L
    }
}
