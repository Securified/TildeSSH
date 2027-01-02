package app.carrotssh.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

class CarrotColorsTest {
    @Test fun dynamicColorUsesThemeAccents() {
        val scheme = darkColorScheme(primary = Color.Red, tertiary = Color.Blue)
        assertEquals(Color.Red to Color.Blue, carrotColors(scheme, dynamic = true))
    }

    @Test fun fixedColorUsesCarrotAndLeafForTheAppTheme() {
        assertEquals(Color(0xFFEC7F37) to Color(0xFF7FBF6A), carrotColors(NeutralDarkColors, dynamic = false))
        assertEquals(Color(0xFFEC7F37) to Color(0xFF3F7D3A), carrotColors(NeutralLightColors, dynamic = false))
    }
}
