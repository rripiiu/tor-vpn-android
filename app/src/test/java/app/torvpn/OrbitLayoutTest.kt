package app.torvpn

import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import android.graphics.Bitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w393dp-h850dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OrbitLayoutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val state = mutableStateOf(Session())
    private val count = mutableIntStateOf(2)
    private var clicks = 0

    @Before fun disableAnimations() {
        Settings.Global.putFloat(compose.activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    private fun render(fontScale: Float = 1f, padding: Int = 20) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                val background = Color(0xff101011)
                MaterialTheme(colorScheme = darkColorScheme(
                    background = background, surface = Color(0xff1c1b1d),
                    onSurface = Color(0xfff4f0ec), onSurfaceVariant = Color(0xffb6b1af),
                    primary = Color(0xffea795f), onPrimary = background
                )) {
                    Surface(Modifier.fillMaxSize(), color = background) {
                        Column(Modifier.fillMaxSize()) {
                            OrbitWordmark()
                            Box(Modifier.weight(1f).padding(horizontal = padding.dp)) {
                                ConnectionPage(state.value, count.intValue, "", true) { clicks++ }
                            }
                            Spacer(Modifier.height(64.dp))
                        }
                    }
                }
            }
        }
    }

    @Test fun statesKeepActionAnchorAndShowServiceData() {
        render()
        val origin = compose.onNodeWithContentDescription("Connect").fetchSemanticsNode().boundsInRoot.center
        val cases = linkedMapOf(
            Phase.Disconnected to "Connect", Phase.Starting to "Cancel", Phase.Connecting to "Cancel",
            Phase.Connected to "Disconnect", Phase.Reconnecting to "Cancel",
            Phase.Disconnecting to "Disconnecting", Phase.Failed to "Retry")
        cases.forEach { (phase, caption) ->
            compose.runOnIdle {
                state.value = Session(phase, if (phase == Phase.Failed) "Tor bootstrap timed out." else "",
                    if (phase == Phase.Connecting) 42 else null, SystemClock.elapsedRealtime() - 65_000)
            }
            compose.onNode(hasContentDescription(phase.title) and !hasClickAction()).assertIsDisplayed()
            val action = compose.onNode(hasContentDescription(caption) and hasClickAction())
            action.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            assertEquals(origin, action.fetchSemanticsNode().boundsInRoot.center)
            if (phase == Phase.Connecting) {
                compose.onNodeWithContentDescription("Tor bootstrap: 42%").assertExists()
            }
            if (phase == Phase.Connected) {
                compose.onNodeWithContentDescription("Connected duration", substring = true).assertExists()
            }
            if (phase == Phase.Failed) {
                compose.onNodeWithContentDescription("Tor bootstrap timed out.").assertExists()
            }
            if (phase == Phase.Disconnecting) action.assertIsNotEnabled()
            else action.assertIsEnabled().performClick()
        }
        assertEquals(6, clicks)
    }

    @Test @Config(qualifiers = "w320dp-h440dp-mdpi")
    fun compactLargeFontsKeepActionsReadableAndCountInformational() {
        render(fontScale = 2f, padding = 16)
        compose.onNodeWithContentDescription("Disconnected").assertIsDisplayed()
        val connect = compose.onNodeWithContentDescription("Connect")
        connect.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val origin = connect.fetchSemanticsNode().boundsInRoot.center
        compose.runOnIdle { state.value = Session(Phase.Failed, "Tor’s private control interface did not respond. Selected traffic stays blocked.") }
        val retry = compose.onNodeWithContentDescription("Retry")
        retry.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        assertEquals(origin, retry.fetchSemanticsNode().boundsInRoot.center)
        compose.runOnIdle { count.intValue = 5 }
        compose.onNodeWithText("Selected apps").assertHasNoClickAction()
        compose.onNodeWithText("5").assertHasNoClickAction()
    }
    @Test fun disabledMotionKeepsOrbitPixelsStill() {
        state.value = Session(Phase.Connecting, "Connecting to the Tor network…", 42)
        render()
        fun frame(): Bitmap = compose.runOnIdle {
            val view = compose.activity.window.decorView
            Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also {
                view.draw(android.graphics.Canvas(it))
            }
        }
        val first = frame()
        compose.mainClock.advanceTimeBy(1200)
        val later = frame()
        check(first.sameAs(later)) { "The connecting frame changed while animations were disabled" }
        val colors = (0 until first.height step 12).flatMap { y ->
            (0 until first.width step 12).map { x -> first.getPixel(x, y) }
        }.toSet()
        check(colors.size >= 4) { "The software frame did not render the Canvas and text" }
    }
}
