package com.tapandpass

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Draws the screens with the most text in every language, on a narrow phone. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class)
class LanguagesTest(private val language: String, private val accept: String) {
    private val rule = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun before() = RuntimeEnvironment.setQualifiers("$language-w360dp-h740dp-xhdpi")
    }).around(rule)

    @Test fun language() {
        val files = listOf(FileInfo("IMG_2026.jpg", 2_450_000, ""), FileInfo("video.mp4", 48_300_000, ""))
        val picked = files.map { OutgoingFile(it) { error("") } }
        val linked = Connection.Connected("Pixel 9", "0427")
        val none = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Actions::class.java)) { _, _, _ -> null } as Actions
        val screens = listOf<@androidx.compose.runtime.Composable () -> Unit>(
            { PopupScreen(AppState(linked, phase = Phase.Incoming(files)), null, none, false) {} },
            { AppScreen(AppState(notice = Notice.ConnectFailed), null, none) },
            { AppScreen(AppState(linked, selected = picked), null, none) },
            { PopupScreen(AppState(linked, phase = Phase.Transferring(true, "video.mp4", 2, 2, 18_000_000, 50_750_000, 90_000, false)), null, none, false) {} },
            { AppScreen(AppState(phase = Phase.Finished(true, files, Result.Failed(FailReason.WIFI_LOST, true))), null, none) },
            { AppScreen(AppState(), Missing.PERMISSIONS, none) },
            { AppScreen(AppState(), null, none, Options(name = "Pixel 9", folder = Folder(android.net.Uri.EMPTY, "Photos"))) },
            { PopupScreen(AppState(linked, phase = Phase.Incoming(listOf(FileInfo("Text.txt", 35, FileInfo.TEXT)))), null, none, false) {} },
            { PopupScreen(AppState(phase = Phase.Finished(false, listOf(FileInfo("Text.txt", 35, FileInfo.TEXT)), Result.Success), texts = listOf("https://example.com")), null, none, false) {} },
            { PopupScreen(AppState(linked, phase = Phase.Incoming(files)), null, none, false, Options(chooseEach = true)) {} },
        )
        var shown by mutableIntStateOf(0)
        rule.mainClock.autoAdvance = false
        rule.setContent { AppTheme { screens[shown]() } }
        rule.mainClock.advanceTimeBy(500)
        rule.onNodeWithText(accept).assertExists()
        for (i in screens.indices) {
            rule.runOnUiThread { shown = i; Snapshot.sendApplyNotifications() }
            rule.mainClock.advanceTimeBy(500)
            rule.waitForIdle()
            rule.mainClock.advanceTimeBy(500)
            val view = rule.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            rule.runOnUiThread { view.draw(Canvas(bitmap)) }
            File("build/languages").apply { mkdirs() }.resolve("$language-$i.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    companion object {
        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun languages() = listOf(
            arrayOf("en", "Accept"), arrayOf("es", "Aceptar"), arrayOf("pt", "Aceitar"), arrayOf("fr", "Accepter"),
            arrayOf("de", "Annehmen"), arrayOf("it", "Accetta"), arrayOf("ru", "Принять"), arrayOf("ar-ldrtl", "قبول"),
            arrayOf("hi", "स्वीकार करें"), arrayOf("zh", "接受"), arrayOf("ja", "受け入れる"), arrayOf("ko", "수락"),
            arrayOf("cs", "Přijmout"),
            arrayOf("sv", "Accept"), // no translation: English
        )
    }
}
