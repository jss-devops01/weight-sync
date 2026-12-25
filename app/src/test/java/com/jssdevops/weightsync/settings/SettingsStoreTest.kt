package com.jssdevops.weightsync.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.jssdevops.weightsync.homey.HomeyAddress
import com.jssdevops.weightsync.sync.Baseline
import com.jssdevops.weightsync.sync.Weighing
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val file by lazy { folder.root.resolve("settings.preferences_pb") }
    private val cipher = object : KeyCipher {
        var readable = true
        override fun encrypt(plaintext: String) = plaintext.reversed()
        override fun decrypt(ciphertext: String) = ciphertext.reversed().takeIf { readable }
    }

    /** Every field differs from its default, so a field that is not stored makes the test fail. */
    private val full = AppState(
        address = HomeyAddress.parse("192.168.1.10"),
        selection = Selection("scale-1", "Scale", "measure_weight.weight_anna", "Anna"),
        setupDone = true,
        baseline = Baseline.Handled(57.45),
        pending = Weighing(57.1, Instant.ofEpochMilli(1_001)),
        recordVersion = 7,
        lastSent = SentWeight(
            Weighing(57.45, Instant.ofEpochMilli(1_002)), Instant.ofEpochMilli(1_003), "record", bodyFatPercent = 24.3,
        ),
        bodyFatDue = true,
        bodyFatUnavailable = true,
        lastContactAt = Instant.ofEpochMilli(1_004),
        noContactNotified = true,
        problem = Problem.HEALTH_PERMISSION,
        lastCheck = LastCheck(CheckResult.WRITE_FAILED, Instant.ofEpochMilli(1_005)),
    )

    /** Opens the file like a new start of the app does. */
    private fun <T> restart(block: suspend (SettingsStore) -> T): T = runBlocking {
        val job = Job()
        try {
            block(SettingsStore(PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { file }, cipher))
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test
    fun `a new installation has the defaults`() {
        assertEquals(AppState(), restart { it.current() })
        assertEquals(StoredKey.Missing, restart { it.apiKey() })
    }

    @Test
    fun `every field survives a restart`() {
        restart { store -> store.update { full } }
        assertEquals(full, restart { it.current() })
    }

    @Test
    fun `cleared fields stay cleared`() {
        restart { store -> store.update { full } }
        restart { store -> store.update { AppState() } }
        assertEquals(AppState(), restart { it.current() })
    }

    @Test
    fun `each baseline survives a restart`() {
        for (baseline in listOf(Baseline.NotSet, Baseline.NoWeightYet, Baseline.Handled(57.4))) {
            restart { store -> store.update { it.copy(baseline = baseline) } }
            assertEquals(baseline, restart { it.current() }.baseline)
        }
    }

    @Test
    fun `the key is stored encrypted and apart from the state`() {
        restart { store ->
            store.saveConnection(HomeyAddress.parse("192.168.1.10")!!, "secret")
            store.update { it.copy(setupDone = true) }
        }
        assertEquals(StoredKey.Available("secret"), restart { it.apiKey() })
        assertFalse(file.readBytes().decodeToString().contains("secret"))
        cipher.readable = false
        assertEquals(StoredKey.Unreadable, restart { it.apiKey() })
    }
}
