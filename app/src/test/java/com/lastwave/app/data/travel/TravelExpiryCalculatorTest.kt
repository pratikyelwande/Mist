package com.lastwave.app.data.travel

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

class TravelExpiryCalculatorTest {

    @Test
    fun threeDayPreset_keepsTracksThroughSelectedEndTimeOnDayThree() {
        val zone = ZoneId.of("Asia/Kolkata")
        val start = ZonedDateTime.of(2026, 12, 28, 14, 30, 0, 0, zone).toInstant().toEpochMilli()
        val endTime = LocalTime.of(22, 0)

        val expiresAt = TravelExpiryCalculator.computePresetExpiresAtMs(
            startMs = start,
            days = 3,
            endTime = endTime,
            zoneId = zone,
        )

        val expected = ZonedDateTime.of(2026, 12, 31, 22, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertThat(expiresAt).isEqualTo(expected)
    }

    @Test
    fun explicitDateAndTime_matchesExactZoneInstant() {
        val zone = ZoneId.of("UTC")
        val expiresAt = TravelExpiryCalculator.computeExplicitExpiresAtMs(
            endDate = LocalDate.of(2027, 1, 5),
            endTime = LocalTime.of(18, 45),
            zoneId = zone,
        )
        val expected = ZonedDateTime.of(2027, 1, 5, 18, 45, 0, 0, zone).toInstant().toEpochMilli()
        assertThat(expiresAt).isEqualTo(expected)
    }

    @Test
    fun formatDeadline_producesNonEmptyLocalizedTimestamp() {
        val zone = ZoneId.of("Asia/Kolkata")
        val ms = ZonedDateTime.of(2026, 12, 31, 22, 0, 0, 0, zone).toInstant().toEpochMilli()
        val formatted = TravelExpiryCalculator.formatDeadline(ms, zone.id, Locale.US)
        assertThat(formatted).contains("2026")
        assertThat(formatted).contains("31")
    }
}
