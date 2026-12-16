package jp.weatherflow.japan

import android.content.Context
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets.UTF_8
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.zip.GZIPInputStream
import kotlin.math.*

const val JMA_TERMS = "https://www.jma.go.jp/jma/kishou/info/coment.html"
const val JMA_WARNINGS = "https://www.jma.go.jp/bosai/warning/"
const val JMA_NOWCAST = "https://www.jma.go.jp/bosai/nowc/"
private const val ROOT = "https://www.jma.go.jp/bosai/"
private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE
private val JST = ZoneId.of("Asia/Tokyo")
private val UTC_KEY = DateTimeFormatter.ofPattern("uuuuMMddHHmmss").withZone(ZoneOffset.UTC)
private val JST_KEY = DateTimeFormatter.ofPattern("uuuuMMddHHmmss").withZone(JST)
private fun jmaInstant(s: String): Instant? = runCatching { OffsetDateTime.parse(s).toInstant() }.getOrNull()
private fun radarInstant(s: String): Instant? = runCatching { Instant.from(UTC_KEY.parse(s)) }.getOrNull()

data class ForecastDay(val date: String, val weather: String?, val rainProbability: Int?, val lowC: Int?, val highC: Int?)
data class RadarFrame(val baseTime: String, val validTime: String, val predicted: Boolean) {
    val validAtMillis: Long get() = radarInstant(validTime)?.toEpochMilli() ?: 0L
    fun tileUrl(z: Int, x: Int, y: Int): String {
        require(z in 5..10 && x in 0 until (1 shl z) && y in 0 until (1 shl z))
        require(baseTime.length == 14 && validTime.length == 14 && baseTime.all(Char::isDigit) && validTime.all(Char::isDigit))
        return "${ROOT}jmatile/data/nowc/$baseTime/none/$validTime/surf/hrpns/$z/$x/$y.png"
    }
    fun jstLabel(): String = radarInstant(validTime)?.atZone(JST)?.format(DateTimeFormatter.ofPattern("HH:mm")) ?: "時刻不明"
}
data class WeatherSnapshot(
    val area: String, val station: String?, val tempC: Double?, val precipitationMm: Double?,
    val todayWeather: String?, val rainProbability: Int?, val days: List<ForecastDay>,
    val warnings: List<String>, val radar: List<RadarFrame>, val updatedAtMillis: Long,
    val stale: Boolean, val unavailable: List<String>,
    val stationDistanceKm: Double? = null, val observationAtMillis: Long? = null,
    val forecastIssuedAtMillis: Long? = null, val warningIssuedAtMillis: Long? = null,
    val areaCode: String? = null, val stationCode: String? = null,
)
data class WeatherArea(val cityCode: String, val officeCode: String, val forecastCode: String, val city: String,
    val office: String, val region: String) {
    val displayName: String get() = "$office・$city"
}
data class RadarTilePoint(val x: Int, val y: Int, val pixelX: Int, val pixelY: Int)

object RadarGrid {
    fun tilePoint(latitude: Double, longitude: Double, zoom: Int): RadarTilePoint {
        require(latitude.isFinite() && longitude.isFinite() && zoom in 5..10)
        val lat = latitude.coerceIn(-85.05112878,85.05112878) * PI / 180
        val count = 1 shl zoom
        val x = (longitude.coerceIn(-180.0,180.0) + 180) / 360 * count
        val y = (1.0 - ln(tan(lat) + 1 / cos(lat)) / PI) / 2 * count
        val tx = x.toInt().coerceIn(0, count - 1)
        val ty = y.toInt().coerceIn(0, count - 1)
        return RadarTilePoint(tx, ty, ((x - tx) * 256).toInt().coerceIn(0,255), ((y - ty) * 256).toInt().coerceIn(0,255))
    }
}
private data class Ring(val xy: IntArray) {
    val minX: Int = xy.indices.step(2).minOf { xy[it] }
    val maxX: Int = xy.indices.step(2).maxOf { xy[it] }
    val minY: Int = xy.indices.step(2).minOf { xy[it+1] }
    val maxY: Int = xy.indices.step(2).maxOf { xy[it+1] }
    fun contains(x: Double, y: Double): Boolean {
        if (x < minX || x > maxX || y < minY || y > maxY) return false
        var inside = false
        var k = xy.size - 2
        for (i in xy.indices step 2) {
            val a = xy[i+1]; val b = xy[k+1]
            if ((a > y) != (b > y) && x < (xy[k] - xy[i]) * (y - a) / (b - a) + xy[i]) inside = !inside
            k = i
        }
        return inside
    }
}
private data class AreaPolygon(val area: WeatherArea, val rings: List<Ring>)
internal class AreaIndex(input: java.io.InputStream) {
    private val polygons: List<AreaPolygon> = DataInputStream(GZIPInputStream(input)).use { s ->
        require(String(ByteArray(5).also(s::readFully), Charsets.US_ASCII) == "WFJP2")
        buildList {
            while (true) {
                fun utf():String = String(ByteArray(s.readUnsignedShort()).also(s::readFully), UTF_8)
                val city = utf(); if (city.isEmpty()) break
                val meta = WeatherArea(city, utf(), utf(), utf(), utf(), utf())
                val rings = List(s.readUnsignedShort()) { Ring(IntArray(s.readUnsignedShort()*2) { s.readInt() }) }
                add(AreaPolygon(meta, rings))
            }
        }
    }
    fun lookup(lat: Double, lon: Double): WeatherArea? {
        if (!lat.isFinite() || !lon.isFinite() || lat !in 20.0..47.0 || lon !in 122.0..155.0) return null
        return polygons.firstOrNull { p -> p.rings.count { it.contains(lon * 10000, lat * 10000) } % 2 == 1 }?.area
    }
}

private data class Cached(val bytes: ByteArray, val millis: Long, val stale: Boolean) {
    val text get() = String(bytes, UTF_8)
}
private data class CachePolicy(val fresh: Long, val staleLimit: Long, val limitBytes: Int = 1_800_000)
private class HttpCache(private val dir: File, private val online: () -> Boolean) {
    private val digest get() = MessageDigest.getInstance("SHA-256")
    fun read(path: String, policy: CachePolicy, valid: (ByteArray) -> Boolean): Cached? = synchronized(lock) {
        require(!path.startsWith('/') && !path.contains("..") && path.matches(Regex("[a-zA-Z0-9_./]+")))
        val key = digest.digest(path.toByteArray(UTF_8)).take(16).joinToString("") { "%02x".format(it.toInt() and 255) }
        val file = File(dir, "$key.cache")
        val now = System.currentTimeMillis()
        val old = runCatching {
            val m = file.lastModified()
            if (m > 0 && file.length() in 1..policy.limitBytes.toLong() && now - m in 0..policy.staleLimit) {
                val b = file.readBytes()
                if (valid(b)) Cached(b, m, now - m > policy.fresh) else null
            } else null
        }.getOrNull()
        if (!online()) return@synchronized old?.copy(stale = true)
        if (old != null && !old.stale) return@synchronized old
        if ((failures["$key"] ?: 0L) > now) return@synchronized old
        var retry = false
        for (attempt in 0..1) {
            if (attempt == 1 && !retry) break
            try {
                if (attempt == 1) Thread.sleep(450)
                val c = (URL(ROOT + path).openConnection() as HttpURLConnection)
                try {
                    c.connectTimeout = 4_000; c.readTimeout = 5_000; c.instanceFollowRedirects = false
                    c.useCaches = false
                    c.setRequestProperty("User-Agent", "WeatherFlowJapan/1.0 (personal weather viewer)")
                    val status = c.responseCode
                    if (status != 200) {
                        retry = status in 500..599
                        continue
                    }
                    val b = c.inputStream.use { ins ->
                        val out = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            val n = ins.read(buffer); if (n < 0) break
                            if (out.size() + n > policy.limitBytes) throw IOException("Response too large")
                            out.write(buffer,0,n)
                        }
                        out.toByteArray()
                    }
                    if (!valid(b)) { retry = false; continue }
                    runCatching {
                        dir.mkdirs()
                        val atomic = AtomicFile(file)
                        val output = atomic.startWrite()
                        try { output.write(b); atomic.finishWrite(output) } catch (e: IOException) { atomic.failWrite(output); throw e }
                        file.setLastModified(System.currentTimeMillis())
                        val files = dir.listFiles { f -> f.name.endsWith(".cache") }.orEmpty()
                        if (files.size > 150) files.sortedByDescending { it.lastModified() }.drop(130).forEach(File::delete)
                    }
                    failures.remove(key)
                    return@synchronized Cached(b, System.currentTimeMillis(), false)
                } finally { c.disconnect() }
            } catch (_: IOException) { retry = true }
              catch (_: InterruptedException) { Thread.currentThread().interrupt(); break }
        }
        if (failures.size > 200) failures.entries.removeAll { it.value < now }
        failures[key] = System.currentTimeMillis() + 3*MINUTE
        old
    }
    companion object {
        private val lock = Any()
        private val failures = mutableMapOf<String,Long>()
    }
}
private fun JSONObject.ja() = optJSONObject("area")
private fun JSONObject.str(k:String):String? = if (!has(k) || isNull(k)) null else optString(k).trim().takeIf { it.isNotEmpty() }
private fun JSONArray?.objects():List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull(::optJSONObject)
private fun JSONArray?.values():List<String?> = if (this == null) emptyList() else (0 until length()).map {
    if (isNull(it)) null else optString(it).trim().takeIf(String::isNotEmpty)
}
private fun JSONArray?.value(i:Int):String? = if (this == null || i !in 0 until length() || isNull(i)) null else optString(i).trim().takeIf(String::isNotEmpty)
private fun String.weather():String? = when(firstOrNull()) { '1'->"晴れ"; '2'->"くもり"; '3'->"雨"; '4'->"雪"; else->null }
private fun String?.pct()=this?.toIntOrNull()?.takeIf { it in 0..100 }
private fun JSONArray?.readObservation():Double? = if (this != null && length()>1 && !isNull(0) && optInt(1,-1)==0) optDouble(0).takeIf(Double::isFinite) else null
private data class Station(val id:String,val name:String,val distance:Double)
private fun JSONObject.stations(latitude:Double,longitude:Double):List<Station> = keys().asSequence().mapNotNull { id ->
    val row=optJSONObject(id) ?: return@mapNotNull null
    val lat=row.optJSONArray("lat") ?: return@mapNotNull null
    val lon=row.optJSONArray("lon") ?: return@mapNotNull null
    val x=lat.optDouble(0)+lat.optDouble(1)/60; val y=lon.optDouble(0)+lon.optDouble(1)/60
    val name=row.str("kjName") ?: return@mapNotNull null
    val distance=distanceKm(latitude,longitude,x,y)
    if (!distance.isFinite()) null else Station(id,name,distance)
}.sortedBy { it.distance }.toList()
internal fun distanceKm(a:Double,b:Double,c:Double,d:Double):Double {
    val p=PI/180
    val s=sin((c-a)*p/2).pow(2)+cos(a*p)*cos(c*p)*sin((d-b)*p/2).pow(2)
    return 12742*asin(sqrt(s.coerceIn(0.0,1.0)))
}

private data class ForecastResult(val weather:String?,val rain:Int?,val days:List<ForecastDay>,val issued:Long?)
internal fun forecastDays(json:String, areaCode:String, officeCode:String, now:Instant):List<ForecastDay> =
    forecast(JSONArray(json),areaCode,officeCode,now,emptyList(),emptyList()).days
private fun forecast(doc:JSONArray, area:String, office:String, now:Instant, stations:List<Station>, weeklyCodes:List<String>):ForecastResult {
    val today=now.atZone(JST).toLocalDate()
    val dated=sortedMapOf<LocalDate,ForecastDay>()
    fun insert(day:LocalDate,fill:(ForecastDay)->ForecastDay) {
        if (day < today || day > today.plusDays(7)) return
        dated[day]=fill(dated[day] ?: ForecastDay(day.toString(),null,null,null,null))
    }
    fun select(series:JSONObject, byDistance:Boolean,weekly:Boolean):JSONObject? {
        val entries=series.optJSONArray("areas").objects()
        val map=entries.mapNotNull { e -> e.ja()?.str("code")?.let{it to e} }.toMap()
        if (byDistance) return stations.firstNotNullOfOrNull { map[it.id] } ?: entries.singleOrNull()
        return map[area] ?: (if(weekly) weeklyCodes.firstNotNullOfOrNull { map[it] } else null) ?: map[office] ?: entries.singleOrNull()
    }
    var nowProbability:Int?=null
    var issue:Long?=null
    // Add weekly values first; then overwrite with more detailed short-term values when available.
    doc.objects().asReversed().forEach { block ->
        val weekly=block.has("tempAverage") || block.has("precipAverage") || block.optJSONArray("timeSeries").objects().any { series ->
            series.optJSONArray("areas").objects().any { it.has("tempsMin") }
        }
        if (!weekly) issue=block.str("reportDatetime")?.let(::jmaInstant)?.toEpochMilli() ?: issue
        block.optJSONArray("timeSeries").objects().forEach timeSeries@{ series ->
            val times=series.optJSONArray("timeDefines").values().map { it?.let(::jmaInstant) }
            val types=series.optJSONArray("areas").objects().firstOrNull() ?: return@timeSeries
            val temperature=types.has("temps") || types.has("tempsMin")
            val row=select(series,temperature,weekly) ?: return@timeSeries
            if (types.has("pops") && !weekly) {
                val blocks=times.mapIndexedNotNull { i,t -> t?.let { instant -> row.optJSONArray("pops").value(i).pct()?.let { instant to it } } }
                val matching=blocks.filter { (t,_) -> !t.isAfter(now) && t.plusSeconds(21600).isAfter(now) }.maxByOrNull { it.first }
                nowProbability=matching?.second ?: blocks.firstOrNull { (t,_) -> t.isAfter(now) && t.atZone(JST).toLocalDate()==today }?.second
                blocks.groupBy { it.first.atZone(JST).toLocalDate() }.forEach { (date,values) ->
                    insert(date) { it.copy(rainProbability=values.maxOf { p -> p.second }) }
                }
                return@timeSeries
            }
            times.forEachIndexed { i,t ->
                if (t == null) return@forEachIndexed
                val jst=t.atZone(JST); val d=jst.toLocalDate()
                val sky=row.optJSONArray("weathers").value(i)?.replace('　',' ') ?: row.optJSONArray("weatherCodes").value(i)?.weather()
                val p=row.optJSONArray("pops").value(i).pct()
                var low=row.optJSONArray("tempsMin").value(i)?.toIntOrNull()
                var high=row.optJSONArray("tempsMax").value(i)?.toIntOrNull()
                val raw=row.optJSONArray("temps").value(i)?.toIntOrNull()
                if (raw != null && jst.hour == 0 && times.take(i).none { it?.atZone(JST)?.let { other -> other.toLocalDate()==d && other.hour>0 }==true }) low=raw
                if (raw != null && jst.hour in 6..21) high=raw
                insert(d) { it.copy(weather=sky ?: it.weather, rainProbability=p ?: it.rainProbability,lowC=low ?: it.lowC, highC=high ?: it.highC) }
            }
        }
    }
    return ForecastResult(dated[today]?.weather,nowProbability ?: dated[today]?.rainProbability,dated.values.toList(),issue)
}


private val warningName = mapOf(
    "33" to "レベル５大雨特別警報","43" to "レベル４大雨危険警報","03" to "レベル３大雨警報","10" to "レベル２大雨注意報",
    "39" to "レベル５土砂災害特別警報","49" to "レベル４土砂災害危険警報","09" to "レベル３土砂災害警報","29" to "レベル２土砂災害注意報",
    "38" to "レベル５高潮特別警報","48" to "レベル４高潮危険警報","08" to "レベル３高潮警報","19" to "レベル２高潮注意報",
    "35" to "暴風特別警報","05" to "暴風警報","15" to "強風注意報",
    "32" to "暴風雪特別警報","02" to "暴風雪警報","13" to "風雪注意報",
    "36" to "大雪特別警報","06" to "大雪警報","12" to "大雪注意報",
    "37" to "波浪特別警報","07" to "波浪警報","16" to "波浪注意報",
    "14" to "雷注意報","17" to "融雪注意報","20" to "濃霧注意報","21" to "乾燥注意報","22" to "なだれ注意報",
    "23" to "低温注意報","24" to "霜注意報","25" to "着氷注意報","26" to "着雪注意報")
private data class WarningResult(val names:List<String>,val issued:Long?)
internal fun warningLabels(json:String,cityCode:String):List<String>? = warnings(JSONArray(json),cityCode)?.names
private fun warnings(doc:JSONArray,cityCode:String):WarningResult? {
    var available=doc.length()==0; var newest:Long?=null
    val active=mutableSetOf<String>()
    // Latest category telegram wins; expiry/cancellation is based on the official status, not a guessed timeout.
    val categories=doc.objects().groupBy { it.str("dataTypeCode") ?: "unknown" }
    for (rows in categories.values) {
        val latest=rows.maxByOrNull { it.str("controlDatetime")?.let(::jmaInstant) ?: it.str("reportDatetime")?.let(::jmaInstant) ?: Instant.EPOCH } ?: continue
        val at=latest.str("reportDatetime")?.let(::jmaInstant)?.toEpochMilli()
        if (at != null && (newest == null || at > newest)) newest=at
        val entry=latest.optJSONObject("warning")?.optJSONArray("class20Items").objects().firstOrNull { it.str("areaCode")==cityCode } ?: continue
        available=true
        if (latest.str("infoType")=="取消") continue
        for (k in entry.optJSONArray("kinds").objects()) {
            val status=k.str("status") ?: continue
            val code=k.str("code") ?: continue
            if (status!="解除" && status!="発表警報・注意報はなし") active.add(warningName[code] ?: "気象情報（コード $code）")
        }
    }
    return if (available) WarningResult(active.sortedWith(compareBy<String> {
        when { it.contains("特別警報")->0; it.contains("危険警報")->1; it.contains("警報")->2; else->3 }
    }.thenBy { it }),newest) else null
}
internal fun radarFrames(observed:JSONArray?,predicted:JSONArray?,nowMillis:Long):List<RadarFrame> {
    fun parse(doc:JSONArray?,future:Boolean)=doc.objects().mapNotNull {
        val base=it.str("basetime") ?: return@mapNotNull null
        val time=it.str("validtime") ?: return@mapNotNull null
        val b=radarInstant(base)?.toEpochMilli() ?: return@mapNotNull null
        val v=radarInstant(time)?.toEpochMilli() ?: return@mapNotNull null
        if (future == (v>b) && b in (nowMillis-6*HOUR)..(nowMillis+10*MINUTE) && v-b in 0..HOUR)
            RadarFrame(base,time,future) else null
    }
    val prev=parse(observed,false).distinctBy(RadarFrame::validTime).sortedBy(RadarFrame::validTime).takeLast(6)
    val next=parse(predicted,true).sortedByDescending(RadarFrame::baseTime).distinctBy(RadarFrame::validTime)
        .filter { it.validAtMillis > nowMillis }.sortedBy(RadarFrame::validTime).take(12)
    return prev+next
}
private data class Observation(val station:Station,val temp:Double?,val rain:Double?,val observedAt:Long)

class WeatherRepository(private val context:Context) {
    private val cache=HttpCache(File(context.noBackupFilesDir,"weatherflow-jma")) {
        runCatching { context.getSystemService(ConnectivityManager::class.java)?.activeNetwork != null }
            .getOrDefault(true)
    }
    private val weeklyGroups by lazy {
        runCatching { JSONObject(context.assets.open("jma_week_area05.json").bufferedReader(UTF_8).use { it.readText() }) }.getOrNull()
    }
    fun locate(latitude:Double,longitude:Double):WeatherArea? = areaIndex(context)?.lookup(latitude,longitude)

    /** Blocking network/file I/O. Call on an IO dispatcher, not main. Coordinates are never in query parameters. */
    fun load(latitude:Double,longitude:Double,includeRadar:Boolean=true):WeatherSnapshot {
        val area=locate(latitude,longitude)
        val now=Instant.now()
        if (area==null) return WeatherSnapshot("予報区を判定できません",null,null,null,null,null,emptyList(),
            emptyList(),emptyList(),0L,false,listOf("位置の予報区"))
        val missing=mutableListOf<String>()
        val used=mutableListOf<Cached>()
        fun array(path:String,p:CachePolicy,check:(JSONArray)->Boolean={true}):Pair<Cached,JSONArray>? =
            cache.read(path,p) { runCatching { check(JSONArray(String(it,UTF_8))) }.getOrDefault(false) }
                ?.let { it to JSONArray(it.text) }
        fun obj(path:String,p:CachePolicy):Pair<Cached,JSONObject>? =
            cache.read(path,p) { runCatching { JSONObject(String(it,UTF_8)).length()>0 }.getOrDefault(false) }
                ?.let { it to JSONObject(it.text) }
        val stationReply=obj("amedas/const/amedastable.json",CachePolicy(7*24*HOUR,365*24*HOUR))
            ?.second?.stations(latitude,longitude).orEmpty()
        val f=array("forecast/data/forecast/${area.officeCode}.json",CachePolicy(30*MINUTE,48*HOUR)) {
            it.objects().any { o -> o.optJSONArray("timeSeries").objects().isNotEmpty() }
        }
        val predict=f?.second?.let { forecast(it,area.forecastCode,area.officeCode,now,stationReply,weeklyGroups?.optJSONArray(area.forecastCode).values().filterNotNull()) }
        if (predict==null || predict.weather==null) missing.add("現在の予報")
        if (predict==null || predict.days.size<5) missing.add("週間天気")
        if (predict!=null && (predict.weather!=null || predict.days.isNotEmpty())) used.add(f.first)

        val obsTime=cache.read("amedas/data/latest_time.txt",CachePolicy(10*MINUTE,90*MINUTE,128)) {
            jmaInstant(String(it,UTF_8).trim()) != null
        }?.let { it to jmaInstant(it.text.trim())!! }
        var reading:Observation?=null
        if (obsTime!=null) {
            for (delta in listOf(0L,600L,1200L)) {
                val at=obsTime.second.minusSeconds(delta)
                if (at.isAfter(now.plusSeconds(90)) || at.isBefore(now.minusSeconds(90*60L))) continue
                val key=JST_KEY.format(at)
                val map=obj("amedas/data/map/$key.json",CachePolicy(24*HOUR,24*HOUR))
                if (map==null) continue
                // Keep temperature and rain from the same station. Prefer one with both, but don't invent missing readings.
                val available=stationReply.asSequence().takeWhile { it.distance<=60.0 }.take(15).mapNotNull { s ->
                    val row=map.second.optJSONObject(s.id) ?: return@mapNotNull null
                    val temp=row.optJSONArray("temp").readObservation()?.takeIf { it in -100.0..100.0 }
                    val rain=row.optJSONArray("precipitation1h").readObservation()?.takeIf { it >= 0.0 }
                    if (temp==null && rain==null) null else Observation(s,temp,rain,at.toEpochMilli())
                }.toList()
                reading=available.firstOrNull { it.temp!=null && it.rain!=null && it.station.distance<=(available[0].station.distance+15.0) }
                    ?: available.firstOrNull()
                if (reading!=null) { used.add(obsTime.first); break }
            }
        }
        if (reading==null) missing.add("アメダス")
        val w=array("warning/data/r8/${area.officeCode}.json",CachePolicy(10*MINUTE,3*HOUR)) {
            it.length()==0 || it.objects().any { o -> o.has("warning") }
        }
        val warning=w?.second?.let { warnings(it,area.cityCode) }
        if (warning==null || w.first.stale) missing.add("最新の警報・注意報")
        if (warning!=null) used.add(w.first)

        var radar=emptyList<RadarFrame>()
        if (includeRadar) {
            val rp=CachePolicy(5*MINUTE,3*HOUR,64_000)
            val a=array("jmatile/data/nowc/targetTimes_N1.json",rp) { it.objects().any { o -> o.has("basetime") } }
            val b=array("jmatile/data/nowc/targetTimes_N2.json",rp) { it.objects().any { o -> o.has("basetime") } }
            radar=radarFrames(a?.second,b?.second,now.toEpochMilli())
            if (a==null || radar.none { !it.predicted }) missing.add("雨雲レーダー")
            if (b==null || radar.none { it.predicted }) missing.add("降水ナウキャスト予測")
            a?.first?.let(used::add); b?.first?.let(used::add)
        }
        return WeatherSnapshot(area.displayName,reading?.station?.name,reading?.temp,reading?.rain,predict?.weather,
            predict?.rain,predict?.days.orEmpty(),warning?.names.orEmpty(),radar,used.maxOfOrNull { it.millis } ?: 0L,
            used.any { it.stale },missing,reading?.station?.distance,reading?.observedAt,predict?.issued,warning?.issued,
            area.cityCode,reading?.station?.id)
    }

    /** Download/cache requested display tile only; animation reuses file cache and should never poll. */
    fun radarTile(frame:RadarFrame,z:Int,x:Int,y:Int):ByteArray? {
        val p=frame.tileUrl(z,x,y).removePrefix(ROOT)
        return cache.read(p,CachePolicy(48*HOUR,48*HOUR,900_000)) { b ->
            b.size>30 && b[0]==(0x89).toByte() && b[1]==0x50.toByte() && b[2]==0x4e.toByte() && b[3]==0x47.toByte() &&
                b.sliceArray(16..23).contentEquals(byteArrayOf(0,0,1,0,0,0,1,0))
        }?.bytes
    }

    /** Best-effort JMA tile evidence of nearby approaching precipitation; returns null when coverage or freshness is unclear. */
    fun expectedPrecipitationMinutes(latitude:Double,longitude:Double,snapshot:WeatherSnapshot):Int? {
        if (snapshot.stale || snapshot.radar.isEmpty() || locate(latitude,longitude)?.cityCode != snapshot.areaCode) return null
        val now=System.currentTimeMillis()
        val z=10; val p=RadarGrid.tilePoint(latitude,longitude,z)
        val observed=snapshot.radar.filter { !it.predicted }.maxByOrNull { it.validAtMillis } ?: return null
        if (observed.validAtMillis !in (now-15*MINUTE)..now) return null
        val target=snapshot.radar.filter { it.predicted && it.baseTime==observed.baseTime && it.validAtMillis in
            (now+5*MINUTE)..(now+30*MINUTE) }.minByOrNull { abs(it.validAtMillis-now-15*MINUTE) } ?: return null
        fun sample(frame:RadarFrame,ignoreMissing:Boolean):Int? {
            val img=radarTile(frame,z,p.x,p.y) ?: return null
            val bitmap=BitmapFactory.decodeByteArray(img,0,img.size) ?: return null
            try {
                var wet=0
                for (u in -2..2) for (v in -2..2) {
                    val dx=p.pixelX+u; val dy=p.pixelY+v
                    if (dx !in 0..255 || dy !in 0..255) continue
                    val pixel=bitmap.getPixel(dx,dy)
                    if ((pixel ushr 24)<100) continue
                    if (pixel and 0xffffff in RAIN_PALETTE) wet++ else if (!ignoreMissing) return null
                }
                return wet
            } finally { bitmap.recycle() }
        }
        val recordedRain=sample(observed,false) ?: return null
        if (recordedRain > 0) return null
        val upcoming=sample(target,true) ?: return null
        return if (upcoming>=4) ceil((target.validAtMillis-now).toDouble()/MINUTE).toInt() else null
    }

    companion object {
        private val RAIN_PALETTE=setOf(0xf2f2ff,0xa0d2ff,0x218cff,0x0041ff,0xfafa00,0xff9900,0xff2800,0xb40068)
        @Volatile private var index:AreaIndex?=null
        private fun areaIndex(context:Context):AreaIndex? = index ?: synchronized(this) {
            index ?: runCatching { context.assets.open("jma_areas.wfg").use(::AreaIndex) }.getOrNull()?.also { index=it }
        }
    }
}

