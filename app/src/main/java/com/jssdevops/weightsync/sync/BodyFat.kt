package com.jssdevops.weightsync.sync

import java.time.Duration
import java.time.Instant

object BodyFat {
    /** Below or above this, the formula or the measurement went wrong. */
    private val PLAUSIBLE_PERCENT = 3.0..60.0

    /**
     * The scale's controller works out body fat and then fat mass, each on its own 30 second timer. Until both have
     * run, Homey still pairs the new weight with the fat mass of the previous weigh-in.
     */
    private val SETTLE_TIME: Duration = Duration.ofMinutes(2)

    fun isSettled(weighedAt: Instant, now: Instant): Boolean =
        Duration.between(weighedAt, now) >= SETTLE_TIME

    /** Returns null when there is no usable value. */
    fun percent(fatMassKg: Double?, weightKg: Double): Double? =
        fatMassKg?.let { it / weightKg * 100 }?.takeIf { it in PLAUSIBLE_PERCENT }
}
