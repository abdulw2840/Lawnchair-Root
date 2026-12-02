package app.lawnchair.widgets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherFormatterTest {

    @Test
    fun conditionLabelsDistinguishSunnyClearAndOvercast() {
        assertEquals("Sunny", WeatherFormatter.wmoToConditionLabel(0, isDay = true))
        assertEquals("Clear", WeatherFormatter.wmoToConditionLabel(0, isDay = false))
        assertEquals("Mostly Sunny", WeatherFormatter.wmoToConditionLabel(1, isDay = true))
        assertEquals("Mostly Clear", WeatherFormatter.wmoToConditionLabel(1, isDay = false))
        assertEquals("Partly Cloudy", WeatherFormatter.wmoToConditionLabel(2, isDay = true))
        assertEquals("Overcast", WeatherFormatter.wmoToConditionLabel(3, isDay = true))
        assertEquals("Thunderstorm", WeatherFormatter.wmoToConditionLabel(95, isDay = false))
    }

    @Test
    fun forecastEncodeDecodeRoundTripsCleanly() {
        val input = listOf(
            WeatherFormatter.ForecastDay("Today", 0, "31°", "22°"),
            WeatherFormatter.ForecastDay("Thu", 3, "27°", "19°"),
            WeatherFormatter.ForecastDay("Fri", 61, "24°", "18°"),
        )
        val encoded = WeatherFormatter.encodeForecast(input)
        val decoded = WeatherFormatter.decodeForecast(encoded)
        assertEquals(input, decoded)
        assertTrue(WeatherFormatter.decodeForecast("").isEmpty())
    }
}
