package app.lawnchair.widgets

import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Pure JVM-testable weather condition labels and compact multi-day forecast serialization.
 */
object WeatherFormatter {

    data class ForecastDay(
        val dayLabel: String,
        val wmoCode: Int,
        val highTemp: String,
        val lowTemp: String,
    )

    @JvmStatic
    fun wmoToConditionLabel(code: Int, isDay: Boolean): String = when (code) {
        0 -> if (isDay) "Sunny" else "Clear"
        1 -> if (isDay) "Mostly Sunny" else "Mostly Clear"
        2 -> "Partly Cloudy"
        3 -> "Overcast"
        45, 48 -> "Foggy"
        51 -> "Light Drizzle"
        53, 55, 56, 57 -> "Drizzle"
        61 -> "Light Rain"
        63 -> "Rain"
        65, 66, 67 -> "Heavy Rain"
        71 -> "Light Snow"
        73, 75, 77 -> "Snow"
        80, 81, 82 -> "Showers"
        85, 86 -> "Snow Showers"
        95 -> "Thunderstorm"
        96, 99 -> "Severe Storm"
        else -> if (isDay) "Clear" else "Clear Night"
    }

    @JvmStatic
    fun formatDayLabel(isoDate: String, index: Int): String {
        if (index == 0) return "Today"
        return runCatching {
            val parser = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            val date = parser.parse(isoDate) ?: return@runCatching isoDate
            SimpleDateFormat("EEE", Locale.getDefault()).format(date)
        }.getOrDefault(isoDate.takeLast(2))
    }

    @JvmStatic
    fun encodeForecast(days: List<ForecastDay>): String {
        return days.joinToString(separator = ";") { day ->
            val safeLabel = day.dayLabel.replace("|", " ").replace(";", " ")
            "$safeLabel|${day.wmoCode}|${day.highTemp}|${day.lowTemp}"
        }
    }

    @JvmStatic
    fun decodeForecast(raw: String): List<ForecastDay> {
        if (raw.isBlank()) return emptyList()
        return raw.split(";").mapNotNull { entry ->
            val parts = entry.split("|")
            if (parts.size < 4) return@mapNotNull null
            val code = parts[1].toIntOrNull() ?: 0
            ForecastDay(
                dayLabel = parts[0],
                wmoCode = code,
                highTemp = parts[2],
                lowTemp = parts[3],
            )
        }
    }
}
