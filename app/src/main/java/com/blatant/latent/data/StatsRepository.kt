package com.blatant.latent.data

import com.blatant.latent.data.local.AppDatabase
import kotlinx.coroutines.flow.Flow
import java.time.DayOfWeek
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
/** One tag's share of a slice of time, e.g. a day or a stats period. */
data class TagSlice(val tag: String?, val seconds: Long)

/**
 * How tags relate, from Settings → Tags. [parents] maps a subtag to the tag it sits
 * inside; [outsideAllTime] holds the top-level tags whose time is left out of All time.
 */
data class TagRules(
    val parents: Map<String, String> = emptyMap(),
    val outsideAllTime: Set<String> = emptySet(),
) {
    /** A subtag follows its parent's "Counts toward All time" setting. */
    fun countsTowardAllTime(tag: String?): Boolean {
        if (tag == null) return true
        return (parents[tag] ?: tag) !in outsideAllTime
    }

    /** A post is in [tag] when it carries it, or carries one of its subtags. */
    fun isIn(sessionTag: String?, tag: String): Boolean =
        sessionTag != null && (sessionTag == tag || parents[sessionTag] == tag)
}

class StatsRepository(private val db: AppDatabase) {

    fun totalBetween(from: Long, to: Long): Flow<Long> =
        db.sessionDao().sumBetween(from, to)

    fun countBetween(from: Long, to: Long): Flow<Int> =
        db.sessionDao().countBetween(from, to)

    fun totalSince(from: Long): Flow<Long> = db.sessionDao().totalSince(from)

    /**
     * Seconds per day-of-month for a month: feeds the heatmap.
     *
     * Deliberately takes the same in-memory list the screen already has
     * ([heatmapFor]) instead of a second Room query: the caller's list is
     * already scoped to the signed-in account and the active tag filter.
     */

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
    fun streakWeeks(
        sessions: List<Session>,
        today: LocalDate = LocalDate.now(),
        weekStartDay: DayOfWeek = DayOfWeek.SUNDAY,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Int {
        val byDay = secondsByDay(sessions, zone)
        fun qualifies(weekStart: LocalDate): Boolean = qualifyingDays(byDay, weekStart, today) >= STREAK_DAYS_PER_WEEK

        val thisWeek = weekStartOf(today, weekStartDay)
        var streak = if (qualifies(thisWeek)) 1 else 0
        var week = thisWeek.minusWeeks(1)
        // bounded by the oldest session, so a corrupt clock can't spin forever
        val oldestWeek = byDay.keys.minOrNull()?.let { weekStartOf(it, weekStartDay) } ?: return streak
        while (!week.isBefore(oldestWeek) && qualifies(week)) {
            streak++
            week = week.minusWeeks(1)
        }
        return streak
    }

    /** How many distinct days in the current streak week have reached 25 minutes. */
    fun qualifyingDaysInWeek(
        sessions: List<Session>,
        today: LocalDate = LocalDate.now(),
        weekStartDay: DayOfWeek = DayOfWeek.SUNDAY,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Int = qualifyingDays(secondsByDay(sessions, zone), weekStartOf(today, weekStartDay), today)

    private fun qualifyingDays(
        byDay: Map<LocalDate, Long>,
        weekStart: LocalDate,
        today: LocalDate,
    ): Int = (0..6).count { offset ->
        val day = weekStart.plusDays(offset.toLong())
        !day.isAfter(today) && (byDay[day] ?: 0L) >= STREAK_DAY_SEC
    }

    /**
     * The weekday the current streak began on. Used by "The day my streak starts":
     * each streak anchors its own week to the day it started. Falls back to the
     * weekday of the last day that counted, so a streak-less profile still has an
     * answer instead of jumping to Sunday.
     */
    fun streakAnchorDay(
        sessions: List<Session>,
        today: LocalDate = LocalDate.now(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): DayOfWeek? {
        val byDay = secondsByDay(sessions, zone)
        if (byDay.isEmpty()) return null
        fun earnedWeek(start: LocalDate) =
            qualifyingDays(byDay, start, today) >= STREAK_DAYS_PER_WEEK
        val thisWeek = weekStartOf(today)
        // An unfinished current week doesn't break a streak yet: look at last week.
        var week = if (earnedWeek(thisWeek) || qualifyingDays(byDay, thisWeek, today) > 0) {
            thisWeek
        } else {
            thisWeek.minusWeeks(1)
        }
        val oldest = byDay.keys.minOrNull()?.let { weekStartOf(it) } ?: return null
        while (!week.minusWeeks(1).isBefore(oldest) && earnedWeek(week.minusWeeks(1))) {
            week = week.minusWeeks(1)
        }
        val first = (0..6)
            .map { week.plusDays(it.toLong()) }
            .firstOrNull { !it.isAfter(today) && (byDay[it] ?: 0L) >= STREAK_DAY_SEC }
        return (first ?: byDay.keys.filter { !it.isAfter(today) }.maxOrNull())?.dayOfWeek
    }

    /**
     * Calendar days that have actually happened in [start]..[end] by [today],
     * at least one. The native app divides a period's Daily average by the days
     * elapsed, so a zero-minute today still counts against the average.
     */
    fun elapsedDays(start: LocalDate, end: LocalDate, today: LocalDate = LocalDate.now()): Int {
        val last = if (end.isAfter(today)) today else end
        return (last.toEpochDay() - start.toEpochDay() + 1).coerceAtLeast(1L).toInt()
    }

    /** Start of [d]'s week; Sunday-first by default, matching the S M T W T F S calendar. */
    fun weekStartOf(d: LocalDate, weekStartDay: DayOfWeek = DayOfWeek.SUNDAY): LocalDate {
        val offset = (d.dayOfWeek.value - weekStartDay.value + 7) % 7
        return d.minusDays(offset.toLong())
    }

    /** Sum of every session: the "All time" number. */
    fun totalOf(sessions: List<Session>): Long = sessions.sumOf { it.durationSec }

    /** "All time" with the tags that opted out left out. */
    fun allTimeOf(sessions: List<Session>, rules: TagRules): Long =
        sessions.filter { rules.countsTowardAllTime(it.tag) }.sumOf { it.durationSec }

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

    /** Time per tag, heaviest first. A null tag means untagged. */
    fun tagTotals(sessions: List<Session>): List<TagSlice> =
        sessions.filter { it.durationSec > 0 }
            .groupBy { it.tag?.takeIf { t -> t.isNotBlank() } }
            .map { (tag, list) -> TagSlice(tag, list.sumOf { it.durationSec }) }
            .sortedByDescending { it.seconds }

    /** Average sitting: total time divided by the sessions actually recorded. */
    fun sessionAverage(sessions: List<Session>): Long {
        val valid = sessions.filter { it.durationSec > 0 }
        return if (valid.isEmpty()) 0L else totalOf(valid) / valid.size
    }

    /** Distinct tags, heaviest first: the order of the filter chips. */
    fun tagsByWeight(sessions: List<Session>): List<String> =
        sessions.mapNotNull { s -> s.tag?.takeIf { it.isNotBlank() }?.let { it to s.durationSec } }
            .groupBy({ it.first }, { it.second })
            .entries.sortedByDescending { it.value.sum() }
            .map { it.key }

    private fun secondsByDay(
        sessions: List<Session>,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Map<LocalDate, Long> =
        sessions.groupBy {
            Instant.ofEpochSecond(it.startedAtSec).atZone(zone).toLocalDate()
        }.mapValues { (_, list) -> list.sumOf { it.durationSec.coerceAtLeast(0L) } }

    companion object {
        const val STREAK_DAY_SEC = 25 * 60L
        const val STREAK_DAYS_PER_WEEK = 3

        /** Seconds logged on [day] (local), summed off the sessions that started that day. */
        fun loggedSecOn(
            sessions: List<Session>,
            day: LocalDate = LocalDate.now(),
            zone: ZoneId = ZoneId.systemDefault(),
        ): Long = sessions
            .filter { Instant.ofEpochSecond(it.startedAtSec).atZone(zone).toLocalDate() == day }
            .sumOf { it.durationSec.coerceAtLeast(0L) }

        /**
         * Native nudge gate: you can only nudge friends once you've logged your own
         * 25 minutes today (the same bar a streak day uses).
         */
        fun canNudge(
            sessions: List<Session>,
            today: LocalDate = LocalDate.now(),
            zone: ZoneId = ZoneId.systemDefault(),
        ): Boolean = loggedSecOn(sessions, today, zone) >= STREAK_DAY_SEC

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
