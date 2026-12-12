package com.blatant.latent.ui

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Deep links that arrive while the app is already running.
 *
 * A notification tap delivers a new intent to the single-top activity, which the
 * navigation graph never sees — the reminder pointed at `latent://record` and
 * landed you on Home. [MainActivity] drops the URI here and [LatentRoot] consumes
 * it, so a warm tap behaves like a cold one.
 */
object DeepLinks {

    private val _pending = MutableStateFlow<String?>(null)
    val pending: StateFlow<String?> = _pending.asStateFlow()

    fun submit(uri: String?) {
        if (uri != null) _pending.value = uri
    }

    /** Reads and clears the pending link. */
    fun take(): String? = _pending.value?.also { _pending.value = null }
}
