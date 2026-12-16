package com.blatant.latent.feature.profile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset

class StatsStepperTest {
    private val utc = ZoneOffset.UTC
    private val today = LocalDate.of(2026, 12, 16)
    private fun sec(d: LocalDate) = d.atStartOfDay(utc).toEpochSecond()

    @Test fun floorIsCreatedAtWhenNoOlderSession() {
        val created = LocalDate.of(2026, 10, 3)
        assertEquals(created, statsFloorDay(sec(created), sec(LocalDate.of(2026, 11, 1)), today, utc))
    }

    @Test fun olderImportedSessionExtendsFloor() {
        val old = LocalDate.of(2025, 4, 9)
        assertEquals(old, statsFloorDay(sec(LocalDate.of(2026, 10, 3)), sec(old), today, utc))
    }

    @Test fun unknownFloorStaysOnToday() {
        assertEquals(today, statsFloorDay(null, null, today, utc))
    }

    @Test fun weekStopsAtWeekContainingFloor() {
        val floor = LocalDate.of(2026, 10, 7) // Wednesday
        val floorWeek = LocalDate.of(2026, 10, 4) // Sunday
        assertFalse(canStepBack(StatsPeriod.Week, floorWeek, YearMonth.of(2026, 10), floor, floorWeek))
        assertTrue(canStepBack(StatsPeriod.Week, floorWeek.plusWeeks(1), YearMonth.of(2026, 10), floor, floorWeek))
    }

    @Test fun monthStopsAtMonthContainingFloor() {
        val floor = LocalDate.of(2026, 10, 7)
        assertFalse(canStepBack(StatsPeriod.Month, floor, YearMonth.of(2026, 10), floor, floor))
        assertTrue(canStepBack(StatsPeriod.Month, floor, YearMonth.of(2026, 11), floor, floor))
        assertFalse(canStepBack(StatsPeriod.AllTime, today, YearMonth.from(today), floor, floor))
    }

    @Test fun directionFollowsTravel() {
        val a = StatsPageKey(StatsPeriod.Week, 100)
        assertEquals(-1, statsDirection(a, a.copy(startEpochDay = 93)))
        assertEquals(1, statsDirection(a, a.copy(startEpochDay = 107)))
        assertEquals(0, statsDirection(a, a))
        assertEquals(1, statsDirection(a, StatsPageKey(StatsPeriod.Month, 90)))
    }
}
