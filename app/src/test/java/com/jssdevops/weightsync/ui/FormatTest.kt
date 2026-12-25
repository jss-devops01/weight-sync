package com.jssdevops.weightsync.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FormatTest {
    @Test
    fun `weights keep the scale's precision`() {
        val expected = mapOf(
            57.4 to "57.4", 57.45 to "57.45", 57.5 to "57.5", 57.0 to "57.0", 120.0 to "120.0", 57.450000763 to "57.45",
        )
        for ((kg, text) in expected) assertEquals(text, Format().kg(kg))
    }
}
