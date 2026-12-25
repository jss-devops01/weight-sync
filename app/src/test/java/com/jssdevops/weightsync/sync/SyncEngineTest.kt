package com.jssdevops.weightsync.sync

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.jssdevops.weightsync.health.WeightStore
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
    private lateinit var store: SettingsStore
    private lateinit var engine: SyncEngine

    @Before
    fun setUp() = runBlocking {
        store = SettingsStore(
            PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + Job())) {
                folder.root.resolve("settings.preferences_pb")
            },
            ReversingCipher,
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
        health.permitted = false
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
        health.permitted = false
        engine.sync()

        health.permitted = true
        homey.result = HomeyResult.Unreachable
        engine.sync()
        assertEquals(1, health.records.size)
        assertNull(store.current().problem)
        assertNull(store.current().pending)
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

    private object ReversingCipher : KeyCipher {
        override fun encrypt(plaintext: String) = plaintext.reversed()
        override fun decrypt(ciphertext: String) = ciphertext.reversed()
    }

    private class FakeHomey : HomeyApi {
        var result: HomeyResult<ScaleDevice> = HomeyResult.Unreachable
        var calls = 0

        fun weigh(kg: Double, at: Instant) {
            val person = PersonWeight(WEIGHT, "Anna", Reading(kg, at))
            result = HomeyResult.Success(ScaleDevice("scale-1", "Scale", null, listOf(person)))
        }

        override suspend fun scales(address: HomeyAddress, apiKey: String) = error("not used by the engine")

        override suspend fun scale(address: HomeyAddress, apiKey: String, deviceId: String): HomeyResult<ScaleDevice> {
            assertEquals("key", apiKey)
            calls++
            return result
        }
    }

    private class FakeHealth : WeightStore {
        val records = mutableMapOf<String, Weighing>()
        var permitted = true
        var nextResult = WriteResult.SUCCESS
        var writes = 0

        override suspend fun canWrite() = permitted

        override suspend fun write(weighing: Weighing, recordId: String): WriteResult {
            writes++
            if (nextResult == WriteResult.SUCCESS) records[recordId] = weighing
            return nextResult
        }

        override suspend fun delete(recordId: String): WriteResult {
            if (nextResult == WriteResult.SUCCESS) records.remove(recordId)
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
