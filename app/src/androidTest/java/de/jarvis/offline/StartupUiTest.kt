package de.jarvis.offline

import android.os.Build
import android.view.WindowInsets
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.regex.Pattern

@RunWith(AndroidJUnit4::class)
class StartupUiTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Before fun dismissOnlyAnUnrelatedEmulatorSystemUiBootDialog() {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        device.wakeUp()
        // Software emulation may leave a System UI ANR from boot on top of
        // every app. Do not dismiss a JARVIS ANR or weaken the picker check.
        if (device.hasObject(By.text("System UI isn't responding"))) {
            device.findObject(By.res("android:id/aerr_wait"))?.click()
            device.waitForIdle()
        }
    }

    @Test fun startupIsBelowSystemBarsAndSettingsOpenTheActualModelPicker() {
        compose.waitUntil(180_000) { compose.onAllNodesWithText("Modell einrichten").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("JARVIS").assertIsDisplayed()
        if (Build.VERSION.SDK_INT >= 30) {
            val inset = compose.activity.window.decorView.rootWindowInsets.getInsets(WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()).top
            assertTrue("Header overlaps Android system bars", compose.onNodeWithText("JARVIS").fetchSemanticsNode().boundsInWindow.top >= inset)
        }
        for ((tab, action) in listOf(
            "Gedächtnis" to "Eintrag hinzufügen",
            "Aufgaben" to "Erinnerung erstellen",
            "Bücher" to "Dokument importieren",
            "Lernen" to "Neue Karte",
        )) {
            compose.onNodeWithText(tab).performClick()
            compose.onNodeWithText(action).performScrollTo().assertIsDisplayed()
        }
        compose.onNodeWithText("Optionen").performClick()
        compose.onNodeWithText("GGUF importieren").performScrollTo().assertIsDisplayed().performClick()
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        assertTrue("Android file picker did not open", device.wait(Until.hasObject(By.pkg(Pattern.compile(".*documentsui.*"))), 90_000))
        device.pressBack()
    }
}
