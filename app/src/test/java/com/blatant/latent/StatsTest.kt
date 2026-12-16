package com.blatant.latent

import com.blatant.latent.data.Session
import com.blatant.latent.data.StatsRepository
import com.blatant.latent.data.TagRules
import com.blatant.latent.data.local.AppDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** The numbers every screen quotes: streak rule 25m × 3 days/week, splits, averages, heat. */
class StatsTest {

    private val stats = StatsRepository(mock(AppDatabase::class.java))

    private fun session(startedAt: LocalDate, minutes: Long, tag: String? = null) = Session(
        id = "s-${startedAt.toEpochDay()}-$minutes-$tag",
        startedAtSec = startedAt.atStartOfDay(ZoneId.systemDefault()).toEpochSecond() + 3600,
        durationSec = minutes * 60,
        tag = tag,
    )

    @Test
    fun tagRulesFollowTheParentAndOptOut() {
        val rules = TagRules(parents = mapOf("Reading" to "Study"), outsideAllTime = setOf("Study"))
        assertFalse(rules.countsTowardAllTime("Study"))
        assertFalse(rules.countsTowardAllTime("Reading")) // subtag follows its parent
        assertTrue(rules.countsTowardAllTime("Other"))
        assertTrue(rules.countsTowardAllTime(null))
        assertTrue(rules.isIn("Reading", "Study"))
        assertTrue(rules.isIn("Study", "Study"))
        assertFalse(rules.isIn("Other", "Study"))
        assertFalse(rules.isIn(null, "Study"))
    }

    @Test
    fun allTimeExcludesOptedOutTags() {
        val sessions = listOf(
            session(LocalDate.of(2026, 12, 1), 30, "Study"),
            session(LocalDate.of(2026, 12, 1), 20, "Reading"),
            session(LocalDate.of(2026, 12, 2), 40, "Other"),
        )
        val rules = TagRules(parents = mapOf("Reading" to "Study"), outsideAllTime = setOf("Study"))
        assertEquals(40, stats.allTimeOf(sessions, rules) / 60)
        assertEquals(90, stats.totalOf(sessions) / 60)
        assertEquals(40, stats.longestSession(sessions) / 60)
        assertEquals(0, stats.dailyAverage(emptyList()))
    }

    @Test
    fun streakNeedsThreeQualifyingDaysInAWeek() {
        // Week starting Sunday 2026-12-06; today Wednesday 2026-12-09.
        val today = LocalDate.of(2026, 12, 9)
        assertEquals(LocalDate.of(2026, 12, 6), stats.weekStartOf(today))

        // Two days only → no streak yet (current week never breaks a chain, just adds nothing).
        val two = listOf(
            session(LocalDate.of(2026, 12, 6), 25),
            session(LocalDate.of(2026, 12, 7), 25),
        )
        assertEquals(0, stats.streakWeeks(two, today))

        // Three days at 25m → this week qualifies.
        val three = two + session(LocalDate.of(2026, 12, 8), 25)
        assertEquals(1, stats.streakWeeks(three, today))

        // 24 minutes doesn't count as a day.
        val short = two + session(LocalDate.of(2026, 12, 8), 24)
        assertEquals(0, stats.streakWeeks(short, today))
    }

    @Test
    fun streakSumsSessionsPerDayAndKeepsWeeksSunToSat() {
        val today = LocalDate.of(2026, 12, 9) // Wednesday, week Sunday 12-06 to Saturday 12-12

        // Two short sessions on the same day add up to 25 minutes → one qualifying day.
        val sameDay = listOf(
            session(LocalDate.of(2026, 12, 6), 15),
            session(LocalDate.of(2026, 12, 6), 10),
            session(LocalDate.of(2026, 12, 7), 25),
            session(LocalDate.of(2026, 12, 8), 25),
        )
        assertEquals(3, stats.qualifyingDaysInWeek(sameDay, today))
        assertEquals(1, stats.streakWeeks(sameDay, today))

        // Saturday 12-05 belongs to the previous week, not this one; one day there
        // doesn't earn a week, so the streak stays at 1.
        val withSaturday = sameDay + session(LocalDate.of(2026, 12, 5), 25)
        assertEquals(1, stats.streakWeeks(withSaturday, today))

        // A full previous week (Sun 11-29 through Sat 12-05) earns a second week.
        val twoWeeks = sameDay + listOf(
            session(LocalDate.of(2026, 11, 29), 25),
            session(LocalDate.of(2026, 11, 30), 25),
            session(LocalDate.of(2026, 12, 5), 25),
        )
        assertEquals(2, stats.streakWeeks(twoWeeks, today))

        // Current week not earned yet never breaks the chain from last week.
        val priorOnly = listOf(
            session(LocalDate.of(2026, 12, 3), 25),
            session(LocalDate.of(2026, 12, 4), 25),
            session(LocalDate.of(2026, 12, 5), 25),
        )
        assertEquals(1, stats.streakWeeks(priorOnly, today))
    }

    @Test
    fun weekStartCanFollowThePreference() {
        val wed = LocalDate.of(2026, 12, 9)
        assertEquals(LocalDate.of(2026, 12, 6), stats.weekStartOf(wed, DayOfWeek.SUNDAY))
        assertEquals(LocalDate.of(2026, 12, 7), stats.weekStartOf(wed, DayOfWeek.MONDAY))

        // Sunday 12-06 closes a Monday-start week, so Mon-start has only two
        // qualifying days (12-07, 12-08) while Sun-start has three (12-06..08).
        val sessions = listOf(
            session(LocalDate.of(2026, 12, 6), 25),
            session(LocalDate.of(2026, 12, 7), 25),
            session(LocalDate.of(2026, 12, 8), 25),
        )
        assertEquals(0, stats.streakWeeks(sessions, wed, DayOfWeek.MONDAY))
        assertEquals(1, stats.streakWeeks(sessions, wed, DayOfWeek.SUNDAY))
    }

    @Test
    fun heatmapBucketsMatchTheLegend() {
        assertEquals(0, StatsRepository.heatLevel(0))
        assertEquals(0, StatsRepository.heatLevel(-5))
        assertEquals(1, StatsRepository.heatLevel(24 * 60))
        assertEquals(2, StatsRepository.heatLevel(25 * 60))
        assertEquals(2, StatsRepository.heatLevel(89 * 60))
        assertEquals(3, StatsRepository.heatLevel(90 * 60))
        assertEquals(3, StatsRepository.heatLevel(3 * 3600 - 1))
        assertEquals(4, StatsRepository.heatLevel(3 * 3600))
    }

    @Test
    fun heatmapAndTagSplitsReadFromTheSessionList() {
        val sessions = listOf(
            session(LocalDate.of(2026, 12, 1), 30, "Study"),
            session(LocalDate.of(2026, 12, 1), 15, "Other"),
            session(LocalDate.of(2026, 12, 2), 20, "Study"),
            session(LocalDate.of(2026, 11, 30), 60, "Study"),
        )
        val nov = stats.heatmapFor(sessions, YearMonth.of(2026, 12))
        assertEquals(45 * 60L, nov[1])
        assertEquals(20 * 60L, nov[2])
        assertEquals(null, nov[3])

        val splits = stats.tagSplits(sessions)
        assertEquals(110 * 60L, splits["Study"])
        assertEquals(15 * 60L, splits["Other"])

        assertEquals(listOf("Study", "Other"), stats.tagsByWeight(sessions))
        // 4 sessions over 3 active days
        assertEquals((125 * 60L) / 3, stats.dailyAverage(sessions))
    }
}
