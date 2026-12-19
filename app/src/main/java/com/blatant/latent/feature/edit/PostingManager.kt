package com.blatant.latent.feature.edit

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.blatant.latent.data.Privacy
import com.blatant.latent.data.Session
import com.blatant.latent.data.SessionRepository
import com.blatant.latent.data.SocialRepository
import com.blatant.latent.data.local.AppDatabase
import com.blatant.latent.data.remote.MediaUploads
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Posting lives outside the Compose lifecycle: once "Post" is tapped, leaving
 * the Save session screen does not cancel the local save, cloud push or media
 * upload. The screen only observes [states] to show progress / open Share.
 */
object PostingManager {

    sealed interface State {
        data object Posting : State
        data class Posted(val session: Session) : State
        data class Failed(val message: String) : State
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _states = MutableStateFlow<Map<String, State>>(emptyMap())
    val states: StateFlow<Map<String, State>> = _states.asStateFlow()

    /** Serialises local row writes between the editor's debounce and posting. */
    internal val writeMutex = Mutex()

    fun post(context: Context, session: Session) {
        val app = context.applicationContext
        val id = session.id
        val current = _states.value[id]
        if (current is State.Posting || current is State.Posted) return
        _states.update { it + (id to State.Posting) }
        scope.launch {
            val outcome = try {
                val repo = SessionRepository(AppDatabase.instance)
                val posted = session.copy(isDraft = false)
                writeMutex.withLock { repo.save(posted) }
                // The local row is now queued; a network failure leaves it dirty
                // for the next normal push rather than un-posting the session.
                runCatching { repo.pushDirty() }
                runCatching { SocialRepository.shared.poke() }
                State.Posted(posted)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                State.Failed(t.message?.takeIf { it.isNotBlank() } ?: "Couldn't post this session.")
            }
            _states.update { it + (id to outcome) }
            when (outcome) {
                is State.Posted -> {
                    val saved = outcome.session
                    toast(
                        app,
                        when (saved.privacy) {
                            Privacy.Private -> "Saved. Only you can see it."
                            Privacy.Friends -> "Posted to your friends."
                            Privacy.Group -> "Posted to your group."
                        },
                    )
                    // Same object scope: the upload also outlives the screen.
                    scope.launch {
                        runCatching {
                            MediaUploads.upload(
                                sessionId = saved.id,
                                videoPath = saved.videoLocalPath,
                                thumbPath = saved.thumbnailLocalPath,
                                durationSec = saved.durationSec,
                            )
                        }
                    }
                }
                is State.Failed -> toast(app, outcome.message)
                State.Posting -> Unit
            }
        }
    }

    /** The screen saw the Posted state and moved on to Share. */
    fun consume(sessionId: String) {
        _states.update { it - sessionId }
    }

    fun clearFailed(sessionId: String) {
        if (_states.value[sessionId] is State.Failed) _states.update { it - sessionId }
    }

    private fun toast(context: Context, text: String) {
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
        }
    }
}
