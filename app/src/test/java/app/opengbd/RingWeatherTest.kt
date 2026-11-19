package app.opengbd

import app.opengbd.weather.RingWeather
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RingWeatherTest {
    private val now = 1_800_000_000_000L
    private val json = """
        {"timestamp":1799999700,"location":"Toronto","currentTemp":285.65,"currentConditionCode":500,
         "currentCondition":"Light rain","currentHumidity":81,"todayMaxTemp":287.15,"todayMinTemp":279.15,
         "windSpeed":12.4,"windDirection":200,"forecasts":[]}
    """.trimIndent()

    @Test
    fun readsGadgetbridgeWeather() {
        val w = RingWeather.parse(json, now)!!
        assertEquals(13, w.tempC)
        assertEquals("Light rain", w.condition)
        assertEquals(14, w.highC)
        assertEquals(6, w.lowC)
        assertEquals(81, w.humidity)
        assertEquals(12, w.windKmh)
        assertEquals("Toronto", w.location)
        assertEquals(1_799_999_700_000L, w.observedMs)
        assertEquals(now, w.receivedMs)
    }

    @Test
    fun rejectsJunk() {
        assertNull(RingWeather.parse("not json", now))
        assertNull(RingWeather.parse("""{"location":"x"}""", now))
    }

    @Test
    fun describesForThePopup() {
        val w = RingWeather.parse(json, now - 10 * 60_000)!!
        val (top, second, message) = RingWeather.describe(w, now)
        assertEquals("13°C Light rain", top)
        assertEquals("H 14° L 6°", second)
        assertTrue(message, message.contains("High 14°C, low 6°C.") && message.endsWith("Updated 10 min ago."))
        assertTrue(top.length <= 16 && second.length <= 16)
    }

    @Test
    fun saysWhenThereIsNoWeather() = assertEquals("No weather yet", RingWeather.describe(null, now).first)
}
