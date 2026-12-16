package com.blatant.latent.record

import java.io.File

/**
 * Adaptive timelapse pacing (#213): the output should land around the same
 * length whether a session runs five minutes or three hours.
 *
 * A session starts at one frame every [START_INTERVAL_MS] (0.1 s = 10 fps capture).
 * Whenever the 30 fps clip reaches [MAX_FRAMES] (450 frames = 15 s) every other
 * frame already recorded is dropped and the capture interval doubles: 10 fps to
 * 45 s recorded, 5 fps to 90 s, 2.5 fps to 3 min, and so on. Past 45 s the
 * saved clip is always 7.5-15 s long. The user's speed setting multiplies the
 * interval on top.
 *
 * Dropping frames from an existing H.264 file is a pure remux (no re-encode)
 * because the encoder writes every frame as a keyframe; a file that turns out
 * to have predicted frames (encoder ignored the request, or a clip recorded by
 * an older build) is kept whole rather than corrupted.
 *
 * Pure logic plus tiny sidecar files, no media code, so it is unit tested.
 */
internal object TimelapsePacing {

    const val START_INTERVAL_MS = 100L
    const val FPS = 30
    /** 15 s of playback at 30 fps. Reaching it triggers a thinning pass. */
    const val MAX_FRAMES = 450
    /** 0.1 s * 2^14 = one frame every ~27 min; beyond that the clip just grows. */
    const val MAX_LEVEL = 14

    data class State(
        /** How many times this session has been thinned; interval = start * 2^level. */
        val level: Int = 0,
        /** Frame count right after the last thinning pass (or 0). */
        val floor: Int = 0,
    )

    fun intervalMs(level: Int, speed: Float): Long {
        val l = level.coerceIn(0, MAX_LEVEL)
        return (START_INTERVAL_MS * (1L shl l) * speed.coerceIn(0.25f, 8f)).toLong()
            .coerceAtLeast(1L)
    }

    /**
     * Thin once the clip holds [MAX_FRAMES]. The [State.floor] guard means a
     * pass that could not shrink the clip (non-droppable footage) is not
     * retried on every following frame, only after another half clip.
     */
    fun shouldThin(totalFrames: Int, state: State): Boolean =
        state.level < MAX_LEVEL &&
            totalFrames >= MAX_FRAMES &&
            totalFrames - state.floor >= MAX_FRAMES / 2

    fun afterThin(state: State, framesAfter: Int): State =
        State(level = (state.level + 1).coerceAtMost(MAX_LEVEL), floor = framesAfter)

    /**
     * Which samples survive a thinning pass, given each file's per-sample
     * keyframe flags in recording order. Counting runs across files so the
     * merged clip keeps every other frame overall, the very first one included.
     * A file with any non-keyframe is kept whole: dropping a frame something
     * else predicts from would corrupt the rest of that file.
     */
    fun thinPlan(syncFlags: List<BooleanArray>): List<BooleanArray> {
        var global = 0
        return syncFlags.map { flags ->
            val droppable = flags.all { it }
            BooleanArray(flags.size) { i ->
                val keep = !droppable || (global + i) % 2 == 0
                keep
            }.also { global += flags.size }
        }
    }

    /** Playback timestamp for the [index]th frame of a rewritten clip. */
    fun ptsUs(index: Long): Long = index * 1_000_000L / FPS

    // ---- per-session sidecars, next to the session's mp4 ----

    fun paceFile(dir: File, sessionId: String) = File(dir, "$sessionId.pace")

    fun load(dir: File, sessionId: String): State {
        val f = paceFile(dir, sessionId)
        val parts = runCatching { f.readText().trim().split(' ') }.getOrNull() ?: return State()
        val level = parts.getOrNull(0)?.toIntOrNull() ?: return State()
        val floor = parts.getOrNull(1)?.toIntOrNull() ?: 0
        return State(level.coerceIn(0, MAX_LEVEL), floor.coerceAtLeast(0))
    }

    fun save(dir: File, sessionId: String, state: State) {
        writeAtomically(paceFile(dir, sessionId), "${state.level} ${state.floor}")
    }

    fun clear(dir: File, sessionId: String) {
        paceFile(dir, sessionId).delete()
        journalFile(dir, sessionId).delete()
        mergeTmp(dir, sessionId).delete()
    }

    // ---- crash-safe merge commit ----
    //
    // A merge (plain or thinning) writes the whole new clip to [mergeTmp]. Only
    // once that file is complete is the journal written, naming the part files
    // the new clip replaces. Then the tmp is renamed over the final path
    // (atomic) and the parts are deleted. Killed at any point, [recover] either
    // finishes the commit or throws the half-written tmp away, so footage is
    // never lost and never doubled up.

    fun journalFile(dir: File, sessionId: String) = File(dir, "$sessionId.mergejournal")

    fun mergeTmp(dir: File, sessionId: String) = File(dir, "$sessionId.mp4.merge")

    fun beginCommit(dir: File, sessionId: String, replacedParts: List<File>) {
        writeAtomically(journalFile(dir, sessionId), replacedParts.joinToString("\n") { it.name })
    }

    /** Moves the finished tmp onto [finalFile]. True when the final file now holds it. */
    fun commitTmp(tmp: File, finalFile: File): Boolean {
        if (!tmp.exists() || tmp.length() == 0L) return false
        if (tmp.renameTo(finalFile)) return true
        finalFile.delete()
        return tmp.renameTo(finalFile)
    }

    fun endCommit(dir: File, sessionId: String, replacedParts: List<File>) {
        replacedParts.forEach { it.delete() }
        journalFile(dir, sessionId).delete()
    }

    /** Finishes or rolls back a merge a killed process left behind. */
    fun recover(dir: File, sessionId: String, finalFile: File) {
        val journal = journalFile(dir, sessionId)
        val tmp = mergeTmp(dir, sessionId)
        if (!journal.exists()) {
            // Never committed: the originals are intact, the tmp is partial.
            tmp.delete()
            return
        }
        val names = runCatching { journal.readLines() }.getOrDefault(emptyList())
            .map { it.trim() }.filter { it.isNotEmpty() && !it.contains('/') }
        if (tmp.exists() && tmp.length() > 0 && !commitTmp(tmp, finalFile)) {
            // Could not move it into place: keep the parts, drop the journal.
            tmp.delete()
            journal.delete()
            return
        }
        names.forEach { File(dir, it).takeIf { f -> f != finalFile }?.delete() }
        journal.delete()
    }

    private fun writeAtomically(target: File, text: String) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) {
            target.delete()
            tmp.renameTo(target)
        }
    }
}
