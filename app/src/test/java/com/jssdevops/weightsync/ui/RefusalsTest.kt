package com.jssdevops.weightsync.ui

import com.jssdevops.weightsync.health.HealthAccess
import com.jssdevops.weightsync.health.HealthData
import com.jssdevops.weightsync.health.WriteAccess.ALLOWED
import com.jssdevops.weightsync.health.WriteAccess.DENIED
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RefusalsTest {
    private val weightOnly = Refusals().afterAnswer(granted = setOf(HealthData.WEIGHT.permission))

    @Test
    fun `the dialog comes first, and the settings after a refusal`() {
        val nothing = HealthAccess(DENIED, DENIED)
        assertFalse(Refusals().needSettings(nothing))
        assertFalse(Refusals().needSettings(null))
        assertTrue(Refusals().afterAnswer(granted = emptySet()).needSettings(nothing))
    }

    @Test
    fun `refusing body fat does not block the dialog for weight`() {
        assertTrue(weightOnly.needSettings(HealthAccess(ALLOWED, DENIED)))
        assertFalse(weightOnly.needSettings(HealthAccess(DENIED, DENIED)))
    }

    @Test
    fun `a permission given in the settings clears its refusal`() {
        val later = weightOnly.afterCheck(HealthAccess(ALLOWED, ALLOWED))
        assertFalse(later.needSettings(HealthAccess(ALLOWED, DENIED)))
    }
}
