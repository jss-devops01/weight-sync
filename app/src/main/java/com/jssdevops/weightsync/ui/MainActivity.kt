package com.jssdevops.weightsync.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.viewModels
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jssdevops.weightsync.BuildConfig
import com.jssdevops.weightsync.R
import com.jssdevops.weightsync.WeightSyncApp
import com.jssdevops.weightsync.health.HealthAccess
import com.jssdevops.weightsync.health.HealthData
import com.jssdevops.weightsync.settings.AppState
import com.jssdevops.weightsync.settings.Problem
import com.jssdevops.weightsync.sync.SyncEngine
import java.time.Instant

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        val transparent = Color.Transparent.toArgb()
        enableEdgeToEdge(
            SystemBarStyle.light(transparent, transparent),
            SystemBarStyle.light(transparent, transparent),
        )
        super.onCreate(savedInstanceState)
        setContent { AppTheme { App() } }
    }

    @Composable
    private fun App() {
        val ui by viewModel.ui.collectAsStateWithLifecycle()
        val state = viewModel.appState.collectAsStateWithLifecycle().value ?: return
        LifecycleStartEffect(Unit) {
            viewModel.onOpened()
            onStopOrDispose {}
        }

        val access = rememberHealthAccess()

        when (val screen = ui.screen) {
            null -> Unit
            is Screen.Connect -> {
                BackHandler(enabled = state.setupDone) { viewModel.openHome() }
                ConnectScreen(
                    savedAddress = state.address?.ip ?: BuildConfig.HOMEY_ADDRESS,
                    hasSavedKey = screen.hasSavedKey,
                    busy = ui.busy,
                    error = ui.error,
                    onTest = viewModel::testConnection,
                )
            }
            is Screen.Choose -> {
                BackHandler { viewModel.openConnect() }
                ChooseScreen(
                    scales = screen.scales,
                    initialDeviceId = state.selection?.deviceId,
                    initialCapabilityId = state.selection?.capabilityId,
                    describeRange = (application as WeightSyncApp).people::describe,
                    onContinue = { device, capability -> viewModel.choose(screen.scales, device, capability) },
                    onBack = viewModel::openConnect,
                )
            }
            is Screen.FirstReading -> {
                BackHandler { viewModel.openConnect() }
                val askThenSend = rememberWeightPermissionRequest(access) {
                    // Also continues after a refusal. The weight then waits, and the app says so.
                    viewModel.finishSetup(screen.weighing, send = true)
                }
                FirstReadingScreen(
                    weighing = screen.weighing,
                    format = Format(),
                    busy = ui.busy,
                    onSkip = { viewModel.finishSetup(screen.weighing, send = false) },
                    onSend = askThenSend,
                )
            }
            Screen.Home -> Home(ui, state, access)
            Screen.Undo -> {
                BackHandler { viewModel.openHome() }
                val sent = state.lastSent ?: return
                UndoScreen(sent, Format(), ui.busy, ui.undoFailed, viewModel::undo, viewModel::openHome)
            }
        }
    }

    @Composable
    private fun Home(ui: UiState, state: AppState, access: HealthAccess?) {
        AskForNotifications()
        val format = Format()
        val allowWriting = rememberWeightPermissionRequest(access) { viewModel.sync() }
        when {
            state.problem == Problem.KEY_REJECTED ->
                KeyProblem(ui, state, format, R.string.key_rejected_title, R.string.key_rejected_text)
            state.problem == Problem.KEY_UNREADABLE ->
                KeyProblem(ui, state, format, R.string.key_unreadable_title, R.string.key_unreadable_text)
            state.problem == Problem.KEY_MISSING ->
                KeyProblem(ui, state, format, R.string.key_missing_title, R.string.key_missing_text)
            state.problem == Problem.READING_MISSING || state.problem == Problem.DEVICE_MISSING -> {
                val device = state.selection?.deviceName.orEmpty()
                val readingOnly = state.problem == Problem.READING_MISSING
                Problem(
                    state, format, R.string.row_homey,
                    stringResource(if (readingOnly) R.string.reading_missing_title else R.string.device_missing_title),
                    stringResource(
                        if (readingOnly) R.string.reading_missing_text else R.string.device_missing_text, device,
                    ),
                ) {
                    PrimaryButton(stringResource(R.string.choose_again), viewModel::chooseAgain, enabled = !ui.busy)
                    SecondaryButton(stringResource(R.string.try_again), viewModel::sync, enabled = !ui.busy)
                }
            }
            state.problem == Problem.HEALTH_PERMISSION && state.pending != null && !ui.permissionProblemHidden ->
                Problem(
                    state, format, R.string.row_health,
                    stringResource(R.string.permission_title),
                    stringResource(R.string.permission_text, format.kg(state.pending.kg)),
                ) {
                    PrimaryButton(stringResource(R.string.allow_writing), allowWriting, enabled = !ui.busy)
                    SecondaryButton(stringResource(R.string.not_now), viewModel::hidePermissionProblem)
                }
            SyncEngine.hasLostContact(state, Instant.now()) -> Problem(
                state, format, R.string.row_homey,
                stringResource(R.string.no_contact_title), stringResource(R.string.no_contact_text),
            ) {
                if (rememberBackgroundAllowed()) {
                    PrimaryButton(stringResource(R.string.try_again), viewModel::sync, enabled = !ui.busy)
                } else {
                    PrimaryButton(stringResource(R.string.allow_background), ::requestBackgroundUse)
                }
                SecondaryButton(stringResource(R.string.check_address), viewModel::openConnect, enabled = !ui.busy)
            }
            else -> MainScreen(
                state = state,
                format = format,
                busy = ui.busy,
                justChecked = ui.justChecked,
                access = access,
                backgroundAllowed = rememberBackgroundAllowed(),
                onSync = viewModel::sync,
                onUndo = viewModel::openUndo,
                onAllowWriting = allowWriting,
                onAllowBackground = ::requestBackgroundUse,
                onChangeConnection = viewModel::openConnect,
            )
        }
    }

    @Composable
    private fun KeyProblem(
        ui: UiState, state: AppState, format: Format, @StringRes title: Int, @StringRes text: Int,
    ) = Problem(state, format, R.string.row_homey, stringResource(title), stringResource(text)) {
        PrimaryButton(stringResource(R.string.enter_new_key), viewModel::openConnect, enabled = !ui.busy)
        SecondaryButton(stringResource(R.string.try_again), viewModel::sync, enabled = !ui.busy)
    }

    @Composable
    private fun Problem(
        state: AppState,
        format: Format,
        source: Int,
        title: String,
        text: String,
        actions: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
    ) = ProblemScreen(state.selection?.personName.orEmpty(), source, title, text, state.lastSent, format, actions)

    /**
     * Returns a function that asks for permission to write weight and, optionally, body fat. It opens the app's
     * Health Connect settings instead when Android would no longer show its dialog.
     */
    @Composable
    private fun rememberWeightPermissionRequest(access: HealthAccess?, onAnswer: () -> Unit): () -> Unit {
        var refusals by rememberSaveable { mutableStateOf(Refusals()) }
        LaunchedEffect(access) { if (access != null) refusals = refusals.afterCheck(access) }
        val launcher = rememberLauncherForActivityResult(
            PermissionController.createRequestPermissionResultContract(),
        ) { granted ->
            refusals = refusals.afterAnswer(granted)
            onAnswer()
        }
        return {
            if (refusals.needSettings(access)) {
                openHealthConnectSettings()
            } else {
                launcher.launch(HealthData.entries.map { it.permission }.toSet())
            }
        }
    }

    /** Asked after setup, when the person knows what the app is for. Android ignores repeats after a refusal. */
    @Composable
    private fun AskForNotifications() {
        var asked by rememberSaveable { mutableStateOf(false) }
        val launcher = rememberLauncherForActivityResult(RequestPermission()) {}
        LaunchedEffect(Unit) {
            if (!asked) {
                asked = true
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    /** Null until the first check. Checked on every resume, because permissions can change in Android's settings. */
    @Composable
    private fun rememberHealthAccess(): HealthAccess? {
        var access by remember { mutableStateOf<HealthAccess?>(null) }
        val resumes = rememberResumeCount()
        LaunchedEffect(resumes) {
            val health = (application as WeightSyncApp).health
            access = HealthAccess(health.writeAccess(HealthData.WEIGHT), health.writeAccess(HealthData.BODY_FAT))
        }
        return access
    }

    @Composable
    private fun rememberBackgroundAllowed(): Boolean {
        val resumes = rememberResumeCount()
        return remember(resumes) {
            getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        }
    }

    @Composable
    private fun rememberResumeCount(): Int {
        var count by remember { mutableIntStateOf(0) }
        LifecycleResumeEffect(Unit) {
            count++
            onPauseOrDispose {}
        }
        return count
    }

    // Google Play restricts this request. The app is installed directly and its only job is background sync.
    @SuppressLint("BatteryLife")
    private fun requestBackgroundUse() = open(
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.fromParts("package", packageName, null)),
    )

    private fun openHealthConnectSettings() = open(
        Intent("android.health.connect.action.MANAGE_HEALTH_PERMISSIONS")
            .putExtra(Intent.EXTRA_PACKAGE_NAME, packageName),
    )

    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }
    }
}
