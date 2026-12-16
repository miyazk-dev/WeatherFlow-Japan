package jp.weatherflow.japan

import java.io.File
import java.time.Instant
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class WeatherRepositoryTest {
    @Test fun offlineAreaIndexResolveMovementAndOutOfJapan() {
        val file = listOf(
            File(System.getProperty("weatherflow.areaAsset","src/main/assets/jma_areas.wfg")),
            File("app/src/main/assets/jma_areas.wfg"),
        ).first(File::exists)
        val area=file.inputStream().use(::AreaIndex)
        assertEquals("200010",area.lookup(36.6486,138.1945)?.forecastCode)
        assertEquals("200020",area.lookup(36.2380,137.9720)?.forecastCode)
        assertEquals("130010",area.lookup(35.6895,139.6917)?.forecastCode)
        assertEquals("270000",area.lookup(34.6937,135.5023)?.officeCode)
        assertEquals("471000",area.lookup(26.2124,127.6792)?.officeCode)
        assertNull(area.lookup(35.6762,113.6500))
        assertNull(area.lookup(Double.NaN,138.19))
    }

    @Test fun radarWebMercatorAndTimeOrder() {
        assertEquals(RadarTilePoint(905,399,26,208),RadarGrid.tilePoint(36.65,138.2,10))
        val obs=JSONArray("""[{"basetime":"20261216225000","validtime":"20261216225000"},{"basetime":"bad","validtime":"bad"}]""")
        val pred=JSONArray("""[{"basetime":"20261216225000","validtime":"20261216231000"},{"basetime":"20261216225000","validtime":"20261216230500"},{"basetime":"20261216223500","validtime":"20261216230500"}]""")
        val seq=radarFrames(obs,pred,Instant.parse("2026-12-16T23:00:00Z").toEpochMilli())
        assertEquals(listOf("07:50","08:05","08:10"),seq.map(RadarFrame::jstLabel))
        assertEquals(listOf(false,true,true),seq.map(RadarFrame::predicted))
        assertTrue(seq.last().tileUrl(10,905,399).endsWith("/20261216231000/surf/hrpns/10/905/399.png"))
    }

    @Test fun forecastUsesJstAndAccuratePercentages() {
        val fixture="""[{"reportDatetime":"2026-12-17T05:00:00+09:00","timeSeries":[
            {"timeDefines":["2026-12-17T05:00:00+09:00","2026-12-18T00:00:00+09:00"],"areas":[
              {"area":{"code":"200010"},"weatherCodes":["202","100"],"weathers":["くもり　のち　雨","晴れ"]},
              {"area":{"code":"200020"},"weatherCodes":["400","403"],"weathers":["雪","雪のち雨"]}]},
            {"timeDefines":["2026-12-17T06:00:00+09:00","2026-12-17T12:00:00+09:00","2026-12-18T06:00:00+09:00"],"areas":[
              {"area":{"code":"200010"},"pops":["90","70","30"]},
              {"area":{"code":"200020"},"pops":["110","","50"]}]}]}]"""
        val instant=Instant.parse("2026-12-16T22:00:00Z")
        val days=forecastDays(fixture,"200010","200000",instant)
        assertEquals(listOf("2026-12-17","2026-12-18"),days.map(ForecastDay::date))
        assertEquals("くもり のち 雨",days.first().weather)
        assertEquals(listOf(90,30),days.map(ForecastDay::rainProbability))
        val other=forecastDays(fixture,"200020","200000",instant)
        assertEquals(listOf(null,50),other.map(ForecastDay::rainProbability))
        assertEquals("雪",other.first().weather)
    }

    @Test fun warningCodeAndLatestMessageExcludeCancellationsAndOtherCities() {
        val fixture="""[
          {"dataTypeCode":"VPWW58","reportDatetime":"2026-12-16T10:00:00+09:00","warning":{"class20Items":[
            {"areaCode":"2020111","kinds":[{"code":"06","status":"発表"}]}]}},
          {"dataTypeCode":"VPWW58","reportDatetime":"2026-12-17T10:00:00+09:00","warning":{"class20Items":[
            {"areaCode":"2020111","kinds":[{"code":"06","status":"解除"}]},
            {"areaCode":"2020112","kinds":[{"code":"12","status":"継続"}]}]}},
          {"dataTypeCode":"VPWW55","reportDatetime":"2026-12-17T08:00:00+09:00","warning":{"class20Items":[
            {"areaCode":"2020111","kinds":[{"code":"03","status":"継続"}]}]}}
        ]"""
        assertEquals(listOf("レベル３大雨警報"),warningLabels(fixture,"2020111"))
        assertEquals(listOf("大雪注意報"),warningLabels(fixture,"2020112"))
        assertNull(warningLabels(fixture,"0000000"))
        assertEquals(emptyList<String>(),warningLabels("[]","2020111"))
    }

    @Test fun distanceIsMonotonicAndSamePointIsZero() {
        assertEquals(0.0,distanceKm(36.65,138.2,36.65,138.2),0.0001)
        assertTrue(distanceKm(36.65,138.2,36.74,138.2) in 9.9..10.1)
        assertTrue(distanceKm(36.65,138.2,35.69,139.69)>150)
    }
}
