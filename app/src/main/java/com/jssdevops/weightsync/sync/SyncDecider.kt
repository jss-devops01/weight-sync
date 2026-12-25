package com.jssdevops.weightsync.sync

import com.jssdevops.weightsync.homey.Reading
import java.time.Instant
import kotlin.math.abs

/** A usable weight with the time it was measured. */
data class Weighing(val kg: Double, val time: Instant)

/** What the app already knows about the selected person's weight. */
sealed interface Baseline {
    /** The stored weight has not been reviewed yet. */
    data object NotSet : Baseline

    /** Setup finished while Homey had no weight, so the next one is a real weigh-in. */
    data object NoWeightYet : Baseline

    /** The last weight that was sent, skipped or undone. */
    data class Handled(val kg: Double) : Baseline
}

sealed interface Decision {
    data object NoUsableWeight : Decision
    data class ReviewFirst(val weighing: Weighing) : Decision
    data object AlreadyHandled : Decision
    data class Send(val weighing: Weighing) : Decision
}

/**
 * Decides whether a reading is a new weigh-in.
 *
 * The scale's controller restarts every night and publishes its saved weights again, which gives an old weight a
 * new timestamp. Only a changed weight therefore counts as new. The cost is that two weigh-ins in a row with
 * exactly the same weight count as one.
 */
object SyncDecider {
    private val PLAUSIBLE_KG = 20.0..250.0

    /** Below the scale's 0.05 kg resolution, but above any rounding difference. */
    private const val SAME_WEIGHT_KG = 0.01

    fun decide(reading: Reading, baseline: Baseline, now: Instant): Decision {
        val kg = reading.kg?.takeIf { it in PLAUSIBLE_KG } ?: return Decision.NoUsableWeight
        // Health Connect refuses records in the future, and Homey's clock can run slightly ahead.
        val time = reading.lastUpdated?.let { minOf(it, now) } ?: return Decision.NoUsableWeight
        val weighing = Weighing(kg, time)
        return when (baseline) {
            Baseline.NotSet -> Decision.ReviewFirst(weighing)
            Baseline.NoWeightYet -> Decision.Send(weighing)
            is Baseline.Handled ->
                if (isSameWeight(kg, baseline.kg)) Decision.AlreadyHandled else Decision.Send(weighing)
        }
    }

    fun isSameWeight(a: Double, b: Double): Boolean = abs(a - b) < SAME_WEIGHT_KG
}
