package com.jssdevops.weightsync.homey

import java.time.Instant

/** A weight as Homey reports it. Either field can be missing, for example before the first weigh-in. */
data class Reading(val kg: Double?, val lastUpdated: Instant?)

/** One person's weight on the scale. [capabilityId] looks like `measure_weight.weight_<person>`. */
data class PersonWeight(
    val capabilityId: String,
    val name: String,
    val reading: Reading,
    /** Homey has no body fat percentage for this scale, only the mass. */
    val fatMassKg: Double? = null,
)

data class ScaleDevice(
    val id: String,
    val name: String,
    /** The room, when Homey includes it. A devices-only key cannot look it up separately. */
    val room: String?,
    val people: List<PersonWeight>,
)

sealed interface HomeyResult<out T> {
    data class Success<T>(val value: T) : HomeyResult<T>

    /** No answer from a Homey: wrong network, wrong address, or Homey is offline. */
    data object Unreachable : HomeyResult<Nothing>

    /** The key is unknown, revoked, or not allowed to read devices. */
    data object KeyRejected : HomeyResult<Nothing>

    data object NotFound : HomeyResult<Nothing>

    /** Homey answered with something this app does not understand. */
    data class Unexpected(val detail: String) : HomeyResult<Nothing>
}
