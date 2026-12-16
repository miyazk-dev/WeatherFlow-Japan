package jp.weatherflow.japan

import org.junit.Assert.*
import org.junit.Test

class WeatherAlertRulesTest {
    @Test fun snowSelectsStrongestCurrentWarning() {
        assertEquals("大雪警報", WeatherAlertRules.snowHeadline(listOf("大雪注意報", "大雪警報", "大雪特別警報 解除")))
        assertNull(WeatherAlertRules.snowHeadline(listOf("乾燥注意報", "大雪注意報 解除")))
    }
    @Test fun iceRequiresRecentPrecipitationAndNearFreezingAir() {
        assertTrue(WeatherAlertRules.iceRisk(1.0, 0.5))
        assertFalse(WeatherAlertRules.iceRisk(1.1, 2.0))
        assertFalse(WeatherAlertRules.iceRisk(-4.0, null))
        assertFalse(WeatherAlertRules.iceRisk(-4.0, 0.0))
        assertFalse(WeatherAlertRules.iceRisk(Double.NaN, 1.0))
    }
    @Test fun skipsStaleAndFutureTimestamps() {
        val now = 4_000_000L
        assertTrue(WeatherAlertRules.alertsFresh(now, now - 1, false))
        assertFalse(WeatherAlertRules.alertsFresh(now, now - 1, true))
        assertFalse(WeatherAlertRules.alertsFresh(now, now - 46L * 60 * 1000, false))
        assertFalse(WeatherAlertRules.alertsFresh(now, now + 1, false))
    }
    @Test fun precipitationRequiresFutureFrame() {
        assertNull(WeatherAlertRules.rainMinutes(null))
        assertNull(WeatherAlertRules.rainMinutes(0))
        assertNull(WeatherAlertRules.rainMinutes(61))
        assertEquals(30, WeatherAlertRules.rainMinutes(30)?.toInt())
    }
    @Test fun dedupUsesLongerCooldownForSameEvent() {
        val now = 20_000_000L
        val oneHourAgo = now - 3_600_000L
        assertFalse(WeatherAlertRules.canDeliver(now, oneHourAgo, false))
        assertTrue(WeatherAlertRules.canDeliver(now, oneHourAgo, true))
        assertTrue(WeatherAlertRules.canDeliver(now, 0L, false))
        assertFalse(WeatherAlertRules.canDeliver(now, now - 1, true))
    }
}
