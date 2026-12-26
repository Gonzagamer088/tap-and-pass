package com.tapandpass

import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.tapandpass.ui.Actions
import com.tapandpass.ui.AppScreen
import com.tapandpass.ui.AppTheme
import java.io.File
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Goes through the first launch and the pages behind the first screen, drawing each to build/screenshots. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class)
class PagesTest(private val language: String) {
    private val rule = createAndroidComposeRule<ComponentActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(object : ExternalResource() {
        override fun before() = RuntimeEnvironment.setQualifiers("$language-w360dp-h740dp-xhdpi")
    }).around(rule)
    private val calls = mutableListOf<String>()
    private var missing by mutableStateOf<Missing?>(Missing.PERMISSIONS)
    private var options by mutableStateOf(Options(name = "Pixel 9", folder = Folder(Uri.EMPTY, "Photos")))
    private val actions = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Actions::class.java)) { proxy, m, args ->
        if (m.name == "equals") return@newProxyInstance proxy === args[0] // Compose asks when it redraws
        calls += m.name
        if (m.name == "setChooseEach") options = options.copy(chooseEach = args[0] as Boolean)
        if (m.name == "finishWelcome") options = options.copy(welcomed = true)
        null
    } as Actions

    private fun text(id: Int, vararg args: Any) = rule.activity.getString(id, *args)
    private fun tap(id: Int) {
        val node = rule.onNodeWithText(text(id))
        runCatching { node.performScrollTo() } // the buttons at the bottom do not scroll
        rule.mainClock.advanceTimeBy(500)
        node.performClick()
        settle()
    }

    private fun settle() {
        rule.runOnUiThread { Snapshot.sendApplyNotifications() }
        rule.mainClock.advanceTimeBy(500)
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(500)
    }

    private fun draw(name: String) {
        rule.mainClock.advanceTimeBy(500)
        val view = rule.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { view.draw(Canvas(bitmap)) }
        File("build/screenshots").apply { mkdirs() }.resolve("$name-$language.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun start() {
        rule.mainClock.autoAdvance = false
        rule.setContent { AppTheme { AppScreen(AppState(), missing, actions, options) } }
        rule.mainClock.advanceTimeBy(500)
    }

    @Test fun `the first launch asks for one thing at a time`() {
        start()
        rule.onNodeWithText(text(R.string.step, 1, 4)).assertExists()
        rule.onNodeWithText("Pixel 9").assertExists()
        rule.onNodeWithText("Photos").assertDoesNotExist()
        draw("40-step-1"); tap(R.string.continue_button)
        rule.onNodeWithText("Photos").assertExists()
        draw("41-step-2"); tap(R.string.back)
        rule.onNodeWithText("Pixel 9").assertExists()
        tap(R.string.continue_button); tap(R.string.continue_button)
        tap(R.string.choose_each)
        draw("42-step-3"); tap(R.string.continue_button)
        assertEquals("nothing is finished without permissions", listOf("setChooseEach"), calls)
        draw("43-step-4-permissions"); tap(R.string.setup_permissions_button)
        rule.runOnUiThread { missing = null }
        settle()
        draw("44-step-4-ready"); tap(R.string.done)
        assertEquals(listOf("setChooseEach", "fix", "finishWelcome"), calls)
        rule.onNodeWithText(text(R.string.pick_files)).assertExists()
    }

    @Test fun `the pages behind the first screen`() {
        missing = null; options = options.copy(welcomed = true)
        start()
        draw("50-home"); tap(R.string.get_app)
        rule.onNodeWithContentDescription(text(R.string.get_app_code)).assertExists()
        draw("51-get-app"); tap(R.string.share_link); tap(R.string.done)
        tap(R.string.settings)
        tap(R.string.copy_report)
        rule.onNodeWithText(text(R.string.copied)).assertExists()
        draw("52-settings"); tap(R.string.done)
        assertEquals(listOf("shareApp", "copyReport"), calls)
        rule.onNodeWithText(text(R.string.pick_files)).assertExists()
    }

    companion object {
        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun languages() = listOf("en", "es", "pt", "fr", "de", "it", "ru", "ar-ldrtl", "hi", "zh", "ja", "ko", "cs").map { arrayOf(it) }
    }
}
