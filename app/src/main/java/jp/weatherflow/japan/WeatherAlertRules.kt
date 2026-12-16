package jp.weatherflow.japan

/**
 * App heuristics, NOT emergency alerts or a road-surface temperature measurement.
 * Null evidence is unknown, never a negative reading.
 */
internal object WeatherAlertRules {
    fun snowHeadline(names: List<String>): String? =
        names.asSequence().map(String::trim).filterNot {
            "解除" in it || "取消" in it || "発表なし" in it
        }.mapNotNull { name ->
            when {
                "大雪特別警報" in name -> 3 to "大雪特別警報"
                "大雪警報" in name -> 2 to "大雪警報"
                "大雪注意報" in name -> 1 to "大雪注意報"
                else -> null
            }
        }.maxByOrNull { it.first }?.second

    /** Nearby station air temperature plus recent measured precipitation (snow or rain). */
    fun iceRisk(airC: Double?, recentMm: Double?): Boolean =
        airC != null && recentMm != null && airC.isFinite() && recentMm.isFinite() &&
            airC <= 1.0 && recentMm >= 0.5

    fun alertsFresh(now: Long, loadedAt: Long, stale: Boolean): Boolean =
        !stale && loadedAt > 0L && now - loadedAt in 0L..45L * 60L * 1000L

    fun rainMinutes(minutes: Int?): Int? = minutes?.takeIf { it in 1..60 }

    fun canDeliver(now: Long, previousAt: Long, tokenChanged: Boolean): Boolean =
        previousAt <= 0L || now < previousAt || now - previousAt >=
            if (tokenChanged) 15L * 60L * 1000L else 3L * 60L * 60L * 1000L
}
