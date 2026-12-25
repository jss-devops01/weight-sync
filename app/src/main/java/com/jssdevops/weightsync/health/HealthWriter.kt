package com.jssdevops.weightsync.health

import android.content.Context
import android.os.RemoteException
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Percentage
import com.jssdevops.weightsync.sync.Weighing
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import kotlin.reflect.KClass
import kotlinx.coroutines.CancellationException

enum class WriteResult { SUCCESS, NO_PERMISSION, FAILED }

/** [UNAVAILABLE] means Health Connect did not answer, which says nothing about the permission. */
enum class WriteAccess { ALLOWED, DENIED, UNAVAILABLE }

/** What the app may write, as last read from Health Connect. */
data class HealthAccess(val weight: WriteAccess, val bodyFat: WriteAccess) {
    fun of(data: HealthData): WriteAccess = when (data) {
        HealthData.WEIGHT -> weight
        HealthData.BODY_FAT -> bodyFat
    }

    /** What the person can still allow. */
    val denied: Set<HealthData> get() = HealthData.entries.filterTo(mutableSetOf()) { of(it) == WriteAccess.DENIED }
}

enum class HealthData(internal val record: KClass<out Record>) {
    WEIGHT(WeightRecord::class),
    BODY_FAT(BodyFatRecord::class);

    val permission: String get() = HealthPermission.getWritePermission(record)
}

interface HealthStore {
    suspend fun writeAccess(data: HealthData): WriteAccess

    /**
     * Writes the weight. Repeating the call with the same [recordId] never creates a second record.
     *
     * Health Connect replaces an existing record only when [version] is higher, and otherwise ignores the call
     * without reporting it. A retry keeps its version; a different weight needs a new one.
     */
    suspend fun write(weighing: Weighing, recordId: String, version: Long): WriteResult

    /** Writes body fat for the weigh-in at [time]. [recordId] and [version] work as in [write]. */
    suspend fun writeBodyFat(percent: Double, time: Instant, recordId: String, version: Long): WriteResult

    suspend fun delete(data: HealthData, recordId: String): WriteResult
}

class HealthWriter(private val context: Context) : HealthStore {

    override suspend fun writeAccess(data: HealthData): WriteAccess =
        try {
            val granted = client().permissionController.getGrantedPermissions()
            if (data.permission in granted) WriteAccess.ALLOWED else WriteAccess.DENIED
        } catch (e: Exception) {
            if (!e.isHealthConnectFailure()) throw e
            WriteAccess.UNAVAILABLE
        }

    override suspend fun write(weighing: Weighing, recordId: String, version: Long): WriteResult = attempt {
        client().insertRecords(
            listOf(
                WeightRecord(
                    time = weighing.time,
                    zoneOffset = ZoneId.systemDefault().rules.getOffset(weighing.time),
                    weight = Mass.kilograms(weighing.kg),
                    metadata = metadata(recordId, version),
                ),
            ),
        )
    }

    override suspend fun writeBodyFat(
        percent: Double,
        time: Instant,
        recordId: String,
        version: Long,
    ): WriteResult = attempt {
        client().insertRecords(
            listOf(
                BodyFatRecord(
                    time = time,
                    zoneOffset = ZoneId.systemDefault().rules.getOffset(time),
                    percentage = Percentage(percent),
                    metadata = metadata(recordId, version),
                ),
            ),
        )
    }

    private fun metadata(recordId: String, version: Long) = Metadata.activelyRecorded(
        device = Device(type = Device.TYPE_SCALE),
        clientRecordId = recordId,
        clientRecordVersion = version,
    )

    override suspend fun delete(data: HealthData, recordId: String): WriteResult = attempt {
        client().deleteRecords(
            recordType = data.record,
            recordIdsList = emptyList(),
            clientRecordIdsList = listOf(recordId),
        )
    }

    private suspend fun attempt(block: suspend () -> Unit): WriteResult =
        try {
            block()
            WriteResult.SUCCESS
        } catch (_: SecurityException) {
            WriteResult.NO_PERMISSION
        } catch (e: Exception) {
            if (!e.isHealthConnectFailure()) throw e
            WriteResult.FAILED
        }

    private fun client() = HealthConnectClient.getOrCreate(context)

    /** The failures Health Connect documents. Anything else, including cancellation, must not be swallowed. */
    private fun Exception.isHealthConnectFailure() = when (this) {
        is CancellationException -> false
        is RemoteException, is IOException, is IllegalStateException, is UnsupportedOperationException -> true
        else -> false
    }
}
