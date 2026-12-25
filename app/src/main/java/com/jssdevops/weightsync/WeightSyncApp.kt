package com.jssdevops.weightsync

import android.app.Application
import android.content.Context
import androidx.datastore.preferences.preferencesDataStore
import com.jssdevops.weightsync.health.HealthWriter
import com.jssdevops.weightsync.homey.HomeyApi
import com.jssdevops.weightsync.homey.HomeyClient
import com.jssdevops.weightsync.homey.PeopleRules
import com.jssdevops.weightsync.settings.KeystoreCipher
import com.jssdevops.weightsync.settings.SettingsStore
import com.jssdevops.weightsync.sync.Notifications
import com.jssdevops.weightsync.sync.SyncEngine

private val Context.settingsDataStore by preferencesDataStore("settings")

class WeightSyncApp : Application() {
    val store by lazy { SettingsStore(settingsDataStore, KeystoreCipher()) }
    val homey: HomeyApi by lazy { HomeyClient() }
    val health by lazy { HealthWriter(this) }
    val people by lazy { PeopleRules.parse(BuildConfig.PEOPLE) }
    val engine by lazy { SyncEngine(homey, health, store, Notifications(this)) }

    override fun onCreate() {
        super.onCreate()
        Notifications.createChannel(this)
    }
}
