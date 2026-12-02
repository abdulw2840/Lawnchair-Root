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
import app.lawnchair.widgets.WeatherFormatter
import com.android.launcher3.R
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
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

    @Volatile
    private var skipNextFetch = false

    fun refreshNow() {
        refreshTrigger.value++
    }

    internal fun notifyCacheUpdated() {
        skipNextFetch = true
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
                    if (skipNextFetch) {
                        skipNextFetch = false
                    } else {
                        val result = fetchWeather(city)
                        if (result != null) {
                            persistWeatherResult(prefs2, result)
                            emit(listOf(buildTarget("${result.tempText} • ${result.descText}", result.code, result.isDay)))
                        } else if (cachedTemp.isEmpty()) {
                            emit(listOf(buildTarget(city, 0, cachedIsDay)))
                        }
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
                    triggerImmediateRefresh(context)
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
        val conditionLabel: String,
        val resolvedCity: String,
        val highTemp: String,
        val lowTemp: String,
        val feelsLike: String,
        val humidity: String,
        val forecastEncoded: String,
    )

    companion object {
        private val refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val refreshingFlag = AtomicBoolean(false)
        private val _isRefreshing = MutableStateFlow(false)
        val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

        /**
         * Triggers an immediate weather refresh for widgets even when At a Glance / Smartspace
         * collectors are inactive.
         */
        @JvmStatic
        @JvmOverloads
        fun triggerImmediateRefresh(
            context: Context,
            showToastFeedback: Boolean = false,
            onFinished: ((Boolean) -> Unit)? = null,
        ) {
            val appCtx = context.applicationContext
            val prefs2 = PreferenceManager2.getInstance(appCtx)
            val city = prefs2.smartspaceWeatherCity.firstCached().trim()
            if (city.isEmpty()) {
                onFinished?.invoke(false)
                return
            }

            if (!refreshingFlag.compareAndSet(false, true)) {
                onFinished?.invoke(false)
                return
            }
            _isRefreshing.value = true

            refreshScope.launch {
                val success = try {
                    val result = fetchWeather(city)
                    if (result != null) {
                        persistWeatherResult(prefs2, result)
                        true
                    } else {
                        false
                    }
                } catch (_: Throwable) {
                    false
                } finally {
                    _isRefreshing.value = false
                    refreshingFlag.set(false)
                }

                Handler(Looper.getMainLooper()).post {
                    if (success) {
                        SmartspaceProvider.INSTANCE.get(appCtx).dataSources
                            .filterIsInstance<WeatherProvider>()
                            .firstOrNull()
                            ?.notifyCacheUpdated()
                    }
                    if (showToastFeedback) {
                        val msgRes = if (success) {
                            R.string.weather_widget_updated
                        } else {
                            R.string.weather_widget_refresh_failed
                        }
                        Toast.makeText(appCtx, msgRes, Toast.LENGTH_SHORT).show()
                    }
                    onFinished?.invoke(success)
                }
            }
        }

        private suspend fun persistWeatherResult(prefs2: PreferenceManager2, result: WeatherResult) {
            prefs2.updateWeatherCache(
                tempText = result.tempText,
                descText = result.descText,
                code = result.code,
                isDay = result.isDay,
                conditionLabel = result.conditionLabel,
                resolvedCity = result.resolvedCity,
                highTemp = result.highTemp,
                lowTemp = result.lowTemp,
                feelsLike = result.feelsLike,
                humidity = result.humidity,
                forecastEncoded = result.forecastEncoded,
            )
        }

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
                val resolvedName = first.optString("name", city).ifBlank { city }

                val weatherJson = httpGet(
                    "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,is_day&daily=weather_code,temperature_2m_max,temperature_2m_min&forecast_days=4&timezone=auto",
                )
                val root = JSONObject(weatherJson)
                val current = root.getJSONObject("current")
                val temp = current.getDouble("temperature_2m").roundToInt()
                val code = current.optInt("weather_code", 0)
                val isDay = current.optInt("is_day", 1) == 1
                val feelsLikeVal = current.optDouble("apparent_temperature", temp.toDouble()).roundToInt()
                val humidityVal = current.optInt("relative_humidity_2m", -1)
                val condition = WeatherFormatter.wmoToConditionLabel(code, isDay)

                val daily = root.optJSONObject("daily")
                val forecastList = ArrayList<WeatherFormatter.ForecastDay>(4)
                var todayHigh = ""
                var todayLow = ""
                if (daily != null) {
                    val times = daily.optJSONArray("time")
                    val codes = daily.optJSONArray("weather_code")
                    val maxTemps = daily.optJSONArray("temperature_2m_max")
                    val minTemps = daily.optJSONArray("temperature_2m_min")
                    val count = times?.length() ?: 0
                    for (i in 0 until count.coerceAtMost(4)) {
                        val maxStr = "${maxTemps?.optDouble(i)?.roundToInt() ?: temp}°"
                        val minStr = "${minTemps?.optDouble(i)?.roundToInt() ?: temp}°"
                        if (i == 0) {
                            todayHigh = maxStr
                            todayLow = minStr
                        }
                        val label = WeatherFormatter.formatDayLabel(times?.optString(i).orEmpty(), i)
                        val dayCode = codes?.optInt(i, code) ?: code
                        forecastList.add(
                            WeatherFormatter.ForecastDay(
                                dayLabel = label,
                                wmoCode = dayCode,
                                highTemp = maxStr,
                                lowTemp = minStr,
                            ),
                        )
                    }
                }

                WeatherResult(
                    tempText = "$temp°C",
                    descText = "$resolvedName • $condition",
                    code = code,
                    isDay = isDay,
                    conditionLabel = condition,
                    resolvedCity = resolvedName,
                    highTemp = todayHigh,
                    lowTemp = todayLow,
                    feelsLike = "$feelsLikeVal°",
                    humidity = if (humidityVal >= 0) "$humidityVal%" else "",
                    forecastEncoded = WeatherFormatter.encodeForecast(forecastList),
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
}
