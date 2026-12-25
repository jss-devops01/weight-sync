package com.jssdevops.weightsync.sync

import com.jssdevops.weightsync.homey.Reading
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncDeciderTest {
    private val now = Instant.parse("2026-03-10T08:00:00Z")
    private val weighedAt = Instant.parse("2026-03-10T07:12:00Z")

    private fun decide(kg: Double?, baseline: Baseline, time: Instant? = weighedAt) =
        SyncDecider.decide(Reading(kg, time), baseline, now)

    @Test
    fun `same weight with a new timestamp is skipped`() {
        assertEquals(Decision.AlreadyHandled, decide(57.4, Baseline.Handled(57.4)))
    }

    @Test
    fun `a rounding difference is not a new weight`() {
        assertEquals(Decision.AlreadyHandled, decide(57.400001525, Baseline.Handled(57.4)))
    }

    @Test
    fun `the smallest step of the scale is a new weight`() {
        assertEquals(Decision.Send(Weighing(57.45, weighedAt)), decide(57.45, Baseline.Handled(57.4)))
    }

    @Test
    fun `new weight is accepted after several days offline`() {
        val days = Instant.parse("2026-03-04T07:00:00Z")
        assertEquals(Decision.Send(Weighing(56.9, days)), decide(56.9, Baseline.Handled(57.4), days))
    }

    @Test
    fun `first run asks for a review instead of sending`() {
        assertEquals(Decision.ReviewFirst(Weighing(57.4, weighedAt)), decide(57.4, Baseline.NotSet))
    }

    @Test
    fun `first weight after an empty setup is sent`() {
        assertEquals(Decision.Send(Weighing(57.4, weighedAt)), decide(57.4, Baseline.NoWeightYet))
    }

    @Test
    fun `missing and implausible weights are rejected`() {
        for (kg in listOf(null, Double.NaN, Double.POSITIVE_INFINITY, -1.0, 0.0, 19.9, 250.1)) {
            assertEquals("$kg", Decision.NoUsableWeight, decide(kg, Baseline.Handled(57.4)))
        }
    }

    @Test
    fun `a weight without a time is rejected`() {
        assertEquals(Decision.NoUsableWeight, decide(57.0, Baseline.Handled(57.4), time = null))
    }

    @Test
    fun `a time in the future becomes now`() {
        assertEquals(
            Decision.Send(Weighing(57.0, now)),
            decide(57.0, Baseline.Handled(57.4), now.plusSeconds(30)),
        )
    }
}
