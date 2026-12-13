package dev.junta.firmamobile.firstsign

/** Closed inputs: no free text, PIN, certificate, file, URL or signing key can enter the exercise. */
internal sealed interface Action {
    data object SignSample : Action
    data object Back : Action
    data object Restart : Action
    data class Mark(val item: Check, val checked: Boolean) : Action
}

internal enum class Step(val title: Cue, val prompt: Cue) {
    CERTIFICATE(Cue.CERTIFICATE, Cue.CERTIFICATE_QUESTION),
    PIN(Cue.PIN, Cue.PIN_QUESTION),
    DESTINATION(Cue.RECIPIENT, Cue.DESTINATION_QUESTION),
    SAMPLE(Cue.SAMPLE, Cue.REVIEW),
    CHECKLIST(Cue.SUMMARY, Cue.CHECKLIST),
}

internal enum class Answer(val step: Step, val label: Cue) : Action {
    ANY_CERTIFICATE(Step.CERTIFICATE, Cue.ANY_CERTIFICATE),
    CHECK_ROLE(Step.CERTIFICATE, Cue.CHECK_ROLE),
    KEEP_PRIVATE(Step.PIN, Cue.KEEP_PRIVATE),
    SHARE_PIN(Step.PIN, Cue.SHARE_PIN),
}

internal enum class Check(val label: Cue) {
    ROLE(Cue.ROLE_CHECK),
    PRIVATE_PIN(Cue.PIN_CHECK),
    RECIPIENT(Cue.RECIPIENT_CHECK),
    CONTENT(Cue.CONTENT_CHECK),
    SAVE_RECEIPT(Cue.RECEIPT_CHECK),
}

/** A completed practice checklist is not permission to sign or proof of eligibility or delivery. */
internal class PracticePage(
    val step: Step,
    val advice: Cue? = null,
    val proof: SampleProof? = null,
    private val checks: Set<Check> = emptySet(),
) {
    val prompt: Cue get() = if (practiceComplete) Cue.COMPLETE else step.prompt
    val confirmation: Cue? get() = if (step == Step.SAMPLE) Cue.SIGN_SAMPLE else null
    val answers: List<Answer> get() = Answer.entries.filter { it.step == step }
    val routes: List<Route> get() = if (step == Step.DESTINATION) Route.entries else emptyList()
    val document: String? get() = when (step) {
        Step.CERTIFICATE, Step.PIN -> null
        Step.DESTINATION, Step.SAMPLE, Step.CHECKLIST -> SAMPLE_DOCUMENT
    }
    val practiceComplete: Boolean get() = proof != null && checks.size == Check.entries.size

    fun isChecked(item: Check): Boolean = item in checks

    fun mark(action: Action.Mark): PracticePage {
        if (step != Step.CHECKLIST || isChecked(action.item) == action.checked) return this
        val updated = if (action.checked) checks + action.item else checks - action.item
        return PracticePage(step, proof = proof, checks = updated)
    }
}

/**
 * One in-memory session per learner. Submit the exact displayed snapshot so a delayed tap
 * cannot confirm a different review. Run SignSample on a worker thread: it generates a fresh key.
 */
internal class FirstSign {
    @Volatile
    var page = PracticePage(Step.CERTIFICATE)
        private set

    @Synchronized
    fun submit(displayed: PracticePage, action: Action): PracticePage {
        if (displayed !== page) return page
        page = when (action) {
            is Answer -> answer(action)
            is Route -> compareDestination(action)
            Action.SignSample -> signSample()
            is Action.Mark -> page.mark(action)
            Action.Back -> back()
            Action.Restart -> PracticePage(Step.CERTIFICATE)
        }
        return page
    }

    private fun answer(choice: Answer): PracticePage {
        if (choice.step != page.step) return page
        return when (choice) {
            Answer.ANY_CERTIFICATE -> PracticePage(Step.CERTIFICATE, Cue.CHECK_AUTHORITY)
            Answer.CHECK_ROLE -> PracticePage(Step.PIN)
            Answer.SHARE_PIN -> PracticePage(Step.PIN, Cue.NO_SHARING)
            Answer.KEEP_PRIVATE -> PracticePage(Step.DESTINATION)
        }
    }

    private fun compareDestination(route: Route): PracticePage = when {
        page.step != Step.DESTINATION -> page
        route.office != SAMPLE_OFFICE -> PracticePage(Step.DESTINATION, Cue.WRONG_OFFICE)
        route.host != SAMPLE_HOST -> PracticePage(Step.DESTINATION, Cue.WRONG_HOST)
        else -> PracticePage(Step.SAMPLE)
    }

    private fun signSample(): PracticePage {
        if (page.step != Step.SAMPLE) return page
        val proof = SampleProof.create()
        return if (proof == null) PracticePage(Step.SAMPLE, Cue.RETRY) else PracticePage(Step.CHECKLIST, proof = proof)
    }

    // Going back always drops any previous signature and checklist, even if the text didn't change.
    private fun back(): PracticePage = when (page.step) {
        Step.CERTIFICATE -> page
        Step.PIN -> PracticePage(Step.CERTIFICATE)
        Step.DESTINATION -> PracticePage(Step.PIN)
        Step.SAMPLE -> PracticePage(Step.DESTINATION)
        Step.CHECKLIST -> PracticePage(Step.SAMPLE)
    }
}
