package com.blatant.latent.ui

/**
 * Copy shared across surfaces that must stay in step. Two screens can show the
 * same empty or failed state; if the wording drifts, the app sounds like two
 * different products. Keep the canonical string here and reference it.
 *
 * The session detail's "Finding this session…" is intentionally NOT here: it is
 * specific to looking one session up, and deliberately distinct.
 */
object Copy {
    const val LOADING = "Loading…"
    const val COULDNT_REACH = "Couldn't reach Latent just now."
    const val TRY_AGAIN = "Try again"

    const val NOBODY_RECORDING = "Nobody's recording right now."
    const val SIGN_IN_FOR_LIVE = "Sign in to see who's locked in."
    const val CHECKING_LIVE = "Checking who's on…"
    const val LIVE_FAILED = "Couldn't see who's live."

    const val UNTAGGED = "Untagged"
}
