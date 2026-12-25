package com.jssdevops.weightsync.sync

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.jssdevops.weightsync.health.HealthData
import com.jssdevops.weightsync.health.HealthStore
import com.jssdevops.weightsync.health.WriteAccess
import com.jssdevops.weightsync.health.WriteResult
import com.jssdevops.weightsync.homey.HomeyAddress
import com.jssdevops.weightsync.homey.HomeyApi
import com.jssdevops.weightsync.homey.HomeyResult
import com.jssdevops.weightsync.homey.PersonWeight
import com.jssdevops.weightsync.homey.Reading
import com.jssdevops.weightsync.homey.ScaleDevice
import com.jssdevops.weightsync.settings.CheckResult
import com.jssdevops.weightsync.settings.KeyCipher
import com.jssdevops.weightsync.settings.Problem
import com.jssdevops.weightsync.settings.Selection
import com.jssdevops.weightsync.settings.SettingsStore
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val WEIGHT = "measure_weight.weight_anna"

class SyncEngineTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val start = Instant.parse("2026-03-10T08:00:00Z")
    private val clock = TestClock(start)
    private val homey = FakeHomey()
    private val health = FakeHealth()
    private val alerts = FakeAlerts()
    private val cipher = FakeCipher()
    private lateinit var store: SettingsStore
    private lateinit var engine: SyncEngine

    @Before
    fun setUp() = runBlocking {
        store = SettingsStore(
            PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + Job())) {
                folder.root.resolve("settings.preferences_pb")
            },
            cipher,
        )
        engine = SyncEngine(homey, health, store, alerts, clock)
        store.saveConnection(HomeyAddress.parse("192.168.1.10")!!, "key")
        store.update { it.copy(selection = Selection("scale-1", "Scale", WEIGHT, "Anna")) }
        homey.weigh(57.4, start)
    }

    private suspend fun setUpWithBaseline(kg: Double = 57.4) =
        engine.finishSetup(Baseline.Handled(kg), send = null)

    private fun recordId(time: Instant) = "homey:scale-1:$WEIGHT:${time.toEpochMilli()}"

    @Test
    fun `does nothing before setup is finished`() = runBlocking {
        assertNull(engine.sync())
        assertEquals(0, homey.calls)
    }

    @Test
    fun `skipping the stored weight writes nothing`() = runBlocking {
        setUpWithBaseline()
        assertEquals(CheckResult.NOTHING_NEW, engine.sync())
        assertEquals(emptyMap<String, Weighing>(), health.records)
    }

    @Test
    fun `sending the stored weight at setup writes it once`() = runBlocking {
        engine.finishSetup(Baseline.Handled(57.4), Weighing(57.4, start))
        engine.sync()
        assertEquals(mapOf(recordId(start) to Weighing(57.4, start)), health.records)
    }

    @Test
    fun `a new weight is written once`() = runBlocking {
        setUpWithBaseline()
        homey.weigh(57.1, start)
        assertEquals(CheckResult.SENT, engine.sync())
        assertEquals(CheckResult.NOTHING_NEW, engine.sync())
        assertEquals(1, health.writes)
        assertEquals(57.1, store.current().lastSent!!.weighing.kg, 0.0)
    }

    @Test
    fun `the nightly restart does not create a second record`() = runBlocking {
        setUpWithBaseline()
        homey.weigh(57.1, start)
        engine.sync()
        homey.weigh(57.1, start.plus(Duration.ofHours(20)))
        assertEquals(CheckResult.NOTHING_NEW, engine.sync())
        assertEquals(1, health.records.size)
    }

    @Test
    fun `a failed write is retried with the original time`() = runBlocking {
        setUpWithBaseline()
        homey.weigh(57.1, start)
        health.nextResult = WriteResult.FAILED
        assertEquals(CheckResult.WRITE_FAILED, engine.sync())
        assertEquals(Baseline.Handled(57.4), store.current().baseline)
        assertNull(store.current().lastSent)

        health.nextResult = WriteResult.SUCCESS
        homey.weigh(57.1, start.plus(Duration.ofHours(20))) // The nightly restart gave it a new time.
        assertEquals(CheckResult.SENT, engine.sync())
        assertEquals(mapOf(recordId(start) to Weighing(57.1, start)), health.records)
    }

    @Test
    fun `a missing permission keeps the weight and notifies once`() = runBlocking {
        setUpWithBaseline()
        homey.weigh(57.1, start)
        health.access = WriteAccess.DENIED
        engine.sync()
        engine.sync()
        assertEquals(1, alerts.waiting)
        assertEquals(Problem.HEALTH_PERMISSION, store.current().problem)
        assertEquals(57.1, store.current().pending!!.kg, 0.0)
    }

    @Test
    fun `a waiting weight is sent without Homey once allowed`() = runBlocking {
        setUpWithBaseline()
        homey.weigh(57.1, start)
        health.access = WriteAccess.DENIED
        engine.sync()

        health.access = WriteAccess.ALLOWED
        homey.result = HomeyResult.Unreachable
        engine.sync()
        assertEquals(1, health.records.size)
        assertNull(store.current().problem)
        assertNull(store.current().pending)
    }

    @Test
    fun `a failed write stays visible whatever Homey answers`() = runBlocking {
        setUpWithBaseline()
        homey.weigh(57.1, start)
        health.nextResult = WriteResult.FAILED
        engine.sync()

        homey.weigh(57.4, start) // Back to the handled weight, so Homey has nothing new.
        assertEquals(CheckResult.WRITE_FAILED, engine.sync())
        homey.result = HomeyResult.Unreachable
        assertEquals(CheckResult.WRITE_FAILED, engine.sync())
        assertEquals(CheckResult.WRITE_FAILED, store.current().lastCheck!!.result)
        homey.result = HomeyResult.KeyRejected
        assertEquals(CheckResult.WRITE_FAILED, engine.sync())
        assertEquals(Problem.KEY_REJECTED, store.current().problem)
    }

    @Test
    fun `a newer weight still replaces one that failed`() = runBlocking {
        setUpWithBaseline()
        homey.weigh(57.1, start)
        health.nextResult = WriteResult.FAILED
        engine.sync()
        homey.weigh(56.9, start.plusSeconds(60))
        engine.sync()
        assertEquals(56.9, store.current().pending!!.kg, 0.0)
    }

    @Test
    fun `a newer weight that fails is reported even when the waiting one was sent`() = runBlocking {
        setUpWithBaseline()
        homey.weigh(57.1, start)
        health.nextResult = WriteResult.FAILED
        engine.sync()

        health.nextResult = WriteResult.SUCCESS
        health.failFor = 56.9
        clock.now = start.plusSeconds(90)
        homey.weigh(56.9, start.plusSeconds(60))
        assertEquals(CheckResult.WRITE_FAILED, engine.sync())
        assertEquals(57.1, store.current().lastSent!!.weighing.kg, 0.0)
        assertEquals(56.9, store.current().pending!!.kg, 0.0)

        health.failFor = null
        assertEquals(CheckResult.SENT, engine.sync())
        assertEquals(2, health.records.size)
    }

    @Test
    fun `missing body fat is remembered, and still sent when it appears`() = runBlocking {
        setUpWithBaseline()
        homey.weigh(60.0, start)
        engine.sync()
        assertEquals(false, store.current().bodyFatUnavailable) // The scale may not have updated it yet.

        clock.now = start.plus(Duration.ofMinutes(5))
        engine.sync()
        assertEquals(true, store.current().bodyFatUnavailable)

        homey.weigh(60.0, start, fatMassKg = 15.0)
        engine.sync()
        assertEquals(false, store.current().bodyFatUnavailable)
        assertEquals(1, health.bodyFat.size)
    }

    @Test
    fun `an unavailable Health Connect is retried and not shown as a missing permission`() = runBlocking {
        setUpWithBaseline()
        homey.weigh(57.1, start)
        health.access = WriteAccess.UNAVAILABLE
        assertEquals(CheckResult.WRITE_FAILED, engine.sync())
        assertNull(store.current().problem)
        assertEquals(0, alerts.waiting)

        health.access = WriteAccess.ALLOWED
        assertEquals(CheckResult.SENT, engine.sync())
        assertEquals(1, health.records.size)
    }

    @Test
    fun `a corrected weight with the same time replaces the record`() = runBlocking {
        setUpWithBaseline()
        homey.weigh(57.1, start)
        engine.sync()
        homey.weigh(57.2, start)
        assertEquals(CheckResult.SENT, engine.sync())
        assertEquals(mapOf(recordId(start) to Weighing(57.2, start)), health.records)

        engine.undoLast()
        homey.weigh(57.3, start)
        engine.sync()
        assertEquals(mapOf(recordId(start) to Weighing(57.3, start)), health.records)
    }

    @Test
    fun `missing, unreadable and rejected keys are told apart`() = runBlocking {
        setUpWithBaseline()
        cipher.readable = false
        assertEquals(CheckResult.NEEDS_ATTENTION, engine.sync())
        assertEquals(Problem.KEY_UNREADABLE, store.current().problem)
        assertEquals(0, homey.calls)

        cipher.readable = true
        homey.result = HomeyResult.KeyRejected
        engine.sync()
        assertEquals(Problem.KEY_REJECTED, store.current().problem)

        val empty = SettingsStore(
            PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + Job())) {
                folder.root.resolve("empty.preferences_pb")
            },
            cipher,
        )
        empty.update { it.copy(setupDone = true) }
        SyncEngine(homey, health, empty, alerts, clock).sync()
        assertEquals(Problem.KEY_MISSING, empty.current().problem)
    }

    @Test
    fun `body fat waits until the scale has updated it, and is sent once`() = runBlocking {
        setUpWithBaseline()
        homey.weigh(60.0, start, fatMassKg = 9.0) // Still from the previous weigh-in.
        assertEquals(CheckResult.SENT, engine.sync())
        assertEquals(emptyMap<String, Double>(), health.bodyFat)

        homey.weigh(60.0, start, fatMassKg = 15.0)
        clock.now = start.plus(Duration.ofMinutes(2))
        engine.sync()
        assertEquals(mapOf(recordId(start) + ":body-fat" to 25.0), health.bodyFat)
        assertEquals(25.0, store.current().lastSent!!.bodyFatPercent!!, 0.0)

        homey.weigh(60.0, start, fatMassKg = 18.0)
        engine.sync()
        assertEquals(listOf(25.0), health.bodyFat.values.toList())
    }

    @Test
    fun `body fat of a newer weight is never paired with the sent one`() = runBlocking {
        setUpWithBaseline()
        homey.weigh(60.0, start)
        engine.sync()
        clock.now = start.plus(Duration.ofMinutes(5))
        homey.weigh(61.0, clock.now, fatMassKg = 15.0)
        engine.sync()
        assertEquals(emptyMap<String, Double>(), health.bodyFat)
    }

    @Test
    fun `refusing body fat does not affect the weight`() = runBlocking {
        setUpWithBaseline()
        health.bodyFatAccess = WriteAccess.DENIED
        clock.now = start.plus(Duration.ofMinutes(5))
        homey.weigh(60.0, start, fatMassKg = 15.0)
        assertEquals(CheckResult.SENT, engine.sync())
        assertNull(store.current().problem)
        assertEquals(0, alerts.waiting)
        assertEquals(emptyMap<String, Double>(), health.bodyFat)
    }

    @Test
    fun `a failed body fat write is reported and retried`() = runBlocking {
        setUpWithBaseline()
        health.bodyFatResult = WriteResult.FAILED
        clock.now = start.plus(Duration.ofMinutes(5))
        homey.weigh(60.0, start, fatMassKg = 15.0)
        assertEquals(CheckResult.BODY_FAT_FAILED, engine.sync())
        assertEquals(1, health.records.size)
        health.bodyFatResult = WriteResult.SUCCESS
        engine.sync()
        assertEquals(1, health.bodyFat.size)
        assertEquals(1, health.writes)
    }

    @Test
    fun `undo removes body fat too`() = runBlocking {
        setUpWithBaseline()
        clock.now = start.plus(Duration.ofMinutes(5))
        homey.weigh(60.0, start, fatMassKg = 15.0)
        engine.sync()
        engine.undoLast()
        engine.sync()
        assertEquals(0, health.bodyFat.size + health.records.size)
    }

    @Test
    fun `implausible body fat is not sent`() {
        assertEquals(25.0, BodyFat.percent(15.0, 60.0)!!, 0.0)
        for (fatMass in listOf(null, Double.NaN, 0.01, 59.0)) assertNull(BodyFat.percent(fatMass, 60.0))
    }

    @Test
    fun `undo removes the record and does not send it again`() = runBlocking {
        setUpWithBaseline()
        homey.weigh(63.0, start)
        engine.sync()
        assertEquals(WriteResult.SUCCESS, engine.undoLast())
        assertEquals(CheckResult.NOTHING_NEW, engine.sync())
        assertEquals(emptyMap<String, Weighing>(), health.records)

        homey.weigh(57.4, start.plusSeconds(60)) // The right person steps on the scale.
        assertEquals(CheckResult.SENT, engine.sync())
    }

    @Test
    fun `a failed undo keeps the last weight`() = runBlocking {
        setUpWithBaseline()
        homey.weigh(57.1, start)
        engine.sync()
        health.nextResult = WriteResult.NO_PERMISSION
        assertEquals(WriteResult.NO_PERMISSION, engine.undoLast())
        assertNotNull(store.current().lastSent)
    }

    @Test
    fun `Homey problems are reported and cleared on recovery`() = runBlocking {
        setUpWithBaseline()
        homey.result = HomeyResult.KeyRejected
        engine.sync()
        assertEquals(Problem.KEY_REJECTED, store.current().problem)
        homey.result = HomeyResult.NotFound
        engine.sync()
        assertEquals(Problem.DEVICE_MISSING, store.current().problem)
        homey.result = HomeyResult.Success(ScaleDevice("scale-1", "Scale", null, emptyList()))
        engine.sync()
        assertEquals(Problem.READING_MISSING, store.current().problem)
        homey.weigh(57.4, start)
        engine.sync()
        assertNull(store.current().problem)
    }

    @Test
    fun `losing contact warns once after seven days, and again after a new outage`() = runBlocking {
        setUpWithBaseline()
        homey.result = HomeyResult.Unreachable
        clock.now = start.plus(Duration.ofDays(6))
        engine.sync()
        engine.checkContact()
        assertEquals(0, alerts.lost)
        clock.now = start.plus(Duration.ofDays(7))
        engine.checkContact()
        engine.checkContact()
        assertEquals(1, alerts.lost)

        homey.weigh(57.4, start)
        engine.sync()
        clock.now = start.plus(Duration.ofDays(14))
        engine.checkContact()
        assertEquals(2, alerts.lost)
    }

    private class TestClock(var now: Instant) : Clock() {
        override fun instant() = now
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId) = this
    }

    private class FakeCipher : KeyCipher {
        var readable = true
        override fun encrypt(plaintext: String) = plaintext.reversed()
        override fun decrypt(ciphertext: String) = ciphertext.reversed().takeIf { readable }
    }

    private class FakeHomey : HomeyApi {
        var result: HomeyResult<ScaleDevice> = HomeyResult.Unreachable
        var calls = 0

        fun weigh(kg: Double, at: Instant, fatMassKg: Double? = null) {
            val person = PersonWeight(WEIGHT, "Anna", Reading(kg, at), fatMassKg)
            result = HomeyResult.Success(ScaleDevice("scale-1", "Scale", null, listOf(person)))
        }

        override suspend fun scales(address: HomeyAddress, apiKey: String) = error("not used by the engine")

        override suspend fun scale(address: HomeyAddress, apiKey: String, deviceId: String): HomeyResult<ScaleDevice> {
            assertEquals("key", apiKey)
            calls++
            return result
        }
    }

    /** Like Health Connect, reports success but ignores a version that is not higher than the stored one. */
    private class FakeHealth : HealthStore {
        val records = mutableMapOf<String, Weighing>()
        val bodyFat = mutableMapOf<String, Double>()
        var bodyFatAccess = WriteAccess.ALLOWED
        var bodyFatResult = WriteResult.SUCCESS
        private val versions = mutableMapOf<String, Long>()
        var access = WriteAccess.ALLOWED
        var nextResult = WriteResult.SUCCESS
        var failFor: Double? = null
        var writes = 0

        override suspend fun writeAccess(data: HealthData) = if (data == HealthData.WEIGHT) access else bodyFatAccess

        override suspend fun write(weighing: Weighing, recordId: String, version: Long): WriteResult {
            writes++
            if (weighing.kg == failFor) return WriteResult.FAILED
            if (nextResult == WriteResult.SUCCESS && version > (versions[recordId] ?: -1)) {
                records[recordId] = weighing
                versions[recordId] = version
            }
            return nextResult
        }

        override suspend fun writeBodyFat(percent: Double, time: Instant, recordId: String, version: Long): WriteResult {
            if (bodyFatResult == WriteResult.SUCCESS) bodyFat[recordId] = percent
            return bodyFatResult
        }

        override suspend fun delete(data: HealthData, recordId: String): WriteResult {
            if (nextResult == WriteResult.SUCCESS) {
                if (data == HealthData.WEIGHT) records.remove(recordId) else bodyFat.remove(recordId)
            }
            return nextResult
        }
    }

    private class FakeAlerts : Alerts {
        var waiting = 0
        var lost = 0
        override fun weightWaiting() { waiting++ }
        override fun clearWeightWaiting() = Unit
        override fun noContact() { lost++ }
        override fun clearNoContact() = Unit
    }
}
