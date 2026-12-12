package com.blatant.latent.data

import androidx.annotation.StringRes
import com.blatant.latent.R
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The two lines of the "lock in today" card: a short ask, then what your week looks like. */
data class NudgePrompt(@StringRes val headline: Int, @StringRes val body: Int)

/**
 * Picks the prompt copy from where your streak stands. Copy is iOS's, verbatim:
 * a first-timer gets the camera lines, then it escalates with the days you've
 * already locked in (25 minutes) this week.
 */
fun choosePrompt(sessions: List<Session>, today: LocalDate = LocalDate.now()): NudgePrompt {
    if (sessions.isEmpty()) {
        return NudgePrompt(
            R.string.prompt_camera_waiting,
            if (today.dayOfYear % 2 == 0) R.string.prompt_first_session else R.string.prompt_prop_up,
        )
    }
    val zone = ZoneId.systemDefault()
    val perDay = sessions.groupBy { Instant.ofEpochSecond(it.startedAtSec).atZone(zone).toLocalDate() }
        .mapValues { (_, l) -> l.sumOf { it.durationSec } }
    val stats = StatsRepository.Companion
    val weekStart = today.minusDays((today.dayOfWeek.value % 7).toLong())
    val daysThisWeek = (0..6).count { d ->
        val day = weekStart.plusDays(d.toLong())
        !day.isAfter(today) && (perDay[day] ?: 0L) >= stats.STREAK_DAY_SEC
    }
    val lockedToday = (perDay[today] ?: 0L) >= stats.STREAK_DAY_SEC
    val onStreak = daysThisWeek > 0 || perDay.keys.any { it.isAfter(today.minusDays(14)) }
    return when {
        daysThisWeek >= StatsRepository.STREAK_DAYS_PER_WEEK ->
            NudgePrompt(R.string.prompt_beat_it, R.string.prompt_finish_strong)
        daysThisWeek == 2 ->
            if (lockedToday) NudgePrompt(R.string.prompt_beat_it, R.string.prompt_twice_this_week)
            else NudgePrompt(R.string.prompt_25_today, R.string.prompt_locked_in_twice)
        daysThisWeek == 1 ->
            if (lockedToday) NudgePrompt(R.string.prompt_beat_it, R.string.prompt_showed_up_once)
            else NudgePrompt(R.string.prompt_25_today, R.string.prompt_once_this_week)
        onStreak -> NudgePrompt(R.string.prompt_25_today, R.string.prompt_whenever)
        else -> NudgePrompt(R.string.prompt_lock_in_25, R.string.prompt_whenever)
    }
}
