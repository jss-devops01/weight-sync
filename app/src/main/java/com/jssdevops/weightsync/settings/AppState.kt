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

data class SentWeight(val weighing: Weighing, val sentAt: Instant, val recordId: String)

/** A problem that needs the user. Being offline for a while is not one. */
enum class Problem { KEY_REJECTED, READING_MISSING, DEVICE_MISSING, HEALTH_PERMISSION }

enum class CheckResult { SENT, NOTHING_NEW, NO_USABLE_WEIGHT, HOMEY_UNREACHABLE, HOMEY_UNEXPECTED, NEEDS_ATTENTION, WRITE_FAILED }

data class LastCheck(val result: CheckResult, val at: Instant)

/** Everything the app remembers, apart from the API key. */
data class AppState(
    val address: HomeyAddress? = null,
    val selection: Selection? = null,
    val setupDone: Boolean = false,
    val baseline: Baseline = Baseline.NotSet,
    /** A new weight that has not reached Health Connect yet. */
    val pending: Weighing? = null,
    val lastSent: SentWeight? = null,
    val lastContactAt: Instant? = null,
    val noContactNotified: Boolean = false,
    val problem: Problem? = null,
    val lastCheck: LastCheck? = null,
)
