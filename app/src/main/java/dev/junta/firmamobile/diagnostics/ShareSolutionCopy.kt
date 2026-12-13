package dev.junta.firmamobile.diagnostics

import android.content.Context
import android.content.Intent
import dev.junta.firmamobile.R
import java.time.Instant

/** Only static translated copy and one project URL; never share the certificate, journal, report or portal. */
internal object ShareSolutionCopy {
    const val DEFAULT_PROMO_SITE_URL = "https://zaguzovmaksim0-hue.github.io/workspace-47/"

    fun invitation(context: Context): Intent {
        val copy = context.getString(R.string.v15_cert_invite_copy, DEFAULT_PROMO_SITE_URL)
        val invite = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, copy)
            putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.app_name))
        }
        return Intent.createChooser(invite, context.getString(R.string.v15_cert_invite))
    }
}

/** Only aggregate presentation limits are stored. No request is shown during an operation or after errors. */
internal class ReviewHistory(context: Context) {
    private val preferences = context.getSharedPreferences("review_limits", Context.MODE_PRIVATE)

    fun admit(state: ReviewPromptState, at: Instant): Boolean = runCatching {
        val current = state.copy(
            lifetimePromptCount = preferences.getInt("count", 0),
            lastPromptedAt = preferences.getLong("last", 0L).takeIf { it > 0 }?.let(Instant::ofEpochMilli),
            userOptedOut = preferences.getBoolean("disabled", false),
        )
        if (!ReviewPromptPolicy.evaluate(current, at).shouldPrompt) return@runCatching false
        val next = ReviewPromptPolicy.recordPromptShown(current, at)
        preferences.edit().putInt("count", next.lifetimePromptCount).putLong("last", at.toEpochMilli()).commit()
    }.getOrDefault(false)

    fun decline() {
        preferences.edit().putBoolean("disabled", true).apply()
    }
}
