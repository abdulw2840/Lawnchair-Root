package app.lawnchair.smartspace.provider

import android.content.Context
import android.graphics.drawable.Icon
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.smartspace.model.SmartspaceAction
import app.lawnchair.smartspace.model.SmartspaceScores
import app.lawnchair.smartspace.model.SmartspaceTarget
import app.lawnchair.ui.preferences.PreferenceActivity
import app.lawnchair.ui.preferences.navigation.Smartspace
import com.android.launcher3.R
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import org.json.JSONObject

class WeatherProvider(context: Context) :
    SmartspaceDataSource(
        context,
        R.string.smartspace_weather,
        { smartspaceWeather },
    ) {

    private val prefs2 = PreferenceManager2.getInstance(context)
    private val refreshTrigger = MutableStateFlow(0)
    private var lastFetchedTrigger = 0

    fun refreshNow() {
        refreshTrigger.value++
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override val internalTargets: Flow<List<SmartspaceTarget>> = combine(
        prefs2.smartspaceWeatherCity.get().distinctUntilChanged(),
        prefs2.smartspaceWeatherRefreshInterval.get().distinctUntilChanged(),
        refreshTrigger,
    ) { city, intervalMinutes, trigger -> Triple(city.trim(), intervalMinutes, trigger) }
        .flatMapLatest { (city, intervalMinutes, trigger) ->
            flow {
                if (city.isEmpty()) {
                    val localHour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
                    val localIsDay = localHour in 6..17
                    emit(listOf(buildTarget(context.getString(R.string.smartspace_weather_tap_to_set), 0, localIsDay)))
                    return@flow
                }

                // Emit cached weather immediately while refreshing
                val cachedTemp = prefs2.smartspaceWeatherTemp.firstCached()
                val cachedDesc = prefs2.smartspaceWeatherDesc.firstCached()
                val cachedCode = prefs2.smartspaceWeatherCode.firstCached()
                val cachedIsDay = prefs2.smartspaceWeatherIsDay.firstCached()
                if (cachedTemp.isNotEmpty() && cachedDesc.isNotEmpty()) {
                    emit(listOf(buildTarget("$cachedTemp • $cachedDesc", cachedCode, cachedIsDay)))
                }

                if (intervalMinutes <= 0 && trigger == lastFetchedTrigger && cachedTemp.isNotEmpty()) {
                    return@flow
                }

                while (true) {
                    lastFetchedTrigger = trigger
                    val result = fetchWeather(city)
                    if (result != null) {
                        prefs2.smartspaceWeatherTemp.set(result.tempText)
                        prefs2.smartspaceWeatherDesc.set(result.descText)
                        prefs2.smartspaceWeatherCode.set(result.code)
                        prefs2.smartspaceWeatherIsDay.set(result.isDay)
                        emit(listOf(buildTarget("${result.tempText} • ${result.descText}", result.code, result.isDay)))
                    } else if (cachedTemp.isEmpty()) {
                        emit(listOf(buildTarget(city, 0, cachedIsDay)))
                    }
                    val currentIntervalMinutes = prefs2.smartspaceWeatherRefreshInterval.firstCached()
                    if (currentIntervalMinutes <= 0) {
                        break
                    }
                    delay(currentIntervalMinutes * 60_000L)
                }
            }
        }

    private fun buildTarget(subtitle: String, wmoCode: Int, isDay: Boolean): SmartspaceTarget {
        val iconRes = wmoToIconRes(wmoCode, isDay)
        val city = prefs2.smartspaceWeatherCity.firstCached().trim()
        val action = if (city.isEmpty()) {
            SmartspaceAction(
                id = "omarchyWeatherAction",
                title = "",
                subtitle = subtitle,
                icon = Icon.createWithResource(context, iconRes),
                intent = PreferenceActivity.createIntent(context, Smartspace),
            )
        } else {
            SmartspaceAction(
                id = "omarchyWeatherAction",
                title = "",
                subtitle = subtitle,
                icon = Icon.createWithResource(context, iconRes),
                onClick = Runnable {
                    refreshNow()
                    Handler(Looper.getMainLooper()).post {
                        Toast.makeText(
                            context,
                            R.string.smartspace_weather_refreshing,
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                },
            )
        }
        return SmartspaceTarget(
            id = "omarchyWeather",
            baseAction = action,
            score = SmartspaceScores.SCORE_WEATHER,
            featureType = SmartspaceTarget.FeatureType.FEATURE_WEATHER,
        )
    }

    private data class WeatherResult(
        val tempText: String,
        val descText: String,
        val code: Int,
        val isDay: Boolean,
    )

    private suspend fun fetchWeather(city: String): WeatherResult? = withContext(Dispatchers.IO) {
        runCatching {
            val encoded = URLEncoder.encode(city, "UTF-8")
            val geoJson = httpGet(
                "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=1&language=en&format=json",
            )
            val results = JSONObject(geoJson).optJSONArray("results") ?: return@withContext null
            if (results.length() == 0) return@withContext null

            val first = results.getJSONObject(0)
            val lat = first.getDouble("latitude")
            val lon = first.getDouble("longitude")
            val resolvedName = first.optString("name", city)

            val weatherJson = httpGet(
                "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,weather_code,is_day&timezone=auto",
            )
            val current = JSONObject(weatherJson).getJSONObject("current")
            val temp = current.getDouble("temperature_2m").roundToInt()
            val code = current.optInt("weather_code", 0)
            val isDay = current.optInt("is_day", 1) == 1

            WeatherResult(
                tempText = "$temp°C",
                descText = "$resolvedName • ${wmoToLabel(code)}",
                code = code,
                isDay = isDay,
            )
        }.getOrNull()
    }

    private fun httpGet(urlStr: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            requestMethod = "GET"
        }
        return try {
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun wmoToLabel(code: Int): String = when (code) {
        0 -> "Clear"
        1, 2 -> "Partly Cloudy"
        3 -> "Overcast"
        45, 48 -> "Fog"
        51, 53, 55, 56, 57 -> "Drizzle"
        61, 63, 65, 66, 67 -> "Rain"
        71, 73, 75, 77 -> "Snow"
        80, 81, 82 -> "Showers"
        85, 86 -> "Snow Showers"
        95, 96, 99 -> "Thunderstorm"
        else -> "Fair"
    }

    private fun wmoToIconRes(code: Int, isDay: Boolean): Int = when (code) {
        0 -> if (isDay) R.drawable.ic_weather_sun else R.drawable.ic_weather_moon
        1, 2 -> if (isDay) R.drawable.ic_weather_partly_cloudy else R.drawable.ic_weather_partly_cloudy_night
        3, 45, 48 -> R.drawable.ic_weather_cloud
        51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 -> R.drawable.ic_weather_rain
        71, 73, 75, 77, 85, 86 -> R.drawable.ic_ac_unit
        95, 96, 99 -> R.drawable.ic_weather_storm
        else -> if (isDay) R.drawable.ic_weather_sun else R.drawable.ic_weather_moon
    }

}
