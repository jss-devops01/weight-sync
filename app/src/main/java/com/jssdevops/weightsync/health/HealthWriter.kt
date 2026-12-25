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

interface WeightStore {
    suspend fun canWrite(): Boolean

    /** Writes the weight. Repeating the call with the same [recordId] never creates a second record. */
    suspend fun write(weighing: Weighing, recordId: String): WriteResult

    suspend fun delete(recordId: String): WriteResult
}

class HealthWriter(private val context: Context) : WeightStore {

    override suspend fun canWrite(): Boolean =
        try {
            WRITE_WEIGHT in client().permissionController.getGrantedPermissions()
        } catch (e: Exception) {
            if (!e.isHealthConnectFailure()) throw e
            false
        }

    override suspend fun write(weighing: Weighing, recordId: String): WriteResult = attempt {
        client().insertRecords(
            listOf(
                WeightRecord(
                    time = weighing.time,
                    zoneOffset = ZoneId.systemDefault().rules.getOffset(weighing.time),
                    weight = Mass.kilograms(weighing.kg),
                    metadata = Metadata.activelyRecorded(
                        device = Device(type = Device.TYPE_SCALE),
                        clientRecordId = recordId,
                        clientRecordVersion = 1,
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
