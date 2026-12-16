package com.blatant.latent.record

import java.io.File

/**
 * Bookkeeping for the mp4 stretches one session's timelapse is recorded in.
 *
 * The first stretch owns the final `<id>.mp4` path; every later stretch (after
 * a camera-off toggle, a resume window or a resume after process death) goes
 * into its own `<id>.partN.mp4` so nothing already recorded is overwritten.
 * [drain] hands back every finished stretch in recording order for the merge.
 *
 * Pure file bookkeeping, no media code, so it can be unit tested. Not
 * thread-safe: [CameraRecorder] only touches it on its encoder thread.
 */
internal class TimelapseSegments(private val dir: () -> File) {

    var trackedSessionId: String? = null
        private set

    private val completed = mutableListOf<File>()
    private var partSeq = FIRST_PART

    fun finalFile(sessionId: String) = File(dir(), "$sessionId.mp4")

    private fun partFile(sessionId: String, n: Int) = File(dir(), "$sessionId.part$n.mp4")

    /**
     * Picks the file the next encoder stretch for [sessionId] records into.
     * Never returns a file that already holds a finished stretch.
     */
    fun nextTarget(sessionId: String): File {
        if (trackedSessionId != sessionId) {
            trackedSessionId = sessionId
            completed.clear()
            partSeq = FIRST_PART
            // A resume after process death has no in-memory list: whatever the
            // previous process already wrote (the final path and any parts) is
            // earlier footage, kept in order and merged on end.
            val final = finalFile(sessionId)
            if (final.isNonEmpty()) completed.add(final)
            val parts = existingParts(sessionId)
            parts.forEach { (_, f) -> if (f.isNonEmpty()) completed.add(f) }
            parts.lastOrNull()?.let { (n, _) -> partSeq = n + 1 }
        }
        if (completed.isEmpty()) return finalFile(sessionId)
        var target = partFile(sessionId, partSeq++)
        while (target in completed) target = partFile(sessionId, partSeq++)
        return target
    }

    /** A stretch was closed; keep it if the encoder actually wrote video. */
    fun closed(sessionId: String, file: File, hasVideo: Boolean) {
        if (hasVideo) {
            if (file !in completed) completed.add(file)
        } else if (file != finalFile(sessionId)) {
            file.delete()
        }
    }

    /** Every finished stretch so far, in recording order, without forgetting them. */
    fun pending(): List<File> = completed.toList()

    /** True when more than the final file holds footage, so a merge is needed to see it all. */
    fun needsMerge(sessionId: String): Boolean =
        trackedSessionId == sessionId && completed.any { it != finalFile(sessionId) }

    /**
     * Every stretch in [merged] was stitched into the final file: from now on
     * the final file alone stands for them. The merged parts are deleted;
     * stretches closed after the merge started (not in [merged]) are kept.
     */
    fun collapsed(sessionId: String, merged: List<File>) {
        if (trackedSessionId != sessionId) return
        val final = finalFile(sessionId)
        val rest = completed.filter { it !in merged }
        merged.filter { it != final }.forEach { it.delete() }
        completed.clear()
        completed.add(final)
        completed.addAll(rest.filter { it != final })
    }

    /** Every finished stretch in recording order; forgets them and the session. */
    fun drain(): List<File> {
        val out = completed.toList()
        reset()
        return out
    }

    fun reset() {
        completed.clear()
        partSeq = FIRST_PART
        trackedSessionId = null
    }

    private fun existingParts(sessionId: String): List<Pair<Int, File>> {
        val pattern = Regex("^" + Regex.escape(sessionId) + "\\.part(\\d+)\\.mp4$")
        return dir().listFiles().orEmpty().mapNotNull { f ->
            pattern.find(f.name)?.groupValues?.get(1)?.toIntOrNull()?.let { it to f }
        }.sortedBy { it.first }
    }

    private fun File.isNonEmpty() = exists() && length() > 0

    private companion object {
        const val FIRST_PART = 2
    }
}
