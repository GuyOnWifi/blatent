package com.blatant.latent

import com.blatant.latent.data.NudgePrompt
import com.blatant.latent.data.Session
import com.blatant.latent.data.StatsRepository
import com.blatant.latent.data.choosePrompt
import com.blatant.latent.data.remote.MediaUrls
import com.blatant.latent.core.formatClock
import com.blatant.latent.core.formatDuration
import com.blatant.latent.core.formatHours
import com.blatant.latent.core.formatHoursMinutes
import com.blatant.latent.feature.home.relativeShortTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** Pure logic behind the UI: prompt choice, media pointer round-trip, number formatting. */
class LogicTest {

    private fun daySessions(today: LocalDate, daysAgo: Int, minutes: Long = 25): Session {
        val d = today.minusDays(daysAgo.toLong())
        return Session(
            id = "s-$daysAgo",
            startedAtSec = d.atStartOfDay(ZoneId.systemDefault()).toEpochSecond() + 60,
            durationSec = minutes * 60,
        )
    }

    @Test
    fun promptWalksFromFirstTimerToStreak() {
        val today = LocalDate.of(2026, 12, 9) // Wednesday; week starts Sunday 12-06

        val first = choosePrompt(emptyList(), today)
        assertEquals(R.string.prompt_camera_waiting, first.headline)

        // One day locked in (today) → the "one day" branch.
        val oneDay = choosePrompt(listOf(daySessions(today, 0)), today)
        assertEquals(R.string.prompt_beat_it, oneDay.headline)
        assertEquals(R.string.prompt_showed_up_once, oneDay.body)

        // Two days this week, both qualifying (today + Sunday).
        val twoDays = choosePrompt(listOf(daySessions(today, 0), daySessions(today, 3)), today)
        assertEquals(R.string.prompt_beat_it, twoDays.headline)
        assertEquals(R.string.prompt_twice_this_week, twoDays.body)

        // Three qualifying days → the streak is on; copy is the short one.
        val threeDays = choosePrompt(
            listOf(daySessions(today, 0), daySessions(today, 1), daySessions(today, 2)),
            today,
        )
        assertEquals(R.string.prompt_beat_it, threeDays.headline)
        assertEquals(R.string.prompt_finish_strong, threeDays.body)

        // A session under 25m never counts as a locked-in day, but showing up
        // recently still counts as "on a streak" → the gentle 25-minutes ask.
        val tooShort = choosePrompt(listOf(daySessions(today, 0, minutes = 10)), today)
        assertEquals(R.string.prompt_25_today, tooShort.headline)
        assertEquals(R.string.prompt_whenever, tooShort.body)

        // Nothing in the last 14 days → the full "lock in for 25" nudge.
        val lapsed = choosePrompt(listOf(daySessions(today, 30, minutes = 10)), today)
        assertEquals(R.string.prompt_lock_in_25, lapsed.headline)
        assertEquals(R.string.prompt_whenever, lapsed.body)
    }

    @Test
    fun remotePointerKeysRoundTrip() {
        val owner = "1af3a82b-d2b3-4f6f-9afa-edbcb498ebe4"
        val url = "https://example.com/clip.mp4?x=1&y=2"
        val key = MediaUrls.remoteKey(owner, url)
        assertEquals(url, MediaUrls.remoteTarget(key))
        assertTrue(key.startsWith("$owner/remote/"))
        // a normal storage key is not a pointer
        assertNull(MediaUrls.remoteTarget("$owner/SESSION/uuid.mp4"))
        assertNull(MediaUrls.remoteTarget("garbage"))
        // a corrupt base64 payload yields null, never an exception
        assertNull(MediaUrls.remoteTarget("$owner/remote/!!!not-base64!!!"))
    }

    @Test
    fun clockAndDurationFormatting() {
        assertEquals("0:00", formatClock(0))
        assertEquals("0:05", formatClock(5))
        assertEquals("1:00", formatClock(60))
        assertEquals("59:59", formatClock(3599))
        assertEquals("1:01:01", formatClock(3661))

        assertEquals("0s", formatDuration(0))
        assertEquals("45m 0s", formatDuration(45 * 60))
        assertEquals("1h 1m", formatDuration(3661))
        assertEquals("3h 2m", formatDuration(3 * 3600 + 120))

        assertEquals("0h", formatHours(45 * 60))
        assertEquals("113h", formatHours(113 * 3600 + 45 * 60))

        assertEquals("10h 25m", formatHoursMinutes(10 * 3600 + 25 * 60 + 59))
        assertEquals("0h 45m", formatHoursMinutes(45 * 60))
        assertEquals("0h 0m", formatHoursMinutes(-5))
    }

    @Test
    fun commentStampsAreShort() {
        val nowMs = 1_800_000_000_000L
        val nowSec = nowMs / 1000
        assertEquals("now", relativeShortTime(nowSec - 10, nowMs))
        assertEquals("5m", relativeShortTime(nowSec - 5 * 60, nowMs))
        assertEquals("3h", relativeShortTime(nowSec - 3 * 3600, nowMs))
        assertEquals("2d", relativeShortTime(nowSec - 2 * 86_400, nowMs))
        assertEquals("1w", relativeShortTime(nowSec - 8 * 86_400, nowMs))
    }
}

class RecoveryLinkTest {
    @org.junit.Test fun recognisesRecoveryLinks() {
        val s = com.blatant.latent.data.remote.Supabase
        org.junit.Assert.assertTrue(s.isRecoveryLink("latent://auth#access_token=a&type=recovery"))
        org.junit.Assert.assertTrue(s.isRecoveryLink("latent://auth?code=abc"))
        org.junit.Assert.assertFalse(s.isRecoveryLink("latent://record"))
        org.junit.Assert.assertFalse(s.isRecoveryLink(null))
    }
}
