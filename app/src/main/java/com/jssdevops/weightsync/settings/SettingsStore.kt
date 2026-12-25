package com.jssdevops.weightsync.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.jssdevops.weightsync.homey.HomeyAddress
import com.jssdevops.weightsync.sync.Baseline
import com.jssdevops.weightsync.sync.Weighing
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

class SettingsStore(private val dataStore: DataStore<Preferences>, private val cipher: KeyCipher) {

    val state: Flow<AppState> = dataStore.data.map(::read)

    suspend fun current(): AppState = state.first()

    suspend fun update(transform: (AppState) -> AppState) {
        dataStore.edit { prefs -> write(prefs, transform(read(prefs))) }
    }

    suspend fun apiKey(): StoredKey {
        val encrypted = dataStore.data.first()[API_KEY] ?: return StoredKey.Missing
        return cipher.decrypt(encrypted)?.let { StoredKey.Available(it) } ?: StoredKey.Unreadable
    }

    suspend fun saveConnection(address: HomeyAddress, apiKey: String) {
        val encrypted = cipher.encrypt(apiKey)
        dataStore.edit { prefs ->
            prefs[API_KEY] = encrypted
            write(prefs, read(prefs).copy(address = address))
        }
    }

    private fun read(p: Preferences) = AppState(
        address = p[ADDRESS]?.let(HomeyAddress::parse),
        selection = p[CAPABILITY_ID]?.let {
            Selection(p[DEVICE_ID].orEmpty(), p[DEVICE_NAME].orEmpty(), it, p[PERSON_NAME].orEmpty())
        },
        setupDone = p[SETUP_DONE] ?: false,
        baseline = p[BASELINE_KG]?.let(Baseline::Handled)
            ?: if (p[NO_WEIGHT_YET] == true) Baseline.NoWeightYet else Baseline.NotSet,
        pending = weighing(p[PENDING_KG], p[PENDING_TIME]),
        recordVersion = p[RECORD_VERSION] ?: 1,
        lastSent = weighing(p[SENT_KG], p[SENT_TIME])?.let {
            SentWeight(it, Instant.ofEpochMilli(p[SENT_AT] ?: 0), p[SENT_RECORD_ID].orEmpty(), p[SENT_BODY_FAT])
        },
        bodyFatDue = p[BODY_FAT_DUE] ?: false,
        bodyFatUnavailable = p[BODY_FAT_UNAVAILABLE] ?: false,
        lastContactAt = p[LAST_CONTACT]?.let(Instant::ofEpochMilli),
        noContactNotified = p[NO_CONTACT_NOTIFIED] ?: false,
        problem = p[PROBLEM]?.let { name -> Problem.entries.find { it.name == name } },
        lastCheck = p[CHECK_RESULT]
            ?.let { name -> CheckResult.entries.find { it.name == name } }
            ?.let { LastCheck(it, Instant.ofEpochMilli(p[CHECK_AT] ?: 0)) },
    )

    private fun write(p: MutablePreferences, s: AppState) {
        p.put(ADDRESS, s.address?.ip)
        p.put(DEVICE_ID, s.selection?.deviceId)
        p.put(DEVICE_NAME, s.selection?.deviceName)
        p.put(CAPABILITY_ID, s.selection?.capabilityId)
        p.put(PERSON_NAME, s.selection?.personName)
        p[SETUP_DONE] = s.setupDone
        p.put(BASELINE_KG, (s.baseline as? Baseline.Handled)?.kg)
        p[NO_WEIGHT_YET] = s.baseline == Baseline.NoWeightYet
        p.put(PENDING_KG, s.pending?.kg)
        p.put(PENDING_TIME, s.pending?.time?.toEpochMilli())
        p[RECORD_VERSION] = s.recordVersion
        p.put(SENT_KG, s.lastSent?.weighing?.kg)
        p.put(SENT_TIME, s.lastSent?.weighing?.time?.toEpochMilli())
        p.put(SENT_AT, s.lastSent?.sentAt?.toEpochMilli())
        p.put(SENT_RECORD_ID, s.lastSent?.recordId)
        p.put(SENT_BODY_FAT, s.lastSent?.bodyFatPercent)
        p[BODY_FAT_DUE] = s.bodyFatDue
        p[BODY_FAT_UNAVAILABLE] = s.bodyFatUnavailable
        p.put(LAST_CONTACT, s.lastContactAt?.toEpochMilli())
        p[NO_CONTACT_NOTIFIED] = s.noContactNotified
        p.put(PROBLEM, s.problem?.name)
        p.put(CHECK_RESULT, s.lastCheck?.result?.name)
        p.put(CHECK_AT, s.lastCheck?.at?.toEpochMilli())
    }

    private fun <T : Any> MutablePreferences.put(key: Preferences.Key<T>, value: T?) {
        if (value == null) remove(key) else set(key, value)
    }

    private fun weighing(kg: Double?, time: Long?): Weighing? =
        if (kg == null || time == null) null else Weighing(kg, Instant.ofEpochMilli(time))

    private companion object {
        val API_KEY = stringPreferencesKey("api_key_encrypted")
        val ADDRESS = stringPreferencesKey("address")
        val DEVICE_ID = stringPreferencesKey("device_id")
        val DEVICE_NAME = stringPreferencesKey("device_name")
        val CAPABILITY_ID = stringPreferencesKey("capability_id")
        val PERSON_NAME = stringPreferencesKey("person_name")
        val SETUP_DONE = booleanPreferencesKey("setup_done")
        val BASELINE_KG = doublePreferencesKey("baseline_kg")
        val NO_WEIGHT_YET = booleanPreferencesKey("no_weight_yet")
        val PENDING_KG = doublePreferencesKey("pending_kg")
        val PENDING_TIME = longPreferencesKey("pending_time")
        val RECORD_VERSION = longPreferencesKey("record_version")
        val SENT_KG = doublePreferencesKey("sent_kg")
        val SENT_TIME = longPreferencesKey("sent_time")
        val SENT_AT = longPreferencesKey("sent_at")
        val SENT_RECORD_ID = stringPreferencesKey("sent_record_id")
        val SENT_BODY_FAT = doublePreferencesKey("sent_body_fat")
        val BODY_FAT_DUE = booleanPreferencesKey("body_fat_due")
        val BODY_FAT_UNAVAILABLE = booleanPreferencesKey("body_fat_unavailable")
        val LAST_CONTACT = longPreferencesKey("last_contact")
        val NO_CONTACT_NOTIFIED = booleanPreferencesKey("no_contact_notified")
        val PROBLEM = stringPreferencesKey("problem")
        val CHECK_RESULT = stringPreferencesKey("check_result")
        val CHECK_AT = longPreferencesKey("check_at")
    }
}
