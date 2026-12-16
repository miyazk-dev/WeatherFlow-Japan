package jp.weatherflow.japan

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** No background GPS is used. Location and summaries are retained only in app-private storage. */
object WeatherBackground {
    private const val SP = "wf_background"
    private const val PERIODIC = "wf.local.weather.periodic"
    private const val INITIAL = "wf.local.weather.initial"
    private const val DAY_MS = 86_400_000L

    internal fun prefs(c: Context) = c.getSharedPreferences(SP, Context.MODE_PRIVATE)

    fun hasLocationAccess(c: Context): Boolean =
        ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    fun recordLocation(
        context: Context, latitude: Double, longitude: Double, requiresLocationPermission: Boolean = true
    ) {
        require(latitude.isFinite() && longitude.isFinite() && latitude in -90.0..90.0 &&
            longitude in -180.0..180.0)
        val p = prefs(context)
        // 0.01 degrees (~1 km), never use the on-device value as an analytics field or URL parameter.
        p.edit().putInt("lat", (latitude * 100).roundToInt())
            .putInt("lon", (longitude * 100).roundToInt())
            .putLong("position_at", System.currentTimeMillis())
            .putBoolean("position_is_gps", requiresLocationPermission).apply()
        schedule(context)
    }

    fun refreshFixTime(context: Context) {
        val p = prefs(context)
        if (p.contains("lat") && p.getBoolean("position_is_gps", true))
            p.edit().putLong("position_at", System.currentTimeMillis()).apply()
    }

    fun clearLocation(context: Context) {
        prefs(context).edit().remove("lat").remove("lon").remove("position_at").remove("position_is_gps")
            .remove("area").remove("temp").remove("pop").remove("weather")
            .remove("snow").remove("loaded_at").remove("stale").apply()
        WeatherWidgets.redraw(context)
        schedule(context)
    }

    fun setAlertsEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("alerts", enabled).apply()
        if (enabled) ensureChannels(context)
        schedule(context, immediate = enabled)
    }

    fun alertsEnabled(context: Context) = prefs(context).getBoolean("alerts", false)

    fun publish(context: Context, snapshot: WeatherSnapshot) {
        val edit = prefs(context).edit()
            .putString("area", snapshot.area)
            .putString("temp", snapshot.tempC?.takeIf { it.isFinite() }?.let { "${it.roundToInt()}°C" })
            .putString("pop", snapshot.rainProbability?.let { "${it}%" })
            .putString("weather", snapshot.todayWeather)
            .putString("snow", WeatherAlertRules.snowHeadline(snapshot.warnings))
            .putLong("loaded_at", snapshot.updatedAtMillis)
            .putBoolean("stale", snapshot.stale)
        edit.apply()
        WeatherWidgets.redraw(context)
    }

    internal data class Fix(val lat: Double, val lon: Double, val at: Long, val isGps: Boolean) {
        fun recentForAlerts(now: Long) = !isGps || (at > 0L && now - at in 0L..DAY_MS)
    }

    internal fun storedFix(context: Context): Fix? {
        val p = prefs(context)
        if (!p.contains("lat") || !p.contains("lon")) return null
        return Fix(p.getInt("lat", 0) / 100.0, p.getInt("lon", 0) / 100.0,
            p.getLong("position_at", 0L), p.getBoolean("position_is_gps", true))
    }

    private fun constraints() = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED).setRequiresBatteryNotLow(true).build()

    internal fun schedule(context: Context, immediate: Boolean = false) {
        val c = context.applicationContext
        val wm = WorkManager.getInstance(c)
        if (storedFix(c) == null || (!alertsEnabled(c) && !WeatherWidgets.exists(c))) {
            wm.cancelUniqueWork(PERIODIC)
            wm.cancelUniqueWork(INITIAL)
            return
        }
        val regular = PeriodicWorkRequestBuilder<WeatherRefreshWorker>(30, TimeUnit.MINUTES, 10, TimeUnit.MINUTES)
            .setConstraints(constraints())
            .setInitialDelay(30, TimeUnit.MINUTES)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.MINUTES).build()
        wm.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, regular)
        if (immediate) {
            val once = OneTimeWorkRequestBuilder<WeatherRefreshWorker>()
                .setConstraints(constraints())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.MINUTES).build()
            wm.enqueueUniqueWork(INITIAL, ExistingWorkPolicy.KEEP, once)
        }
    }

    internal fun allowedToNotify(c: Context): Boolean {
        if (!alertsEnabled(c)) return false
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED) return false
        return c.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true
    }

    internal fun ensureChannels(c: Context) {
        c.getSystemService(NotificationManager::class.java)?.createNotificationChannels(
            listOf(
                NotificationChannel("wf_rain", "雨雲の接近", NotificationManager.IMPORTANCE_DEFAULT),
                NotificationChannel("wf_snow", "大雪の警報・注意報", NotificationManager.IMPORTANCE_DEFAULT),
                NotificationChannel("wf_ice", "路面凍結の可能性（参考）", NotificationManager.IMPORTANCE_DEFAULT)
            )
        )
    }

    internal fun openApp(c: Context): PendingIntent? =
        c.packageManager.getLaunchIntentForPackage(c.packageName)?.let { launch ->
            PendingIntent.getActivity(c, 0, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }

    @Synchronized internal fun notify(
        c: Context, kind: String, token: String, title: String, body: String, now: Long
    ) {
        if (!allowedToNotify(c)) return
        val p = prefs(c)
        if (!WeatherAlertRules.canDeliver(now, p.getLong("notice_at_" + kind, 0L),
                p.getString("notice_key_" + kind, null) != token)) return
        ensureChannels(c)
        val system = c.getSystemService(NotificationManager::class.java) ?: return
        val channel = "wf_" + kind
        if (system.getNotificationChannel(channel)?.importance == NotificationManager.IMPORTANCE_NONE) return
        val notification = Notification.Builder(c, channel)
            .setSmallIcon(R.drawable.wf_ic_status_weather)
            .setContentTitle(title).setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setAutoCancel(true).setOnlyAlertOnce(true)
            .setContentIntent(openApp(c)).build()
        try {
            system.notify(kind, 1, notification)
            p.edit().putLong("notice_at_" + kind, now).putString("notice_key_" + kind, token).apply()
        } catch (_: SecurityException) {
            // The user may have revoked the permission while this job was running.
        }
    }
}

class WeatherRefreshWorker(c: Context, params: WorkerParameters) : CoroutineWorker(c, params) {
    override suspend fun doWork(): Result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val c = applicationContext
        val fix = WeatherBackground.storedFix(c) ?: return@withContext Result.success()
        if (fix.isGps && !WeatherBackground.hasLocationAccess(c)) {
            WeatherBackground.clearLocation(c)
            return@withContext Result.success()
        }
        val wantsAlerts = fix.recentForAlerts(System.currentTimeMillis()) && WeatherBackground.allowedToNotify(c)
        if (!wantsAlerts && !WeatherWidgets.exists(c)) return@withContext Result.success()
        try {
            val repository = WeatherRepository(c)
            val snapshot = repository.load(fix.lat, fix.lon, includeRadar = wantsAlerts)
            if (WeatherBackground.storedFix(c)?.let { it.lat == fix.lat && it.lon == fix.lon && it.isGps == fix.isGps } != true)
                return@withContext Result.success() // A newer position superseded this request.
            WeatherBackground.publish(c, snapshot)
            val now = System.currentTimeMillis()
            if (wantsAlerts && WeatherAlertRules.alertsFresh(now, snapshot.updatedAtMillis, snapshot.stale)) {
                WeatherAlertRules.snowHeadline(snapshot.warnings)
                    ?.takeIf { snapshot.unavailable.none { it.contains("警報") } }?.let { warning ->
                    WeatherBackground.notify(c, "snow", snapshot.area + ":" + warning, warning,
                        snapshot.area + "の気象庁情報です。アプリで対象地域と発表内容を確認してください。", now)
                }
                val nearbyRecentStation = snapshot.stationDistanceKm?.let { it <= 25.0 } == true &&
                    snapshot.observationAtMillis?.let { now - it in 0L..60L * 60L * 1000L } == true
                if (nearbyRecentStation && WeatherAlertRules.iceRisk(snapshot.tempC, snapshot.precipitationMm)) {
                    WeatherBackground.notify(c, "ice", snapshot.area, "路面凍結の可能性",
                        snapshot.area + "周辺の気温と降水からの推定です。実際の道路の状態とは異なります。", now)
                }
                val prefs = WeatherBackground.prefs(c)
                val lastSample = prefs.getLong("radar_sample_at", 0L)
                if (lastSample <= 0L || now < lastSample || now - lastSample >= 25L * 60L * 1000) {
                    prefs.edit().putLong("radar_sample_at", now).apply()
                    val lead = WeatherAlertRules.rainMinutes(
                        repository.expectedPrecipitationMinutes(fix.lat, fix.lon, snapshot)
                    )
                    if (lead != null) {
                        WeatherBackground.notify(c, "rain", snapshot.area, "周辺に雨雲が接近する見込み",
                            snapshot.area + "周辺で約${lead}分以内に雨または雪の可能性。気象庁予測に基づく目安です。", now)
                    }
                }
            }
            if (snapshot.stale && runAttemptCount < 1) Result.retry() else Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (runAttemptCount < 1) Result.retry() else Result.success()
        }
    }
}
