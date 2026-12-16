package jp.weatherflow.japan

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test

class WeatherHomeTest {
    @get:Rule val rule = createComposeRule()
    private val sample = WeatherSnapshot(
        area = "長野県・長野市", station = "長野", tempC = -2.1, precipitationMm = 0.5,
        todayWeather = "くもり　時々　雪", rainProbability = 70,
        days = listOf(ForecastDay("2026-12-17", "雪", 60, -5, 2)), warnings = listOf("大雪注意報"),
        radar = emptyList(), updatedAtMillis = 1_797_452_500_000L, stale = false, unavailable = emptyList()
    )
    private fun show(width: Int, height: Int, dark: Boolean, scale: Float) {
        rule.setContent {
            val d = LocalDensity.current
            BoxWithConstraints(Modifier.fillMaxSize()) {
                // Fit a virtual dp viewport onto this emulator while preserving font scaling.
                val fit = minOf(maxWidth.value / width, maxHeight.value / height, 1f)
                CompositionLocalProvider(LocalDensity provides Density(d.density * fit, scale)) {
                    WeatherTheme(dark) {
                        Box(Modifier.requiredSize(width.dp,height.dp)) {
                            WeatherHome(sample, Position(36.6,138.1), false, "地域を固定：長野",
                                false, "auto", listOf("長野"), {}, {}, {}, {}, {}, {})
                        }
                    }
                }
            }
        }
    }
    @Test fun offlineLocationIndexLoadsFromPackagedAssets() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val data = WeatherRepository(context)
        org.junit.Assert.assertEquals("200010", data.locate(36.65,138.18)?.forecastCode)
        org.junit.Assert.assertEquals("130010", data.locate(35.69,139.69)?.forecastCode)
    }
    @Test fun smallPortraitHasForecastAndTimestamp() {
        show(320, 640, false, 1f)
        rule.onNodeWithText("長野県・長野市").assertExists()
        rule.onNodeWithText("大雪注意報").assertIsDisplayed()
        rule.onNodeWithTag("last_update").assertIsDisplayed()
        rule.onNodeWithText("週間").performClick()
        rule.onNodeWithText("週間天気").assertExists()
        rule.onNodeWithText("雪").assertExists()
    }
    @Test fun compactLandscapeAndDarkTheme() {
        show(700, 340, true, 1f)
        rule.onNodeWithText("大雪注意報").assertIsDisplayed()
        rule.onNodeWithText("詳細").performClick()
        rule.onNodeWithText("気象警報・注意報").assertExists()
    }
    @Test fun largeTextDoesNotHideSettingsDestination() {
        show(360, 720, true, 1.5f)
        rule.onNodeWithText("情報").performClick()
        rule.onNodeWithText("気象警報・注意報").assertExists()
    }
}
