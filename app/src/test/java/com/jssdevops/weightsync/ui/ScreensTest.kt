package com.jssdevops.weightsync.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.jssdevops.weightsync.BuildConfig
import com.jssdevops.weightsync.R
import com.jssdevops.weightsync.health.HealthAccess
import com.jssdevops.weightsync.health.WriteAccess
import com.jssdevops.weightsync.homey.PersonWeight
import com.jssdevops.weightsync.homey.Reading
import com.jssdevops.weightsync.homey.ScaleDevice
import com.jssdevops.weightsync.settings.AppState
import com.jssdevops.weightsync.settings.CheckResult
import com.jssdevops.weightsync.settings.LastCheck
import com.jssdevops.weightsync.settings.Selection
import com.jssdevops.weightsync.settings.SentWeight
import com.jssdevops.weightsync.sync.Weighing
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders each screen at the design's size (360 x 800) and saves it in `app/build/screens`. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi", application = android.app.Application::class)
class ScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private val format = Format(ZoneOffset.UTC, LocalDate.parse("2026-03-10"))
    private val weighing = Weighing(57.4, Instant.parse("2026-03-10T07:12:00Z"))
    private val sent = SentWeight(weighing, Instant.parse("2026-03-10T07:24:00Z"), "id")
    private val state = AppState(
        selection = Selection("scale-1", "Scale", "measure_weight.weight_anna", "Anna"),
        setupDone = true,
        lastSent = sent,
        lastContactAt = sent.sentAt,
        lastCheck = LastCheck(CheckResult.NOTHING_NEW, sent.sentAt),
    )

    private fun render(name: String, content: @Composable () -> Unit) {
        compose.setContent { AppTheme { Box { content() } } }
        val file = File("build/screens/$name.png").apply { parentFile!!.mkdirs() }
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Composable
    private fun Main(state: AppState, onUndo: () -> Unit = {}, access: WriteAccess = WriteAccess.ALLOWED, bodyFatAccess: WriteAccess = access) =
        Main(state, HealthAccess(access, bodyFatAccess), onUndo)

    @Composable
    private fun Main(state: AppState, access: HealthAccess?, onUndo: () -> Unit = {}) =
        MainScreen(state, format, false, false, access, access?.weight == WriteAccess.ALLOWED, {}, onUndo, {}, {}, {})

    @Test
    fun connect() {
        var tested: Pair<String, String>? = null
        render("1-connect") { ConnectScreen("192.168.1.10", false, false, null) { a, k -> tested = a to k } }
        compose.onNodeWithText("Test connection").assertIsDisplayed().performClick()
        assertEquals("192.168.1.10" to "", tested)
    }

    @Test
    fun connectSaysThatAKeyIsSaved() {
        render("1-connect-saved") { ConnectScreen("192.168.1.10", true, false, null) { _, _ -> } }
        compose.onNodeWithText("A key is already saved", substring = true).assertIsDisplayed()
    }

    @Test
    fun choose() {
        val people = listOf("Anna", "Ben").map { PersonWeight("weight_$it", it, Reading(57.4, null)) }
        var chosen: String? = null
        render("2-choose") {
            ChooseScreen(
                listOf(ScaleDevice("scale-1", "Scale", "Bedroom", people)), null, null,
                { "Readings from 50 to 65 kg" }, { _, capability -> chosen = capability }, {},
            )
        }
        compose.onNodeWithText("Ben").performClick()
        compose.onNodeWithText("Continue").assertIsDisplayed().performClick()
        assertEquals("weight_Ben", chosen)
    }

    @Test
    fun firstReading() {
        render("3-first") { FirstReadingScreen(weighing, format, false, {}, {}) }
        compose.onNodeWithText("Homey’s time: today, 07:12").assertIsDisplayed()
        compose.onNodeWithText("Send it to Health Connect").assertIsDisplayed()
    }

    @Test
    fun main() {
        var undone = false
        render("4-main") { Main(state, onUndo = { undone = true }) }
        compose.onNodeWithText("Weighed today at 07:12. In Health Connect since 07:24.").assertIsDisplayed()
        compose.onNodeWithText("Undo last").performClick()
        assertEquals(true, undone)
    }

    @Test
    fun mainBeforeTheFirstWeight() {
        render("4-main-empty") { Main(state.copy(lastSent = null, lastCheck = null), access = WriteAccess.DENIED) }
        compose.onNodeWithText("Undo last").assertIsNotEnabled()
        compose.onNodeWithText("Not allowed to write weight. Tap to allow.").assertIsDisplayed()
    }

    @Test
    fun mainWithTheWidestWeight() {
        val heavy = sent.copy(weighing = weighing.copy(kg = 120.45))
        render("4-main-wide") { Main(state.copy(lastSent = heavy), access = WriteAccess.UNAVAILABLE) }
        compose.onNodeWithText("120.45").assertIsDisplayed()
        compose.onNodeWithText("Not responding right now").assertIsDisplayed()
    }

    @Test
    fun mainWithBodyFat() {
        render("4-main-body-fat") { Main(state.copy(lastSent = sent.copy(bodyFatPercent = 24.34))) }
        compose.onNodeWithText("Body fat 24.3%, also in Health Connect.").assertIsDisplayed()
        compose.onNodeWithText("Change connection").assertIsDisplayed()
        compose.onNodeWithContentDescription("Version ${BuildConfig.VERSION_NAME}").assertIsDisplayed()
    }

    @Test
    fun mainWithoutBodyFatPermission() {
        render("4-main-weight-only") { Main(state.copy(bodyFatDue = true), bodyFatAccess = WriteAccess.DENIED) }
        compose.onNodeWithText("Weight only. Tap to add body fat.").assertIsDisplayed()
        compose.onNodeWithText("Waiting for the scale to update body fat.").assertDoesNotExist()
    }

    @Test
    fun mainBeforeThePermissionsAreKnown() {
        compose.setContent { AppTheme { Main(state.copy(bodyFatDue = true), access = null) } }
        compose.onNodeWithText("Checking…").assertIsDisplayed().assertHasNoClickAction()
        compose.onNodeWithText("Waiting for the scale to update body fat.").assertDoesNotExist()
    }

    @Test
    fun mainPromisesBodyFatOnlyWhenItCanCome() {
        var state by mutableStateOf(state.copy(bodyFatDue = true))
        compose.setContent { AppTheme { Main(state) } }
        compose.onNodeWithText("Waiting for the scale to update body fat.").assertIsDisplayed()
        state = state.copy(bodyFatUnavailable = true)
        compose.onNodeWithText("Homey has no usable body fat right now.").assertIsDisplayed()
    }

    @Test
    fun mainWithTwoDecimals() {
        render("4-main-decimals") { Main(state.copy(lastSent = sent.copy(weighing = weighing.copy(kg = 57.45)))) }
        compose.onNodeWithText("57.45").assertIsDisplayed()
    }

    @Test
    fun undo() {
        render("5-undo") { UndoScreen(sent, format, false, false, {}, {}) }
        compose.onNodeWithText("Remove 57.4\u00A0kg from Health Connect?").assertIsDisplayed()
    }

    @Test
    fun problem() {
        render("6-key-rejected") {
            ProblemScreen(
                "Anna", R.string.row_homey, "Homey refused the key",
                "It was probably revoked. Create a new key for this phone in the Homey Web App and paste it here.",
                sent, format,
            ) {
                PrimaryButton("Enter a new key", {})
                SecondaryButton("Try again", {})
            }
        }
        compose.onNodeWithText("Weighed today at 07:12").assertIsDisplayed()
        compose.onNodeWithContentDescription("Version ${BuildConfig.VERSION_NAME}").assertIsDisplayed()
    }
}
