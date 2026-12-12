package com.blatant.latent.data

import com.blatant.latent.data.local.AppDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/**
 * Your numbers, computed on-device from the sessions you actually recorded.
 * Streak rule, straight from the app: 25 minutes a day, 3 days a week.
 *
 * The Flow functions read Room (your sessions only). The list functions are pure:
 * they take whatever sessions you hand them, so a friend's profile fetched from
 * Supabase gets the exact same math as yours.
 */
class StatsRepository(private val db: AppDatabase) {

    fun totalBetween(from: Long, to: Long): Flow<Long> =
        db.sessionDao().sumBetween(from, to)

    fun countBetween(from: Long, to: Long): Flow<Int> =
        db.sessionDao().countBetween(from, to)

    fun totalSince(from: Long): Flow<Long> = db.sessionDao().totalSince(from)

    /** Seconds per day-of-month for a month: feeds the heatmap. */
    fun monthHeatmap(year: Int, month: Int): Flow<Map<Int, Long>> =
        db.sessionDao().observeAll().map { rows ->
            val zone = ZoneId.systemDefault()
            rows.filter {
                val d = Instant.ofEpochSecond(it.startedAtSec).atZone(zone)
                d.year == year && d.monthValue == month
            }.groupBy {
                Instant.ofEpochSecond(it.startedAtSec).atZone(zone).dayOfMonth
            }.mapValues { (_, list) -> list.sumOf { it.durationSec } }
        }

    /** Seconds per weekday for a week starting [weekStart]: feeds the bar chart. */
    fun weekdayBars(weekStart: LocalDate): Flow<List<Long>> =
        db.sessionDao().observeAll().map { rows ->
            val zone = ZoneId.systemDefault()
            val days = (0..6).map { weekStart.plusDays(it.toLong()).atStartOfDay(zone).toEpochSecond() }
            val ends = days.drop(1) + (weekStart.plusDays(7).atStartOfDay(zone).toEpochSecond())
            days.zip(ends).map { (from, to) ->
                rows.filter { it.startedAtSec in from until to }.sumOf { it.durationSec }
            }
        }

    /** Hours split by tag inside a range: the leaderboard bars and "split by what you worked on". */
    fun tagSplits(sessions: List<Session>): Map<String, Long> =
        sessions.groupBy { it.tag ?: "Un tagged" }.mapValues { (_, list) ->
            list.sumOf { it.durationSec }
        }

    /**
     * Weekly streak: a week counts when you hit 25 min on at least 3 distinct days.
     * Counts back from the current week while the chain holds.
     *
     * The current week is still being played, so it never breaks the chain: on a
     * Monday with last week done, you're on a streak, not at zero. It only adds
     * to the count once it qualifies.
     */
    fun streakWeeks(sessions: List<Session>, today: LocalDate = LocalDate.now()): Int {
        val byDay = secondsByDay(sessions)
        fun qualifies(weekStart: LocalDate): Boolean = (0..6).count { day ->
            val d = weekStart.plusDays(day.toLong())
            !d.isAfter(today) && (byDay[d] ?: 0L) >= STREAK_DAY_SEC
        } >= STREAK_DAYS_PER_WEEK

        val thisWeek = weekStartOf(today)
        var streak = if (qualifies(thisWeek)) 1 else 0
        var week = thisWeek.minusWeeks(1)
        // bounded by the oldest session, so a corrupt clock can't spin forever
        val oldest = byDay.keys.minOrNull() ?: return streak
        while (!week.isBefore(weekStartOf(oldest)) && qualifies(week)) {
            streak++
            week = week.minusWeeks(1)
        }
        return streak
    }

    /** Sunday-first week start, matching the S M T W T F S calendar. */
    fun weekStartOf(d: LocalDate): LocalDate =
        d.minusDays((d.dayOfWeek.value % 7).toLong())

    /** Sum of every session: the "All time" number. */
    fun totalOf(sessions: List<Session>): Long = sessions.sumOf { it.durationSec }

    /** The single longest sitting: the "Longest" number. */
    fun longestSession(sessions: List<Session>): Long =
        sessions.maxOfOrNull { it.durationSec } ?: 0L

    /**
     * Daily average over the days you actually showed up, not calendar days.
     * That's how Latent reads it: 58h 34m across 26 active days is 2h 15m.
     */
    fun dailyAverage(sessions: List<Session>): Long {
        val days = secondsByDay(sessions).size
        return if (days == 0) 0L else totalOf(sessions) / days
    }

    /** Seconds per day-of-month for [month], from an in-memory list (yours or a friend's). */
    fun heatmapFor(sessions: List<Session>, month: YearMonth): Map<Int, Long> =
        secondsByDay(sessions)
            .filterKeys { YearMonth.from(it) == month }
            .mapKeys { (d, _) -> d.dayOfMonth }

    /** Distinct tags, heaviest first: the order of the filter chips. */
    fun tagsByWeight(sessions: List<Session>): List<String> =
        sessions.mapNotNull { s -> s.tag?.takeIf { it.isNotBlank() }?.let { it to s.durationSec } }
            .groupBy({ it.first }, { it.second })
            .entries.sortedByDescending { it.value.sum() }
            .map { it.key }

    private fun secondsByDay(sessions: List<Session>): Map<LocalDate, Long> {
        val zone = ZoneId.systemDefault()
        return sessions.groupBy {
            Instant.ofEpochSecond(it.startedAtSec).atZone(zone).toLocalDate()
        }.mapValues { (_, list) -> list.sumOf { it.durationSec } }
    }

    companion object {
        const val STREAK_DAY_SEC = 25 * 60L
        const val STREAK_DAYS_PER_WEEK = 3

        /**
         * Heatmap bucket for one day: 0 empty, then <25m, <1h30, <3h, 3h+.
         * The legend under the calendar reads off these same edges.
         */
        fun heatLevel(seconds: Long): Int = when {
            seconds <= 0 -> 0
            seconds < 25 * 60 -> 1
            seconds < 90 * 60 -> 2
            seconds < 3 * 3600 -> 3
            else -> 4
        }
    }
}
