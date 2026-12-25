package com.jssdevops.weightsync.settings

import com.jssdevops.weightsync.homey.HomeyAddress
import com.jssdevops.weightsync.sync.Baseline
import com.jssdevops.weightsync.sync.Weighing
import java.time.Instant

data class Selection(
    val deviceId: String,
    val deviceName: String,
    val capabilityId: String,
    val personName: String,
)

data class SentWeight(
    val weighing: Weighing,
    val sentAt: Instant,
    val recordId: String,
    /** Set once body fat for this weigh-in is in Health Connect too. */
    val bodyFatPercent: Double? = null,
) {
    val bodyFatRecordId: String get() = "$recordId:body-fat"
}

sealed interface StoredKey {
    data object Missing : StoredKey

    /** A key is stored, but this phone can no longer decrypt it, for example after a Keystore reset. */
    data object Unreadable : StoredKey

    data class Available(val value: String) : StoredKey
}

/** A problem that needs the user. Being offline for a while is not one. */
enum class Problem { KEY_MISSING, KEY_UNREADABLE, KEY_REJECTED, READING_MISSING, DEVICE_MISSING, HEALTH_PERMISSION }

enum class CheckResult { SENT, NOTHING_NEW, NO_USABLE_WEIGHT, HOMEY_UNREACHABLE, HOMEY_UNEXPECTED, NEEDS_ATTENTION, WRITE_FAILED, BODY_FAT_FAILED }

data class LastCheck(val result: CheckResult, val at: Instant)

/** Everything the app remembers, apart from the API key. */
data class AppState(
    val address: HomeyAddress? = null,
    val selection: Selection? = null,
    val setupDone: Boolean = false,
    val baseline: Baseline = Baseline.NotSet,
    /** A new weight that has not reached Health Connect yet. */
    val pending: Weighing? = null,
    /** Goes up with every new [pending] weight, so that a corrected weight replaces its earlier record. */
    val recordVersion: Long = 1,
    val lastSent: SentWeight? = null,
    /** Body fat for [lastSent] still has to be sent. */
    val bodyFatDue: Boolean = false,
    /** At the last check, Homey had no usable fat mass for [lastSent], although the scale had time to update it. */
    val bodyFatUnavailable: Boolean = false,
    val lastContactAt: Instant? = null,
    val noContactNotified: Boolean = false,
    val problem: Problem? = null,
    val lastCheck: LastCheck? = null,
) {
    fun withPending(weighing: Weighing) = copy(pending = weighing, recordVersion = recordVersion + 1)
}
