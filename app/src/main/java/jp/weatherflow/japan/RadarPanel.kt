package jp.weatherflow.japan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.AtomicFile
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URL
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import javax.net.ssl.HttpsURLConnection
import kotlin.math.*

internal const val DISPLAY_ZOOM = 10
internal data class TileWindow(val x: Int, val y: Int, val dotX: Float, val dotY: Float)
internal fun windowFor(position: Position, zoom: Int = DISPLAY_ZOOM): TileWindow {
    val n = 1 shl zoom
    val lat = Math.toRadians(position.lat.coerceIn(-85.05, 85.05))
    val x = ((position.lon + 180) / 360 * n).coerceIn(0.0, n - 0.0001)
    val y = ((1 - ln(tan(lat) + 1 / cos(lat)) / PI) / 2 * n).coerceIn(0.0, n - 0.0001)
    val left = floor(x - 0.5).toInt().coerceIn(0, n - 2)
    val top = floor(y - 0.5).toInt().coerceIn(0, n - 2)
    return TileWindow(left, top, ((x - left) / 2).toFloat(), ((y - top) / 2).toFloat())
}

private data class TilePair(val base: Bitmap?, val echo: Bitmap?)
private data class MapFrame(val frame: RadarFrame, val window: TileWindow, val tiles: List<TilePair>, val fromCache: Boolean)
private data class Download(val image: Bitmap?, val cached: Boolean)

@Composable internal fun RadarPanel(frames: List<RadarFrame>, position: Position?, onWebsite: (String) -> Unit) {
    val context = LocalContext.current.applicationContext
    val c = MaterialTheme.colorScheme
    val sequence = remember(frames) {
        val unique = frames.distinctBy { it.validTime }
        unique.filterNot { it.predicted }.sortedBy { it.validTime }.takeLast(4) +
            unique.filter { it.predicted }.sortedBy { it.validTime }.filterIndexed { index, _ -> index % 2 == 0 }.take(6)
    }
    if (position == null || sequence.isEmpty()) {
        Text("雨雲レーダー", style = MaterialTheme.typography.titleLarge)
        Text(if (position == null) "先に現在地か地域を選んでください。" else "レーダーデータを取得できません。「いま」から更新してください。")
        return
    }
    val tiles = remember(position) { windowFor(position) }
    var index by remember(sequence, tiles) { mutableIntStateOf(sequence.indexOfLast { !it.predicted }.coerceAtLeast(0)) }
    var playing by remember(sequence, tiles) { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var retries by remember { mutableIntStateOf(0) }
    var rendered by remember(tiles) { mutableStateOf<MapFrame?>(null) }
    val selected = sequence[index]
    val tileStore = remember(context) { RadarTiles(context) }
    LaunchedEffect(selected, tiles, retries) {
        loading = true
        failed = false
        val image = tileStore.frame(selected, tiles)
        if (image.tiles.all { it.echo == null }) {
            failed = true
            rendered = image
            playing = false
        } else { rendered = image }
        loading = false
    }
    LaunchedEffect(playing, loading, index) {
        if (playing && !loading && !failed) {
            delay(850)
            index = (index + 1) % sequence.size
        }
    }
    val current = rendered
    val delivered = current?.frame
    val title = if (delivered != null) "${radarTime(delivered.validTime)} ${if (delivered.predicted) "予測" else "実況"}" else "取得中"
    Text("雨雲レーダー", style = MaterialTheme.typography.titleLarge)
    Text("$title${if (current?.fromCache == true) " · 保存画像" else ""}", color = c.primary, style = MaterialTheme.typography.titleMedium)
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFDCEBF2))) {
        Canvas(Modifier.fillMaxWidth().heightIn(max = 365.dp).aspectRatio(1f)
            .semantics { contentDescription = "雨雲地図。丸い印が選択地点。$title" }) {
            if (current != null) {
                for ((i,tile) in current.tiles.withIndex()) {
                    val w = (size.width / 2).roundToInt()
                    val h = (size.height / 2).roundToInt()
                    val xy = IntOffset(i % 2 * w, i / 2 * h)
                    tile.base?.let { drawImage(it.asImageBitmap(), dstOffset = xy, dstSize = IntSize(w,h)) }
                    tile.echo?.let { drawImage(it.asImageBitmap(), dstOffset = xy, dstSize = IntSize(w,h), alpha = .90f) }
                }
            }
            val x = size.width * tiles.dotX
            val y = size.height * tiles.dotY
            drawCircle(Color(0xFF0C294C), 9.dp.toPx(), Offset(x,y))
            drawCircle(Color.White, 6.dp.toPx(), Offset(x,y), style = Stroke(2.dp.toPx()))
        }
    }
    if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().semantics { contentDescription = "レーダー画像を取得中" })
    if (failed || (!loading && current?.tiles?.any { it.echo == null } == true)) {
        Text(if (failed) "雨雲画像を取得できません。無降水とは限りません。" else "一部の区画の雨雲画像を取得できません。")
    }
    if (!loading && current?.tiles?.any { it.base == null } == true) Text("一部の背景地図を取得できません。")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(onClick = { playing = false; if (index > 0) index-- }, enabled = index > 0) { Text("前") }
        Button(onClick = { if (failed) retries++ else playing = !playing }, enabled = !loading) {
            Text(if (failed) "再試行" else if (playing) "停止" else "再生")
        }
        OutlinedButton(onClick = { playing = false; if (index < sequence.lastIndex) index++ }, enabled = index < sequence.lastIndex) { Text("次") }
    }
    if (sequence.size > 1) Slider(value = index.toFloat(), onValueChange = { playing = false; index = it.roundToInt().coerceIn(0, sequence.lastIndex) },
        valueRange = 0f..sequence.lastIndex.toFloat(), steps = (sequence.size - 2).coerceAtLeast(0),
        modifier = Modifier.semantics { contentDescription = "レーダーの時刻" })
    Text("雨雲：気象庁（高解像度降水ナウキャスト）／ 背景：地理院タイル（国土地理院）",
        color = c.onBackground, style = MaterialTheme.typography.bodySmall)
    TextButton(onClick = { onWebsite("https://maps.gsi.go.jp/development/ichiran.html") }) { Text("国土地理院：地理院タイルの出典") }
    Text("色の目安：青は弱い雨、黄色から赤は強い雨。表示は気象庁の配色に基づきます。", style = MaterialTheme.typography.bodySmall)
}

internal fun radarTime(value: String): String = runCatching {
    val utc = LocalDateTime.parse(value, DateTimeFormatter.ofPattern("uuuuMMddHHmmss"))
    utc.atOffset(ZoneOffset.UTC).atZoneSameInstant(java.time.ZoneId.of("Asia/Tokyo"))
        .format(DateTimeFormatter.ofPattern("M/d HH:mm"))
}.getOrDefault(value.take(16))

private class RadarTiles(context: Context) {
    private val directory = File(context.cacheDir, "radar-v1").apply { mkdirs() }
    private val memory = android.util.LruCache<String, Bitmap>(20)
    suspend fun frame(radar: RadarFrame, window: TileWindow): MapFrame = withContext(Dispatchers.IO) {
        coroutineScope {
            val rows = (0..3).map { i ->
                async {
                    val x = window.x + i % 2
                    val y = window.y + i / 2
                    val base = load("https://cyberjapandata.gsi.go.jp/xyz/pale/$DISPLAY_ZOOM/$x/$y.png", true)
                    val echo = load(radar.tileUrl(DISPLAY_ZOOM, x, y), false)
                    TilePair(base.image, echo.image) to echo.cached
                }
            }.map { it.await() }
            trim()
            MapFrame(radar, window, rows.map { it.first }, rows.any { it.second })
        }
    }
    private fun load(url: String, base: Boolean): Download {
        memory.get(url)?.let { return Download(it, !base) }
        val id = MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val disk = File(directory, "$id.png")
        if (!base && disk.isFile && disk.length() in 1..1_000_000L) BitmapFactory.decodeFile(disk.path)?.let {
            memory.put(url, it)
            return Download(it, !base)
        }
        repeat(2) { attempt ->
            val result = runCatching {
                val location = URL(url)
                if (location.protocol != "https" || location.host !in setOf("www.jma.go.jp","www.data.jma.go.jp","cyberjapandata.gsi.go.jp")) return Download(null, false)
                val con = location.openConnection() as HttpsURLConnection
                try {
                    con.instanceFollowRedirects = false
                    con.connectTimeout = 4500
                    con.readTimeout = 5000
                    con.setRequestProperty("Accept", "image/png")
                    if (con.responseCode == 404) return Download(null, false)
                    if (con.responseCode !in 200..299) error("Tile unavailable")
                    val bytes = con.inputStream.use { stream ->
                        val buf = ByteArray(4096)
                        val out = ByteArrayOutputStream()
                        while (true) {
                            val n = stream.read(buf)
                            if (n < 0) break
                            if (out.size() + n > 1_000_000) error("Tile too large")
                            out.write(buf,0,n)
                        }
                        out.toByteArray()
                    }
                    val dims = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes,0,bytes.size,dims)
                    if (dims.outWidth !in 1..512 || dims.outHeight !in 1..512) error("Unexpected tile dimensions")
                    val bitmap = BitmapFactory.decodeByteArray(bytes,0,bytes.size) ?: error("Invalid tile")
                    if (!base) synchronized(directory) {
                        val file = AtomicFile(disk)
                        runCatching {
                            val stream = file.startWrite()
                            try { stream.write(bytes); file.finishWrite(stream) }
                            catch (e: Exception) { file.failWrite(stream); throw e }
                        }
                    }
                    memory.put(url, bitmap)
                    Download(bitmap, false)
                } finally { con.disconnect() }
            }.getOrNull()
            if (result != null) return result
            if (attempt == 0) Thread.sleep(300)
        }
        return Download(null, false)
    }
    private fun trim() = synchronized(directory) {
        directory.listFiles()?.filter { it.isFile && it.extension == "png" }
            ?.sortedByDescending { it.lastModified() }?.drop(140)?.forEach { it.delete() }
    }
}
