package com.jssdevops.weightsync.ui

import com.jssdevops.weightsync.health.HealthAccess
import com.jssdevops.weightsync.health.HealthData
import com.jssdevops.weightsync.health.WriteAccess
import java.io.Serializable

/**
 * What the person refused in Android's permission dialog.
 *
 * Android stops showing the dialog after two refusals and does not say so. Once everything that is missing has been
 * refused, the app therefore opens the Health Connect settings instead.
 */
data class Refusals(private val refused: Set<HealthData> = emptySet()) : Serializable {

    fun afterAnswer(granted: Set<String>) =
        Refusals(HealthData.entries.filterTo(mutableSetOf()) { it.permission !in granted })

    /** Forgets a refusal once the permission is there, for example because it was given in Android's settings. */
    fun afterCheck(access: HealthAccess) =
        Refusals(refused.filterTo(mutableSetOf()) { access.of(it) != WriteAccess.ALLOWED })

    fun needSettings(access: HealthAccess?): Boolean =
        access != null && access.denied.isNotEmpty() && refused.containsAll(access.denied)
}
