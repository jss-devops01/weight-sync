package com.jssdevops.weightsync.sync

import com.jssdevops.weightsync.health.WeightStore
import com.jssdevops.weightsync.health.WriteResult
import com.jssdevops.weightsync.homey.HomeyApi
import com.jssdevops.weightsync.homey.HomeyResult
import com.jssdevops.weightsync.homey.ScaleDevice
import com.jssdevops.weightsync.settings.AppState
import com.jssdevops.weightsync.settings.CheckResult
import com.jssdevops.weightsync.settings.LastCheck
import com.jssdevops.weightsync.settings.Problem
import com.jssdevops.weightsync.settings.Selection
import com.jssdevops.weightsync.settings.SentWeight
import com.jssdevops.weightsync.settings.SettingsStore
import java.time.Clock
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

interface Alerts {
    fun weightWaiting()
    fun clearWeightWaiting()
    fun noContact()
    fun clearNoContact()
}

/** One sync, shared by the background worker and the "Sync now" button. */
class SyncEngine(
    private val homey: HomeyApi,
    private val health: WeightStore,
    private val store: SettingsStore,
    private val alerts: Alerts,
    private val clock: Clock = Clock.systemUTC(),
) {
    /** Keeps the worker, the button and undo from interleaving. */
    private val mutex = Mutex()

    /** Returns null when setup is not finished. */
    suspend fun sync(): CheckResult? = mutex.withLock {
        if (!store.current().setupDone) return null
        // A weight that is already on this phone can be sent without Homey.
        val flushed = if (store.current().pending != null) sendPending() else null
        val result = combine(flushed, fetchAndSend())
        store.update { it.copy(lastCheck = LastCheck(result, clock.instant())) }
        result
    }

    /** Finishes setup. [send] is null when the stored weight is skipped or there is none. */
    suspend fun finishSetup(baseline: Baseline, send: Weighing?): Unit = mutex.withLock {
        store.update {
            it.copy(
                setupDone = true,
                baseline = baseline,
                pending = send,
                lastSent = null,
                problem = null,
                lastContactAt = clock.instant(),
                noContactNotified = false,
                lastCheck = null,
            )
        }
        alerts.clearWeightWaiting()
        alerts.clearNoContact()
        if (send != null) {
            val result = sendPending()
            store.update { it.copy(lastCheck = LastCheck(result, clock.instant())) }
        }
    }

    /** Removes the last weight. Its value stays handled, so the next sync does not send it again. */
    suspend fun undoLast(): WriteResult = mutex.withLock {
        val sent = store.current().lastSent ?: return WriteResult.SUCCESS
        val result = health.delete(sent.recordId)
        if (result == WriteResult.SUCCESS) store.update { it.copy(lastSent = null, lastCheck = null) }
        result
    }

    /** Warns once per outage. Runs separately from [sync], which waits for Wi-Fi. */
    suspend fun checkContact(): Unit = mutex.withLock {
        val state = store.current()
        if (!state.noContactNotified && hasLostContact(state, clock.instant())) {
            alerts.noContact()
            store.update { it.copy(noContactNotified = true) }
        }
    }

    private suspend fun fetchAndSend(): CheckResult {
        val state = store.current()
        val address = state.address
        val selection = state.selection
        val key = store.apiKey()
        if (address == null || selection == null || key == null) return needsAttention(Problem.KEY_REJECTED)

        return when (val response = homey.scale(address, key, selection.deviceId)) {
            HomeyResult.Unreachable -> CheckResult.HOMEY_UNREACHABLE
            is HomeyResult.Unexpected -> CheckResult.HOMEY_UNEXPECTED
            HomeyResult.KeyRejected -> needsAttention(Problem.KEY_REJECTED)
            HomeyResult.NotFound -> needsAttention(Problem.DEVICE_MISSING)
            is HomeyResult.Success -> {
                recordContact()
                handleDevice(response.value, selection)
            }
        }
    }

    private suspend fun recordContact() {
        store.update {
            it.copy(
                lastContactAt = clock.instant(),
                noContactNotified = false,
                // The permission problem is about Health Connect, so contact with Homey does not solve it.
                problem = it.problem.takeIf { problem -> problem == Problem.HEALTH_PERMISSION },
            )
        }
        alerts.clearNoContact()
    }

    private suspend fun handleDevice(device: ScaleDevice, selection: Selection): CheckResult {
        val person = device.people.find { it.capabilityId == selection.capabilityId }
            ?: return needsAttention(Problem.READING_MISSING)
        val state = store.current()
        return when (val decision = SyncDecider.decide(person.reading, state.baseline, clock.instant())) {
            Decision.NoUsableWeight -> CheckResult.NO_USABLE_WEIGHT
            Decision.AlreadyHandled -> CheckResult.NOTHING_NEW
            is Decision.ReviewFirst -> {
                store.update { it.copy(baseline = Baseline.Handled(decision.weighing.kg)) }
                CheckResult.NOTHING_NEW
            }
            is Decision.Send -> {
                // Saved before writing. If the write fails, the retry keeps the original time and record ID, even
                // when the nightly restart has given the same weight a new time.
                val alreadyWaiting = state.pending?.let { SyncDecider.isSameWeight(it.kg, decision.weighing.kg) }
                if (alreadyWaiting != true) store.update { it.copy(pending = decision.weighing) }
                sendPending()
            }
        }
    }

    private suspend fun sendPending(): CheckResult {
        val state = store.current()
        val pending = state.pending ?: return CheckResult.NOTHING_NEW
        val selection = state.selection ?: return CheckResult.NOTHING_NEW
        if (!health.canWrite()) return weightWaiting()

        val recordId = recordId(selection, pending.time)
        return when (health.write(pending, recordId)) {
            WriteResult.NO_PERMISSION -> weightWaiting()
            WriteResult.FAILED -> CheckResult.WRITE_FAILED
            WriteResult.SUCCESS -> {
                store.update {
                    it.copy(
                        baseline = Baseline.Handled(pending.kg),
                        pending = null,
                        lastSent = SentWeight(pending, clock.instant(), recordId),
                        problem = it.problem.takeIf { problem -> problem != Problem.HEALTH_PERMISSION },
                    )
                }
                alerts.clearWeightWaiting()
                CheckResult.SENT
            }
        }
    }

    private suspend fun weightWaiting(): CheckResult {
        // Notify once, not on every run until the permission is back.
        val alreadyKnown = store.current().problem == Problem.HEALTH_PERMISSION
        if (!alreadyKnown) alerts.weightWaiting()
        return needsAttention(Problem.HEALTH_PERMISSION)
    }

    private suspend fun needsAttention(problem: Problem): CheckResult {
        store.update { it.copy(problem = problem) }
        return CheckResult.NEEDS_ATTENTION
    }

    /** A weight that was sent from the phone is still worth reporting when Homey then had nothing new. */
    private fun combine(flushed: CheckResult?, fetched: CheckResult): CheckResult =
        if (flushed == CheckResult.SENT && fetched == CheckResult.NOTHING_NEW) CheckResult.SENT else fetched

    companion object {
        val NO_CONTACT_LIMIT: Duration = Duration.ofDays(7)

        fun hasLostContact(state: AppState, now: Instant): Boolean =
            state.setupDone && state.lastContactAt != null &&
                Duration.between(state.lastContactAt, now) >= NO_CONTACT_LIMIT

        fun recordId(selection: Selection, time: Instant): String =
            "homey:${selection.deviceId}:${selection.capabilityId}:${time.toEpochMilli()}"
    }
}
