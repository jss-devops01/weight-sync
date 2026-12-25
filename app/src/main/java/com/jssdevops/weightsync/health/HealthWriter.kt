package com.jssdevops.weightsync.health

import android.content.Context
import android.os.RemoteException
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Mass
import com.jssdevops.weightsync.sync.Weighing
import java.io.IOException
import java.time.ZoneId
import kotlinx.coroutines.CancellationException

enum class WriteResult { SUCCESS, NO_PERMISSION, FAILED }

/** [UNAVAILABLE] means Health Connect did not answer, which says nothing about the permission. */
enum class WriteAccess { ALLOWED, DENIED, UNAVAILABLE }

interface WeightStore {
    suspend fun writeAccess(): WriteAccess

    /**
     * Writes the weight. Repeating the call with the same [recordId] never creates a second record.
     *
     * Health Connect replaces an existing record only when [version] is higher, and otherwise ignores the call
     * without reporting it. A retry keeps its version; a different weight needs a new one.
     */
    suspend fun write(weighing: Weighing, recordId: String, version: Long): WriteResult

    suspend fun delete(recordId: String): WriteResult
}

class HealthWriter(private val context: Context) : WeightStore {

    override suspend fun writeAccess(): WriteAccess =
        try {
            val granted = client().permissionController.getGrantedPermissions()
            if (WRITE_WEIGHT in granted) WriteAccess.ALLOWED else WriteAccess.DENIED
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
                    metadata = Metadata.activelyRecorded(
                        device = Device(type = Device.TYPE_SCALE),
                        clientRecordId = recordId,
                        clientRecordVersion = version,
                    ),
                ),
            ),
        )
    }

    override suspend fun delete(recordId: String): WriteResult = attempt {
        client().deleteRecords(
            recordType = WeightRecord::class,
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

    companion object {
        val WRITE_WEIGHT: String = HealthPermission.getWritePermission(WeightRecord::class)
    }
}
