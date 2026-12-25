package com.jssdevops.weightsync.sync

import com.jssdevops.weightsync.health.WeightStore
import com.jssdevops.weightsync.health.WriteAccess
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
import com.jssdevops.weightsync.settings.StoredKey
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
        val fetched = fetchAndSend()
        val result = when {
            flushed == null -> fetched
            // Homey was still read, for a newer weight and the contact time, but that must not hide the failure.
            store.current().pending != null -> flushed
            flushed == CheckResult.SENT && fetched == CheckResult.NOTHING_NEW -> CheckResult.SENT
            else -> fetched
        }
        store.update { it.copy(lastCheck = LastCheck(result, clock.instant())) }
        result
    }

    /** Finishes setup. [send] is null when the stored weight is skipped or there is none. */
    suspend fun finishSetup(baseline: Baseline, send: Weighing?): Unit = mutex.withLock {
        store.update {
            it.copy(
                setupDone = true,
                baseline = baseline,
                pending = null,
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
            store.update { it.withPending(send) }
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
        val key = when (val stored = store.apiKey()) {
            StoredKey.Missing -> return needsAttention(Problem.KEY_MISSING)
            StoredKey.Unreadable -> return needsAttention(Problem.KEY_UNREADABLE)
            is StoredKey.Available -> stored.value
        }
        if (address == null || selection == null) return needsAttention(Problem.DEVICE_MISSING)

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
                if (alreadyWaiting != true) store.update { it.withPending(decision.weighing) }
                sendPending()
            }
        }
    }

    private suspend fun sendPending(): CheckResult {
        val state = store.current()
        val pending = state.pending ?: return CheckResult.NOTHING_NEW
        val selection = state.selection ?: return CheckResult.NOTHING_NEW
        when (health.writeAccess()) {
            WriteAccess.ALLOWED -> Unit
            WriteAccess.DENIED -> return weightWaiting()
            WriteAccess.UNAVAILABLE -> return CheckResult.WRITE_FAILED
        }

        val recordId = recordId(selection, pending.time)
        return when (health.write(pending, recordId, state.recordVersion)) {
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

    companion object {
        val NO_CONTACT_LIMIT: Duration = Duration.ofDays(7)

        fun hasLostContact(state: AppState, now: Instant): Boolean =
            state.setupDone && state.lastContactAt != null &&
                Duration.between(state.lastContactAt, now) >= NO_CONTACT_LIMIT

        fun recordId(selection: Selection, time: Instant): String =
            "homey:${selection.deviceId}:${selection.capabilityId}:${time.toEpochMilli()}"
    }
}
