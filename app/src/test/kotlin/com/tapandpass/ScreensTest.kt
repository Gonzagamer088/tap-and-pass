package com.tapandpass

import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.tapandpass.core.FailReason
import com.tapandpass.core.FileInfo
import com.tapandpass.core.OutgoingFile
import com.tapandpass.core.Phase
import com.tapandpass.core.Result
import com.tapandpass.ui.Actions
import com.tapandpass.ui.AppScreen
import com.tapandpass.ui.AppTheme
import com.tapandpass.ui.PopupScreen
import java.io.File
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Draws every screen to build/screenshots and checks that its buttons do what they say. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "en-rUS-w393dp-h851dp-xhdpi")
class ScreensTest(private val case: Case) {
    class Case(val name: String, val state: AppState, val missing: Missing?, val button: String?, val call: String?, val popup: Boolean = false, val options: () -> Options = { Options(welcomed = true) }, val change: (AppState) -> AppState = { it }) {
        override fun toString() = name
    }

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun screen() {
        val state = case.change(case.state)
        val options = case.options()
        val calls = mutableListOf<String>()
        val actions = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Actions::class.java)) { _, m, _ -> calls += m.name; null } as Actions
        rule.mainClock.autoAdvance = false
        rule.setContent { AppTheme { if (case.popup) PopupScreen(state, case.missing, actions, case.name.contains("share"), options) { calls += "close" } else AppScreen(state, case.missing, actions, options) } }
        rule.mainClock.advanceTimeBy(800)
        val view = rule.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.draw(Canvas(bitmap)) }
        File("build/screenshots").apply { mkdirs() }.resolve("${case.name}.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        if (case.button != null) {
            rule.onNodeWithText(case.button).performClick()
            rule.mainClock.advanceTimeBy(100)
            assertEquals(listOf(case.call), calls)
        }
    }

    /** Opened from the first screen and closed again without leaving the app. */
    @Test fun settings() {
        if (case.name != "01-home") return
        val none = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Actions::class.java)) { _, _, _ -> null } as Actions
        rule.mainClock.autoAdvance = false
        rule.setContent { AppTheme { AppScreen(case.state, null, none, case.options()) } }
        rule.onNodeWithText("Settings").performClick()
        rule.mainClock.advanceTimeBy(100)
        rule.onNodeWithText("Downloads/TapAndPass").assertExists()
        rule.onNodeWithText("Done").performClick()
        rule.mainClock.advanceTimeBy(100)
        rule.onNodeWithText("Choose files").assertExists()
    }

    companion object {
        private val files = listOf(
            FileInfo("Mountain holidays with the whole family 2026.mp4", 48_300_000, ""), FileInfo("photo.jpg", 2_450_000, ""), FileInfo("notes.txt", 830, ""),
        )
        private val text = FileInfo("Text.txt", 35, FileInfo.TEXT)
        private val linked = Connection.Connected("Ana's phone", "0427")
        /** Only while a test runs: Android's classes do not exist when the cases are listed. */
        private fun folder(name: String) = Folder(Uri.EMPTY, name)
        private val picked = files.map { OutgoingFile(it) { error("") } }

        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun cases() = listOf(
            Case("01-home", AppState(), null, "Choose files", "pick"),
            Case("02-home-with-files", AppState(selected = picked), null, "Add more", "pick"),
            Case("03-permissions", AppState(), Missing.PERMISSIONS, "Give permission", "fix"),
            Case("04-connecting", AppState(Connection.Connecting), null, null, null),
            Case("05-connected", AppState(linked, selected = picked), null, "Send 3 files", "send"),
            Case("06-incoming", AppState(linked, phase = Phase.Incoming(files)), null, "Accept", "accept"),
            Case("07-decline", AppState(linked, phase = Phase.Incoming(files)), null, "Decline", "reject"),
            Case("08-waiting", AppState(linked, phase = Phase.Offering(files)), null, "Cancel", "cancel"),
            Case("09-sending", AppState(linked, phase = Phase.Transferring(true, files[0].name, 1, 3, 18_000_000, 50_750_830, 9_400_000, true)), null, "Cancel", "cancel"),
            Case("10-received", AppState(linked, phase = Phase.Finished(false, files, Result.Success)), null, "View downloads", "openDownloads"),
            Case("11-error", AppState(phase = Phase.Finished(true, files, Result.Failed(FailReason.NO_SPACE, true)), notice = Notice.Disconnected), null, "Continue", "dismiss"),
            Case("16-received-link", AppState(linked, phase = Phase.Finished(false, listOf(text), Result.Success), texts = listOf("Look at this https://example.com/recipe")), null, "Open link", "openLink"),
            Case("17-lost", AppState(phase = Phase.Finished(false, files, Result.Failed(FailReason.WIFI_LOST, false))), null, "Copy report", "copyReport"),
            Case("18-connect-failed", AppState(notice = Notice.ConnectFailed), null, "Copy report", "copyReport"),
            Case("28-card-incoming-text", AppState(linked, phase = Phase.Incoming(listOf(text))), null, "Accept", "accept", true, { Options(chooseEach = true) }),
            Case("29-card-received-text", AppState(linked, phase = Phase.Finished(false, listOf(text), Result.Success), texts = listOf("The door code is 4182")), null, "Copy", "copyText", true),
            Case("30-card-connect-failed", AppState(notice = Notice.ConnectFailed), null, "Copy report", "copyReport", true),
            Case("14-received-folder", AppState(linked, phase = Phase.Finished(false, files, Result.Success)), null, "Open folder", "openDownloads", change = { it.copy(saved = listOf(folder("Holidays"))) }),
            Case("15-received-folders", AppState(linked, phase = Phase.Finished(false, files, Result.Success)), null, "Continue", "dismiss", change = { it.copy(saved = listOf(folder("Holidays"), folder("Work"))) }),
            Case("20-card-connecting", AppState(Connection.Connecting), null, "Cancel", "close", true),
            Case("21-card-incoming", AppState(linked, phase = Phase.Incoming(files)), null, "Accept", "accept", true),
            Case("22-card-progress", AppState(linked, phase = Phase.Transferring(false, files[0].name, 1, 3, 18_000_000, 50_750_830, 9_400_000, true)), null, "Keep going in background", "close", true),
            Case("23-card-received", AppState(linked, phase = Phase.Finished(false, files, Result.Success)), null, "Close", "dismiss", true),
            Case("24-card-connected", AppState(linked), null, "Choose files", "pick", true),
            Case("26-card-share", AppState(selected = picked), null, "Cancel", "close", true),
            Case("27-card-choose-folders", AppState(linked, phase = Phase.Incoming(files)), null, "Accept", "accept", true, { Options(chooseEach = true) }) { it.copy(destinations = mapOf(1 to folder("Holidays"))) },
            Case("25-card-permissions", AppState(), Missing.PERMISSIONS, "Give permission", "fix", true),
        ).map { arrayOf<Any>(it) }
    }
}
