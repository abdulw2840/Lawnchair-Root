package app.lawnchair.widgets

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import androidx.core.graphics.ColorUtils
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import app.lawnchair.smartspace.provider.WeatherProvider
import app.lawnchair.ui.preferences.PreferenceActivity
import app.lawnchair.ui.preferences.navigation.Smartspace
import com.android.launcher3.R
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Interactive 2x2+ square Weather card widget with atmospheric / Material You / Monochrome
 * styling, resolved city header, current condition & metrics, 3-to-4-day forecast strip,
 * and tap-to-refresh support.
 */
class WeatherSquareView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var themeStyle: WidgetThemeStyle = WidgetThemeStyle.COLOR
    private var coroutineScope: CoroutineScope? = null

    private val prefs2 = PreferenceManager2.getInstance(context)
    private var state = readInitialState()
    private var isRefreshing = false

    private var iconAnimProgress = 1f
    private var pressScale = 1f
    private var refreshAngle = 0f
    private var iconAnimator: ValueAnimator? = null
    private var scaleAnimator: ValueAnimator? = null
    private var refreshSpinner: ValueAnimator? = null

    private val cardRect = RectF()
    private val headerCityRect = RectF()
    private val refreshBtnRect = RectF()
    private val forecastCardRect = RectF()
    private val arcRect = RectF()
    private val pinPath = Path()
    private val shapePath = Path()

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val iconFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val iconStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val cityPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        textAlign = Paint.Align.LEFT
    }
    private val tempPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        textAlign = Paint.Align.LEFT
    }
    private val condPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textAlign = Paint.Align.LEFT
    }
    private val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        textAlign = Paint.Align.LEFT
    }
    private val forecastDayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
    }
    private val forecastTempPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val forecastLowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
    }

    private var lastTouchX = -1f
    private var lastTouchY = -1f

    init {
        isClickable = true
        isFocusable = true
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            triggerTapFeedback()
            val tappedCity = headerCityRect.contains(lastTouchX, lastTouchY)
            if (!state.hasCity || (tappedCity && !refreshBtnRect.contains(lastTouchX, lastTouchY))) {
                openWeatherSettings()
            } else {
                WeatherProvider.triggerImmediateRefresh(context, showToastFeedback = true)
            }
        }
        setOnLongClickListener {
            openWeatherSettings()
            true
        }
        updateAccessibility()
    }

    fun setThemeStyle(style: WidgetThemeStyle) {
        if (themeStyle != style) {
            themeStyle = style
            invalidate()
        }
    }

    private fun openWeatherSettings() {
        val intent = PreferenceActivity.createIntent(context, Smartspace).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_UP) {
            lastTouchX = event.x
            lastTouchY = event.y
        }
        return super.onTouchEvent(event)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        coroutineScope?.cancel()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        coroutineScope = scope

        scope.launch {
            val currentFlow = combine(
                prefs2.smartspaceWeatherTemp.get(),
                prefs2.smartspaceWeatherCode.get(),
                prefs2.smartspaceWeatherIsDay.get(),
                prefs2.smartspaceWeatherCondition.get(),
                prefs2.smartspaceWeatherResolvedCity.get(),
            ) { temp, code, day, condition, resolvedCity ->
                CurrentWeatherFields(temp, code, day, condition, resolvedCity)
            }
            val metaFlow = combine(
                prefs2.smartspaceWeatherHighTemp.get(),
                prefs2.smartspaceWeatherLowTemp.get(),
                prefs2.smartspaceWeatherFeelsLike.get(),
                prefs2.smartspaceWeatherHumidity.get(),
                prefs2.smartspaceWeatherForecast.get(),
            ) { high, low, feelsLike, humidity, forecastRaw ->
                MetaWeatherFields(high, low, feelsLike, humidity, forecastRaw)
            }
            combine(
                prefs2.smartspaceWeatherCity.get(),
                currentFlow,
                metaFlow,
            ) { cityRaw, cur, meta ->
                val city = cityRaw.trim()
                buildUiState(
                    city = city,
                    temp = cur.temp,
                    code = cur.code,
                    day = cur.day,
                    condition = cur.condition,
                    resolvedCity = cur.resolvedCity.ifBlank { city },
                    high = meta.high,
                    low = meta.low,
                    feelsLike = meta.feelsLike,
                    humidity = meta.humidity,
                    forecastRaw = meta.forecastRaw,
                )
            }.collect { next ->
                val changed = next != state
                state = next
                updateAccessibility()
                if (changed) {
                    triggerIconAnimation()
                } else {
                    invalidate()
                }
            }
        }

        scope.launch {
            WeatherProvider.isRefreshing.collect { refreshing ->
                if (isRefreshing != refreshing) {
                    isRefreshing = refreshing
                    updateRefreshSpinner(refreshing)
                    invalidate()
                }
            }
        }
    }

    override fun onDetachedFromWindow() {
        iconAnimator?.cancel()
        scaleAnimator?.cancel()
        refreshSpinner?.cancel()
        coroutineScope?.cancel()
        coroutineScope = null
        super.onDetachedFromWindow()
    }

    private fun readInitialState(): WeatherSquareState {
        return buildUiState(
            city = prefs2.smartspaceWeatherCity.firstCached().trim(),
            temp = prefs2.smartspaceWeatherTemp.firstCached(),
            code = prefs2.smartspaceWeatherCode.firstCached(),
            day = prefs2.smartspaceWeatherIsDay.firstCached(),
            condition = prefs2.smartspaceWeatherCondition.firstCached(),
            resolvedCity = prefs2.smartspaceWeatherResolvedCity.firstCached(),
            high = prefs2.smartspaceWeatherHighTemp.firstCached(),
            low = prefs2.smartspaceWeatherLowTemp.firstCached(),
            feelsLike = prefs2.smartspaceWeatherFeelsLike.firstCached(),
            humidity = prefs2.smartspaceWeatherHumidity.firstCached(),
            forecastRaw = prefs2.smartspaceWeatherForecast.firstCached(),
        )
    }

    private fun buildUiState(
        city: String,
        temp: String,
        code: Int,
        day: Boolean,
        condition: String,
        resolvedCity: String,
        high: String,
        low: String,
        feelsLike: String,
        humidity: String,
        forecastRaw: String,
    ): WeatherSquareState {
        val hasCity = city.isNotEmpty()
        val displayCity = if (hasCity) {
            resolvedCity.ifBlank { city }
        } else {
            context.getString(R.string.weather_widget_tap_to_set_city)
        }
        val condLabel = if (!hasCity) {
            context.getString(R.string.smartspace_weather_tap_to_set)
        } else {
            condition.ifBlank { WeatherFormatter.wmoToConditionLabel(code, day) }
        }
        val parsedForecast = WeatherFormatter.decodeForecast(forecastRaw)
        return WeatherSquareState(
            hasCity = hasCity,
            cityLabel = displayCity,
            tempText = if (hasCity) temp.ifEmpty { "--°" } else "--°",
            conditionLabel = condLabel,
            wmoCode = code,
            isDay = day,
            highTemp = high,
            lowTemp = low,
            feelsLike = feelsLike,
            humidity = humidity,
            forecast = parsedForecast,
        )
    }

    private fun updateRefreshSpinner(active: Boolean) {
        if (active) {
            if (refreshSpinner?.isRunning == true) return
            refreshSpinner = ValueAnimator.ofFloat(0f, 360f).apply {
                duration = 850L
                repeatCount = ValueAnimator.INFINITE
                addUpdateListener { anim ->
                    refreshAngle = anim.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else {
            refreshSpinner?.cancel()
            refreshSpinner = null
            refreshAngle = 0f
        }
    }

    private fun triggerTapFeedback() {
        triggerIconAnimation()
        scaleAnimator?.cancel()
        scaleAnimator = ValueAnimator.ofFloat(0.965f, 1f).apply {
            duration = 280L
            interpolator = OvershootInterpolator(1.5f)
            addUpdateListener { anim ->
                pressScale = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun triggerIconAnimation() {
        iconAnimator?.cancel()
        iconAnimProgress = 0f
        iconAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 640L
            interpolator = DecelerateInterpolator(1.5f)
            addUpdateListener { anim ->
                iconAnimProgress = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val density = resources.displayMetrics.density
        val pad = 4f * density
        cardRect.set(pad, pad, w - pad, h - pad)
        val cw = cardRect.width()
        val ch = cardRect.height()
        if (cw <= 0f || ch <= 0f) return

        val isDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val palette = if (themeStyle == WidgetThemeStyle.MATERIAL_YOU) {
            WidgetMaterialYouPalette.resolve(context)
        } else {
            null
        }
        val forceLightOnDarkBg = themeStyle == WidgetThemeStyle.COLOR

        canvas.save()
        canvas.scale(pressScale, pressScale, cardRect.centerX(), cardRect.centerY())

        val cornerRadius = min(cw, ch) * 0.16f
        val (bgTop, bgBottom, orbColor) = resolveBackgroundColors(isDark, palette)

        bgPaint.shader = LinearGradient(
            cardRect.left,
            cardRect.top,
            cardRect.right,
            cardRect.bottom,
            bgTop,
            bgBottom,
            Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(cardRect, cornerRadius, cornerRadius, bgPaint)
        bgPaint.shader = null

        // Subtle atmospheric / Monet ambient highlight behind hero weather glyph
        val orbCx = cardRect.right - cw * 0.22f
        val orbCy = cardRect.top + ch * 0.34f
        val orbR = min(cw, ch) * 0.42f
        glowPaint.shader = RadialGradient(
            orbCx,
            orbCy,
            orbR,
            intArrayOf(
                ColorUtils.setAlphaComponent(orbColor, if (themeStyle == WidgetThemeStyle.MATERIAL_YOU) 80 else 95),
                Color.TRANSPARENT,
            ),
            null,
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(orbCx, orbCy, orbR, glowPaint)
        glowPaint.shader = null

        strokePaint.strokeWidth = 1f * density
        strokePaint.color = when {
            palette != null -> ColorUtils.setAlphaComponent(palette.outline, if (isDark) 96 else 110)
            themeStyle == WidgetThemeStyle.COLOR -> Color.argb(56, 255, 255, 255)
            isDark -> Color.argb(46, 255, 255, 255)
            else -> Color.argb(30, 0, 0, 0)
        }
        canvas.drawRoundRect(cardRect, cornerRadius, cornerRadius, strokePaint)

        val primaryTextColor = when {
            forceLightOnDarkBg -> Color.WHITE
            palette != null -> palette.onSurface
            isDark -> Color.rgb(242, 244, 248)
            else -> Color.rgb(22, 24, 28)
        }
        val secondaryTextColor = when {
            forceLightOnDarkBg -> Color.argb(215, 232, 238, 248)
            palette != null -> palette.onSurfaceVariant
            isDark -> Color.rgb(174, 180, 192)
            else -> Color.rgb(92, 99, 112)
        }
        val innerPad = (min(cw, ch) * 0.09f).coerceIn(10f * density, 16f * density)

        // 1. Header: location pin + city (left), refresh button pill (right)
        val headerTop = cardRect.top + innerPad
        val headerH = 22f * density
        val headerCy = headerTop + headerH / 2f
        val pinCx = cardRect.left + innerPad + 5f * density
        drawLocationPin(canvas, pinCx, headerCy, 5.2f * density, secondaryTextColor)

        val refreshSize = 24f * density
        refreshBtnRect.set(
            cardRect.right - innerPad - refreshSize,
            headerCy - refreshSize / 2f,
            cardRect.right - innerPad,
            headerCy + refreshSize / 2f,
        )
        val refreshBg = when {
            forceLightOnDarkBg -> Color.argb(42, 255, 255, 255)
            palette != null -> palette.primaryContainer
            isDark -> Color.argb(42, 255, 255, 255)
            else -> Color.argb(26, 0, 0, 0)
        }
        pillPaint.color = refreshBg
        canvas.drawCircle(refreshBtnRect.centerX(), refreshBtnRect.centerY(), refreshSize / 2f, pillPaint)
        drawRefreshGlyph(
            canvas = canvas,
            cx = refreshBtnRect.centerX(),
            cy = refreshBtnRect.centerY(),
            r = refreshSize * 0.27f,
            color = palette?.onPrimaryContainer ?: primaryTextColor,
            angleDeg = refreshAngle,
            density = density,
        )

        val cityStart = pinCx + 9f * density
        val cityMaxW = (refreshBtnRect.left - 8f * density - cityStart).coerceAtLeast(30f * density)
        cityPaint.textSize = (ch * 0.088f).coerceIn(11f * density, 15f * density)
        cityPaint.color = primaryTextColor
        val fittedCity = fitText(state.cityLabel, cityPaint, cityMaxW)
        val cityFm = cityPaint.fontMetrics
        canvas.drawText(fittedCity, cityStart, headerCy - (cityFm.ascent + cityFm.descent) / 2f, cityPaint)
        headerCityRect.set(
            cardRect.left + innerPad,
            headerTop - 4f * density,
            refreshBtnRect.left - 4f * density,
            headerTop + headerH + 6f * density,
        )

        // 2. Bottom forecast tray (allocate ~32% of height cleanly)
        val forecastH = (ch * 0.30f).coerceIn(42f * density, 68f * density)
        forecastCardRect.set(
            cardRect.left + innerPad,
            cardRect.bottom - innerPad - forecastH,
            cardRect.right - innerPad,
            cardRect.bottom - innerPad,
        )
        pillPaint.color = when {
            forceLightOnDarkBg -> Color.argb(38, 12, 18, 32)
            palette != null -> ColorUtils.setAlphaComponent(palette.surfaceVariant, 220)
            isDark -> Color.rgb(34, 36, 42)
            else -> Color.rgb(232, 235, 240)
        }
        canvas.drawRoundRect(
            forecastCardRect,
            forecastH * 0.28f,
            forecastH * 0.28f,
            pillPaint,
        )

        // 3. Hero current temperature + condition + weather glyph
        val heroTop = headerTop + headerH + 4f * density
        val heroBottom = forecastCardRect.top - 6f * density
        val heroH = (heroBottom - heroTop).coerceAtLeast(36f * density)
        val heroCy = (heroTop + heroBottom) / 2f

        val heroIconSize = min(cw * 0.30f, heroH * 0.78f).coerceIn(28f * density, 54f * density)
        val heroIconCx = cardRect.right - innerPad - heroIconSize * 0.54f
        WeatherCanvasRenderer.drawWeatherGlyph(
            canvas = canvas,
            cx = heroIconCx,
            cy = heroCy,
            r = heroIconSize * 0.52f,
            wmoCode = state.wmoCode,
            isDay = state.isDay,
            themeStyle = themeStyle,
            isDark = isDark,
            palette = palette,
            animT = iconAnimProgress,
            density = density,
            iconFillPaint = iconFillPaint,
            iconStrokePaint = iconStrokePaint,
            arcRect = arcRect,
            shapePath = shapePath,
            forceLightOnDarkBg = forceLightOnDarkBg,
        )

        val heroTextMaxW = (heroIconCx - heroIconSize * 0.58f - (cardRect.left + innerPad)).coerceAtLeast(40f * density)
        val cleanTemp = state.tempText.removeSuffix("C")
        tempPaint.textSize = (heroH * 0.44f).coerceIn(22f * density, 38f * density)
        tempPaint.color = primaryTextColor
        condPaint.textSize = (heroH * 0.20f).coerceIn(11f * density, 15f * density)
        condPaint.color = primaryTextColor
        metaPaint.textSize = (heroH * 0.17f).coerceIn(10f * density, 12.5f * density)
        metaPaint.color = secondaryTextColor

        val metaString = buildMetaSummary()
        val tempFm = tempPaint.fontMetrics
        val condFm = condPaint.fontMetrics
        val metaFm = metaPaint.fontMetrics
        val tempLineH = tempFm.descent - tempFm.ascent
        val condLineH = condFm.descent - condFm.ascent
        val metaLineH = if (metaString.isNotEmpty()) metaFm.descent - metaFm.ascent else 0f
        val blockH = tempLineH + condLineH + metaLineH
        val blockTop = (heroCy - blockH / 2f).coerceAtLeast(heroTop)

        canvas.drawText(cleanTemp, cardRect.left + innerPad, blockTop - tempFm.ascent, tempPaint)
        val fittedCond = fitText(
            if (isRefreshing) context.getString(R.string.weather_widget_updating) else state.conditionLabel,
            condPaint,
            heroTextMaxW,
        )
        canvas.drawText(
            fittedCond,
            cardRect.left + innerPad,
            blockTop + tempLineH - condFm.ascent,
            condPaint,
        )
        if (metaString.isNotEmpty()) {
            val fittedMeta = fitText(metaString, metaPaint, heroTextMaxW)
            canvas.drawText(
                fittedMeta,
                cardRect.left + innerPad,
                blockTop + tempLineH + condLineH - metaFm.ascent,
                metaPaint,
            )
        }

        // 4. Populate forecast columns cleanly inside forecastCardRect
        drawForecastStrip(
            canvas = canvas,
            rect = forecastCardRect,
            isDark = isDark,
            palette = palette,
            primaryText = primaryTextColor,
            secondaryText = secondaryTextColor,
            forceLightOnDarkBg = forceLightOnDarkBg,
            density = density,
        )

        canvas.restore()
    }

    private fun buildMetaSummary(): String {
        if (!state.hasCity) return ""
        val parts = ArrayList<String>(2)
        if (state.highTemp.isNotEmpty() && state.lowTemp.isNotEmpty()) {
            parts.add("H:${state.highTemp} L:${state.lowTemp}")
        }
        if (state.humidity.isNotEmpty()) {
            parts.add(state.humidity)
        } else if (state.feelsLike.isNotEmpty()) {
            parts.add("Feels ${state.feelsLike}")
        }
        return parts.joinToString(" • ")
    }

    private fun drawForecastStrip(
        canvas: Canvas,
        rect: RectF,
        isDark: Boolean,
        palette: WidgetMaterialYouPalette?,
        primaryText: Int,
        secondaryText: Int,
        forceLightOnDarkBg: Boolean,
        density: Float,
    ) {
        val days = if (state.forecast.isNotEmpty()) {
            state.forecast
        } else {
            listOf(
                WeatherFormatter.ForecastDay("Today", state.wmoCode, state.highTemp.ifEmpty { "--°" }, state.lowTemp.ifEmpty { "--°" }),
                WeatherFormatter.ForecastDay("--", 0, "--°", "--°"),
                WeatherFormatter.ForecastDay("--", 2, "--°", "--°"),
            )
        }
        val maxCols = if (rect.width() >= 195f * density) 4 else 3
        val cols = min(days.size, maxCols)
        val colW = rect.width() / cols

        forecastDayPaint.textSize = (rect.height() * 0.21f).coerceIn(9f * density, 11.5f * density)
        forecastDayPaint.color = secondaryText
        forecastTempPaint.textSize = (rect.height() * 0.23f).coerceIn(9.5f * density, 12.5f * density)
        forecastTempPaint.color = primaryText
        forecastLowPaint.textSize = (rect.height() * 0.19f).coerceIn(8.5f * density, 11f * density)
        forecastLowPaint.color = secondaryText

        val dayFm = forecastDayPaint.fontMetrics
        val tempFm = forecastTempPaint.fontMetrics

        for (i in 0 until cols) {
            val day = days[i]
            val cx = rect.left + colW * (i + 0.5f)
            val topY = rect.top + 4f * density
            canvas.drawText(day.dayLabel, cx, topY - dayFm.ascent, forecastDayPaint)

            val iconCy = rect.centerY() + 1f * density
            val iconR = (rect.height() * 0.145f).coerceIn(5.5f * density, 8.5f * density)
            WeatherCanvasRenderer.drawWeatherGlyph(
                canvas = canvas,
                cx = cx,
                cy = iconCy,
                r = iconR,
                wmoCode = day.wmoCode,
                isDay = true,
                themeStyle = themeStyle,
                isDark = isDark,
                palette = palette,
                animT = 1f,
                density = density,
                iconFillPaint = iconFillPaint,
                iconStrokePaint = iconStrokePaint,
                arcRect = arcRect,
                shapePath = shapePath,
                forceLightOnDarkBg = forceLightOnDarkBg,
            )

            val tempLine = "${day.highTemp}/${day.lowTemp}"
            val tempBaseY = rect.bottom - 4f * density - tempFm.descent
            canvas.drawText(tempLine, cx, tempBaseY, forecastTempPaint)
        }
    }

    private fun resolveBackgroundColors(
        isDark: Boolean,
        palette: WidgetMaterialYouPalette?,
    ): Triple<Int, Int, Int> {
        if (palette != null) {
            val top = ColorUtils.blendARGB(palette.surface, palette.primaryContainer, if (isDark) 0.38f else 0.45f)
            val bottom = palette.surface
            val orb = palette.primary
            return Triple(top, bottom, orb)
        }
        if (themeStyle == WidgetThemeStyle.MONOCHROME) {
            return if (isDark) {
                Triple(Color.rgb(28, 30, 36), Color.rgb(20, 21, 25), Color.rgb(180, 188, 204))
            } else {
                Triple(Color.rgb(246, 247, 249), Color.rgb(235, 237, 242), Color.rgb(120, 130, 148))
            }
        }
        // Atmospheric gradient tailored to current sky condition & day/night
        return when (state.wmoCode) {
            0, 1 -> if (state.isDay) {
                Triple(Color.rgb(24, 96, 198), Color.rgb(45, 134, 224), Color.rgb(255, 210, 92))
            } else {
                Triple(Color.rgb(16, 25, 58), Color.rgb(30, 44, 92), Color.rgb(138, 180, 255))
            }

            2, 3, 45, 48 -> if (state.isDay) {
                Triple(Color.rgb(68, 92, 126), Color.rgb(92, 118, 152), Color.rgb(222, 232, 246))
            } else {
                Triple(Color.rgb(26, 34, 52), Color.rgb(42, 54, 78), Color.rgb(152, 174, 210))
            }

            95, 96, 99 -> Triple(Color.rgb(32, 34, 62), Color.rgb(52, 46, 86), Color.rgb(255, 213, 92))

            else -> Triple(Color.rgb(24, 56, 108), Color.rgb(38, 80, 140), Color.rgb(112, 192, 255))
        }
    }

    private fun drawLocationPin(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int) {
        iconFillPaint.color = color
        pinPath.reset()
        pinPath.moveTo(cx, cy + r)
        pinPath.quadTo(cx - r * 0.9f, cy + r * 0.1f, cx - r * 0.72f, cy - r * 0.35f)
        pinPath.cubicTo(
            cx - r * 0.55f,
            cy - r * 1.05f,
            cx + r * 0.55f,
            cy - r * 1.05f,
            cx + r * 0.72f,
            cy - r * 0.35f,
        )
        pinPath.quadTo(cx + r * 0.9f, cy + r * 0.1f, cx, cy + r)
        pinPath.close()
        canvas.drawPath(pinPath, iconFillPaint)
    }

    private fun drawRefreshGlyph(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        color: Int,
        angleDeg: Float,
        density: Float,
    ) {
        canvas.save()
        canvas.rotate(angleDeg, cx, cy)
        iconStrokePaint.color = color
        iconStrokePaint.strokeWidth = 1.6f * density
        iconStrokePaint.strokeCap = Paint.Cap.ROUND
        arcRect.set(cx - r, cy - r, cx + r, cy + r)
        canvas.drawArc(arcRect, 45f, 270f, false, iconStrokePaint)

        // Clockwise arrowhead at the top-right end of the arc (-45 deg)
        val rad = Math.toRadians(-45.0)
        val rx = cos(rad).toFloat()
        val ry = sin(rad).toFloat()
        // Clockwise tangent is (-ry, rx)
        val tx = -ry
        val ty = rx
        val ax = cx + r * rx
        val ay = cy + r * ry
        val tipLen = r * 0.34f
        val backLen = r * 0.22f
        val wing = r * 0.34f
        shapePath.reset()
        shapePath.moveTo(ax + tx * tipLen, ay + ty * tipLen)
        shapePath.lineTo(ax - tx * backLen + rx * wing, ay - ty * backLen + ry * wing)
        shapePath.lineTo(ax - tx * backLen - rx * wing, ay - ty * backLen - ry * wing)
        shapePath.close()
        iconFillPaint.color = color
        canvas.drawPath(shapePath, iconFillPaint)
        canvas.restore()
    }

    private fun fitText(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        val ellipsis = "..."
        var end = text.length
        while (end > 1 && paint.measureText(text.substring(0, end) + ellipsis) > maxWidth) {
            end--
        }
        return if (end <= 1) text.take(1) + ellipsis else text.substring(0, end) + ellipsis
    }

    private fun updateAccessibility() {
        contentDescription = "${state.cityLabel}: ${state.tempText} ${state.conditionLabel}"
    }

    private data class CurrentWeatherFields(
        val temp: String,
        val code: Int,
        val day: Boolean,
        val condition: String,
        val resolvedCity: String,
    )

    private data class MetaWeatherFields(
        val high: String,
        val low: String,
        val feelsLike: String,
        val humidity: String,
        val forecastRaw: String,
    )

    private data class WeatherSquareState(
        val hasCity: Boolean,
        val cityLabel: String,
        val tempText: String,
        val conditionLabel: String,
        val wmoCode: Int,
        val isDay: Boolean,
        val highTemp: String,
        val lowTemp: String,
        val feelsLike: String,
        val humidity: String,
        val forecast: List<WeatherFormatter.ForecastDay>,
    )
}
