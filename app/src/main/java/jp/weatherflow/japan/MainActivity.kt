package jp.weatherflow.japan

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Looper
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

internal data class Position(val lat: Double, val lon: Double)
internal enum class WeatherTab(val label: String, val icon: String) {
    NOW("いま", "◉"), RADAR("雨雲", "◈"), WEEK("週間", "▤"), INFO("情報", "≡")
}

class MainActivity : ComponentActivity() {
    private val manager get() = getSystemService(LocationManager::class.java)
    private val repository by lazy { WeatherRepository(applicationContext) }
    private var position by mutableStateOf<Position?>(null)
    private var snapshot by mutableStateOf<WeatherSnapshot?>(null)
    private var locationHint by mutableStateOf("")
    private var busy by mutableStateOf(false)
    private var alerts by mutableStateOf(false)
    private var night by mutableStateOf("auto")
    private var updating: Job? = null
    private var clock: Job? = null
    private var waiting: Job? = null
    private var freshFix: CancellationSignal? = null
    private var lastLoadAt = 0L
    private var gps = false
    private var started = false
    private var revision = 0
    private val prefs by lazy { getSharedPreferences("weatherflow_ui", MODE_PRIVATE) }
    private val samples = listOf("長野" to Position(36.65, 138.18), "東京" to Position(35.69, 139.69),
        "札幌" to Position(43.06, 141.35), "大阪" to Position(34.69, 135.50), "福岡" to Position(33.59, 130.40),
        "那覇" to Position(26.21, 127.68))
    private val locPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (hasLocation()) { prefs.edit().remove("region").putBoolean("gps_enabled", true).apply(); startTracking() }
        else locationHint = "位置情報の許可がありません。情報タブから地域を選べます。"
    }
    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        alerts = granted
        WeatherBackground.setAlertsEnabled(this, granted)
    }
    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            if (!gps || !started || !location.latitude.isFinite() || !location.longitude.isFinite()) return
            val current = position
            val next = Position(location.latitude, location.longitude)
            waiting?.cancel()
            locationHint = if (location.accuracy > 5000) "おおよその現在地" else "現在地を使用中"
            val needsFirstReading = current == null || snapshot == null && !busy
            if (current != null && !needsFirstReading && distance(current, next) < 1200)
                WeatherBackground.refreshFixTime(this@MainActivity)
            val changed = needsFirstReading || distance(current, next) >= 1_200
            if (changed) {
                if (current != null && distance(current, next) >= 1_200) snapshot = null
                position = next
                WeatherBackground.recordLocation(this@MainActivity, next.lat, next.lon)
                refresh(force = true)
            }
        }
        @Deprecated("Legacy provider callback")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        night = prefs.getString("night", "auto") ?: "auto"
        alerts = WeatherBackground.alertsEnabled(this)
        setContent {
            val dark = night == "dark" || night == "auto" && isSystemInDarkTheme()
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            WeatherTheme(dark) {
                WeatherHome(snapshot, position, busy, locationHint, alerts, night, samples.map { it.first },
                    onGps = ::enableLocation, onRefresh = { refresh(force = true) },
                    onSample = { selectSample(it) }, onAlert = ::toggleAlerts,
                    onTheme = { night = it; prefs.edit().putString("night", it).apply() },
                    onWebsite = ::website)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        started = true
        if (prefs.getBoolean("gps_enabled", false) && hasLocation()) startTracking()
        else {
            if (prefs.getBoolean("gps_enabled", false)) {
                prefs.edit().remove("gps_enabled").apply()
                WeatherBackground.clearLocation(this)
                position = null
                snapshot = null
            }
            val chosen = prefs.getString("region", null)
            if (chosen != null) selectSample(chosen)
            else locationHint = "現在地を許可するか、情報タブで地域を選んでください。"
        }
        clock = lifecycleScope.launch {
            while (true) { delay(5 * 60_000L); refresh(force = false) }
        }
    }
    override fun onStop() {
        started = false
        stopTracking()
        clock?.cancel()
        super.onStop()
    }
    private fun hasLocation() = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    private fun enableLocation() {
        if (hasLocation()) {
            prefs.edit().remove("region").putBoolean("gps_enabled", true).apply()
            if (!gps || position == null) { stopTracking(); startTracking() } else refresh(force = true)
        } else locPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }
    private fun selectSample(name: String) {
        val chosen = samples.firstOrNull { it.first == name } ?: return
        stopTracking()
        prefs.edit().putString("region", name).putBoolean("gps_enabled", false).apply()
        locationHint = "地域を固定：${chosen.first}"
        if (position != chosen.second) snapshot = null
        position = chosen.second
        WeatherBackground.recordLocation(this, chosen.second.lat, chosen.second.lon, requiresLocationPermission = false)
        refresh(force = snapshot == null)
    }
    private fun stopTracking() {
        gps = false
        waiting?.cancel()
        freshFix?.cancel()
        freshFix = null
        runCatching { manager.removeUpdates(listener) }
    }
    @Suppress("DEPRECATION") // One-shot GPS fallback on API 26–29.
    private fun startTracking() {
        if (!hasLocation() || !started || gps) return
        if (!locationHint.startsWith("現在地") && !locationHint.startsWith("おおよそ")) {
            position = null; snapshot = null
            revision++; updating?.cancel(); busy = false
        }
        gps = true
        locationHint = "現在地を確認中…"
        val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val providers = (if (fine) listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER) else listOf(LocationManager.NETWORK_PROVIDER))
            .filter { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
        if (providers.isEmpty()) {
            gps = false
            locationHint = "位置情報サービスがオフです。端末の設定を確認してください。"
            return
        }
        val passive = providers.mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
            .filter { (SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos) in 0..900_000_000_000L }
            .maxByOrNull { it.elapsedRealtimeNanos }
        if (passive != null) listener.onLocationChanged(passive)
        else if (position == null) {
            // Approximate previous fix is stored locally by the widget service.
            val previous = WeatherBackground.storedFix(this)?.takeIf {
                it.isGps && it.recentForAlerts(System.currentTimeMillis())
            }
            if (previous != null && prefs.getString("region", null) == null) {
                position = Position(previous.lat, previous.lon)
                locationHint = "前回の取得地点。現在地を確認中…"
                refresh(force = true)
            }
        }
        val preferred = providers.first()
        runCatching { manager.requestLocationUpdates(preferred, 120_000L, 1000f, listener, Looper.getMainLooper()) }
        if (fine && preferred != LocationManager.GPS_PROVIDER && providers.contains(LocationManager.GPS_PROVIDER)) {
            waiting = lifecycleScope.launch {
                delay(7_000)
                if (gps && started && position == null) {
                    runCatching {
                        if (Build.VERSION.SDK_INT >= 30) {
                            val signal = CancellationSignal().also { freshFix = it }
                            manager.getCurrentLocation(LocationManager.GPS_PROVIDER, signal, mainExecutor) {
                                if (it != null) listener.onLocationChanged(it)
                            }
                        } else manager.requestSingleUpdate(LocationManager.GPS_PROVIDER, listener, Looper.getMainLooper())
                    }
                }
            }
        }
        lifecycleScope.launch {
            delay(20_000L)
            if (gps && started && position == null) locationHint = "現在地を取得できません。屋外で再試行するか、地域を選んでください。"
        }
    }
    private fun refresh(force: Boolean) {
        val place = position ?: return
        val now = SystemClock.elapsedRealtime()
        if (!force && (busy || lastLoadAt > 0L && now - lastLoadAt < 240_000L)) return
        if (force && busy && now - lastLoadAt < 1_000L && updating?.isActive == true && snapshot != null) return
        lastLoadAt = now
        val token = ++revision
        updating?.cancel()
        busy = true
        updating = lifecycleScope.launch {
            try {
                val data = withContext(Dispatchers.IO) { repository.load(place.lat, place.lon) }
                if (token == revision) {
                    snapshot = data
                    WeatherBackground.publish(this@MainActivity, data)
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) {
                if (token == revision) locationHint = "気象庁データを取得できませんでした。「更新」で再試行できます。"
            } finally { if (token == revision) busy = false }
        }
    }
    private fun toggleAlerts(value: Boolean) {
        if (value && Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else { alerts = value; WeatherBackground.setAlertsEnabled(this, value) }
    }
    private fun website(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }
    private fun distance(a: Position, b: Position): Float =
        FloatArray(1).also { Location.distanceBetween(a.lat, a.lon, b.lat, b.lon, it) }[0]
}

@Composable internal fun WeatherTheme(dark: Boolean, content: @Composable () -> Unit) {
    val colors = if (dark) darkColorScheme(
        primary = Color(0xFFAFDFFF), onPrimary = Color(0xFF10283D),
        secondaryContainer = Color(0xFF23445B), onSecondaryContainer = Color(0xFFF0F7FD),
        background = Color(0xFF101C28), onBackground = Color(0xFFF1F7FC),
        surface = Color(0xFF192B3B), onSurface = Color(0xFFF1F7FC),
        surfaceVariant = Color(0xFF243A4C), onSurfaceVariant = Color(0xFFCEDEEC),
        outline = Color(0xFF89A4B7), errorContainer = Color(0xFF66292C), onErrorContainer = Color(0xFFFFEBEA)
    ) else lightColorScheme(
        primary = Color(0xFF16537D), onPrimary = Color.White,
        secondaryContainer = Color(0xFFD6EBFA), onSecondaryContainer = Color(0xFF132B3E),
        background = Color(0xFFF0F6FA), onBackground = Color(0xFF142638),
        surface = Color.White, onSurface = Color(0xFF142638),
        surfaceVariant = Color(0xFFE1EDF5), onSurfaceVariant = Color(0xFF374E60),
        outline = Color(0xFF527187), errorContainer = Color(0xFFFBE1DD), onErrorContainer = Color(0xFF631F20)
    )
    MaterialTheme(colorScheme = colors, content = content)
}

@Composable internal fun WeatherHome(
    data: WeatherSnapshot?, position: Position?, busy: Boolean, hint: String, alerts: Boolean, night: String,
    regions: List<String>, onGps: () -> Unit, onRefresh: () -> Unit, onSample: (String) -> Unit,
    onAlert: (Boolean) -> Unit, onTheme: (String) -> Unit, onWebsite: (String) -> Unit,
) {
    var tab by remember { mutableStateOf(WeatherTab.NOW) }
    BackHandler(tab != WeatherTab.NOW) { tab = WeatherTab.NOW }
    val c = MaterialTheme.colorScheme
    Scaffold(
        containerColor = c.background, contentColor = c.onBackground,
        bottomBar = {
            NavigationBar(containerColor = c.surface) {
                WeatherTab.entries.forEach { t ->
                    NavigationBarItem(selected = tab == t, onClick = { tab = t },
                        icon = { Text(t.icon, fontSize = 19.sp) }, label = { Text(t.label) })
                }
            }
        }
    ) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
            val compact = maxHeight < 635.dp
            val wide = maxWidth >= 640.dp
            val shortWide = wide && maxHeight < 470.dp
            val largeFont = LocalDensity.current.fontScale > 1.22f
            val needsScroll = tab != WeatherTab.NOW || maxHeight < (if (wide) 300.dp else 490.dp) || largeFont
            val modifier = Modifier.widthIn(max = 1050.dp).fillMaxWidth().align(Alignment.TopCenter)
                .then(if (needsScroll) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .padding(horizontal = if (compact) 12.dp else 18.dp, vertical = if (shortWide) 3.dp else 10.dp)
            Column(modifier, verticalArrangement = Arrangement.spacedBy(if (shortWide) 4.dp else if (compact) 8.dp else 12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        if (!shortWide) Text("WEATHERFLOW  /  JAPAN", style = MaterialTheme.typography.labelSmall, color = c.primary)
                        Text(data?.area ?: "WeatherFlow Japan", style = if (compact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold, maxLines = if (largeFont) 2 else 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (tab == WeatherTab.NOW) OutlinedButton(onClick = if (position != null) onRefresh else onGps, enabled = !busy) {
                        Text(if (busy) "取得中" else if (position != null) "更新" else "現在地")
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().semantics { contentDescription = "天気を取得中" })
                when (tab) {
                    WeatherTab.NOW -> {
                        if (data == null) {
                            WeatherCard {
                                Text(if (busy) "気象庁のデータを取得しています" else if (position == null) "今日の天気を、ひと目で。" else "天気を表示できません", fontWeight = FontWeight.Bold)
                                if (hint.isNotBlank()) Text(hint, style = MaterialTheme.typography.bodyMedium)
                                if (!busy) Button(onClick = if (position == null) onGps else onRefresh) { Text(if (position == null) "現在地を使う" else "再試行") }
                                if (position == null) TextButton(onClick = { tab = WeatherTab.INFO }) { Text("地域を選ぶ") }
                            }
                        } else {
                            if (wide) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Box(Modifier.weight(1f)) { CurrentCard(data, compact, shortWide) }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    AlertCard(data) { tab = WeatherTab.INFO }
                                    DataStamp(data, hint, shortWide)
                                }
                            } else {
                                CurrentCard(data, compact, false)
                                AlertCard(data) { tab = WeatherTab.INFO }
                                DataStamp(data, hint, false)
                            }
                        }
                    }
                    WeatherTab.RADAR -> RadarPanel(data?.radar.orEmpty(), position, onWebsite)
                    WeatherTab.WEEK -> {
                        Text("週間天気", style = MaterialTheme.typography.titleLarge)
                        if (data?.days.isNullOrEmpty()) Text("週間予報を取得できませんでした。")
                        data?.days?.forEach { day ->
                            WeatherCard {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(formatDay(day.date), fontWeight = FontWeight.Bold)
                                        Text(day.weather ?: "天気データなし", style = MaterialTheme.typography.bodyMedium)
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text("${day.lowC?.let { "$it°" } ?: "—"} / ${day.highC?.let { "$it°" } ?: "—"}", fontWeight = FontWeight.Bold)
                                        Text(day.rainProbability?.let { "降水 $it%" } ?: "降水 —", style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                        if (data != null) DataStamp(data, "", false)
                    }
                    WeatherTab.INFO -> {
                        WeatherCard {
                            Text("気象警報・注意報", fontWeight = FontWeight.Bold)
                            if (data == null || data.unavailable.any { "警報" in it } || data.stale && data.warnings.isEmpty()) Text("取得状況を確認できません。気象庁のサイトをご確認ください。")
                            else if (data.warnings.isEmpty()) Text("この地域に発表中の警報・注意報はありません。")
                            else data.warnings.distinct().forEach { Text(it) }
                            TextButton(onClick = { onWebsite("https://www.jma.go.jp/bosai/warning/") }) { Text("気象庁で最新情報を見る") }
                        }
                        WeatherCard {
                            Text("地域", fontWeight = FontWeight.Bold)
                            Text(hint, style = MaterialTheme.typography.bodyMedium)
                            Button(onClick = onGps) { Text("現在地に自動切り替え") }
                            regions.chunked(3).forEach { row ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    row.forEach { region ->
                                        OutlinedButton(onClick = { onSample(region) }, modifier = Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 3.dp, vertical = 8.dp)) { Text(region) }
                                    }
                                }
                            }
                        }
                        WeatherCard {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("雨雲・大雪・凍結目安の通知", fontWeight = FontWeight.Bold)
                                    Text("最終取得地点を使う定期チェック。即時・防災通知ではありません。", style = MaterialTheme.typography.bodySmall)
                                }
                                Switch(checked = alerts, onCheckedChange = onAlert, modifier = Modifier.semantics { contentDescription = "天気通知" })
                            }
                            Text("配色", fontWeight = FontWeight.Bold)
                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                listOf("auto" to "端末", "light" to "ライト", "dark" to "ダーク").forEach { (value, label) ->
                                    FilterChip(selected = night == value, onClick = { onTheme(value) }, label = { Text(label) })
                                }
                            }
                        }
                        WeatherCard {
                            Text("出典とプライバシー", fontWeight = FontWeight.Bold)
                            Text("気象庁の公開資料を加工して表示。座標は端末内だけで地域・地図の区画に変換します。気象庁と国土地理院に対応する区画番号などの取得リクエストが送られます。広告・アカウント・解析なし。")
                            TextButton(onClick = { onWebsite("https://www.jma.go.jp/jma/kishou/info/coment.html") }) { Text("気象庁の利用規約") }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun WeatherCard(content: @Composable ColumnScope.() -> Unit) {
    val c = MaterialTheme.colorScheme
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(19.dp),
        colors = CardDefaults.cardColors(containerColor = c.surface, contentColor = c.onSurface)) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(5.dp), content = content)
    }
}

@Composable private fun CurrentCard(data: WeatherSnapshot, compact: Boolean, short: Boolean) = WeatherCard {
    val c = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text("現在の観測", color = c.primary, style = MaterialTheme.typography.labelMedium)
            Text(data.tempC?.let { "${(it * 10).roundToInt() / 10.0}°" } ?: "—°",
                fontSize = if (short) 30.sp else if (compact) 40.sp else 53.sp, fontWeight = FontWeight.Bold)
            Text(data.todayWeather ?: "予報データなし", style = MaterialTheme.typography.titleSmall,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        RainGauge(data.rainProbability, if (short) 76 else if (compact) 95 else 112)
    }
    HorizontalDivider(color = c.surfaceVariant)
    val station = data.station?.takeIf { it.isNotBlank() } ?: "観測点を取得できません"
    Text("アメダス：$station", style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
    Text("直近1時間の降水：${data.precipitationMm?.let { "$it mm" } ?: "—"}", style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
}

@Composable private fun RainGauge(value: Int?, diameter: Int) {
    val c = MaterialTheme.colorScheme
    val label = value?.let { "$it%" } ?: "—"
    Box(Modifier.size(diameter.dp).semantics { contentDescription = "降水確率 $label" }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(5.dp)) {
            drawArc(c.surfaceVariant, 135f, 270f, false, style = Stroke(7.dp.toPx(), cap = StrokeCap.Round))
            val fraction = value?.coerceIn(0, 100)?.div(100f) ?: 0f
            if (fraction > 0f) drawArc(c.primary, 135f, 270f * fraction, false, style = Stroke(7.dp.toPx(), cap = StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("降水確率", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable private fun AlertCard(data: WeatherSnapshot, click: () -> Unit) = WeatherCard {
    val incomplete = data.unavailable.any { "警報" in it } || data.stale && data.warnings.isEmpty()
    val summary = when {
        incomplete -> "警報・注意報：取得状況不明"
        data.warnings.isEmpty() -> "発表中の警報・注意報はありません"
        else -> data.warnings.distinct().take(2).joinToString("・")
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(summary, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        TextButton(onClick = click) { Text("詳細") }
    }
}

@Composable private fun DataStamp(data: WeatherSnapshot, hint: String, short: Boolean) {
    val c = MaterialTheme.colorScheme
    val stamp = if (data.updatedAtMillis > 0) formatUpdated(data.updatedAtMillis) else "—"
    Text("気象庁  ·  データ更新 $stamp${if (data.stale) "  ·  保存データ" else ""}", color = c.onBackground,
        style = MaterialTheme.typography.labelMedium, modifier = Modifier.testTag("last_update"))
    if (!short && data.unavailable.isNotEmpty()) Text("未取得：${data.unavailable.joinToString("・")}", style = MaterialTheme.typography.labelSmall)
    if (!short && hint.isNotBlank()) Text(hint, style = MaterialTheme.typography.labelSmall)
}
private val jst = ZoneId.of("Asia/Tokyo")
private fun formatDay(s: String) = runCatching {
    java.time.LocalDate.parse(s.take(10)).format(DateTimeFormatter.ofPattern("M/d (E)", java.util.Locale.JAPAN))
}.getOrDefault(s.take(10))
private fun formatUpdated(ms: Long) = DateTimeFormatter.ofPattern("M/d HH:mm", java.util.Locale.JAPAN).withZone(jst).format(Instant.ofEpochMilli(ms))
