package app.lawnchair.widgets

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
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
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Interactive Nothing OS / Material You Weather pill widget displaying animated weather glyph,
 * temperature, concise condition description ("Sunny", "Overcast", "Partly Cloudy", ...),
 * and tap-to-refresh feedback, backed by [WeatherProvider] & [PreferenceManager2].
 */
class WeatherPillView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var themeStyle: WidgetThemeStyle = WidgetThemeStyle.COLOR
    private var coroutineScope: CoroutineScope? = null

    private val prefs2 = PreferenceManager2.getInstance(context)
    private var tempText: String = prefs2.smartspaceWeatherTemp.firstCached().ifEmpty { "--°" }
    private var wmoCode: Int = prefs2.smartspaceWeatherCode.firstCached()
    private var isDay: Boolean = prefs2.smartspaceWeatherIsDay.firstCached()
    private var hasCity: Boolean = prefs2.smartspaceWeatherCity.firstCached().trim().isNotEmpty()
    private var conditionText: String = resolveInitialCondition()
    private var isRefreshing: Boolean = false

    private var iconAnimProgress = 1f
    private var pressScale = 1f
    private var refreshSweep = 0f
    private var iconAnimator: ValueAnimator? = null
    private var scaleAnimator: ValueAnimator? = null
    private var refreshSpinner: ValueAnimator? = null

    private val pillRect = RectF()
    private val arcRect = RectF()
    private val spinnerRect = RectF()
    private val shapePath = Path()

    private val pillBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val pillStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val iconFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val iconStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val tempPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        textAlign = Paint.Align.LEFT
    }
    private val conditionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        textAlign = Paint.Align.LEFT
    }

    init {
        isClickable = true
        isFocusable = true
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            triggerTapFeedback()
            val city = prefs2.smartspaceWeatherCity.firstCached().trim()
            if (city.isEmpty()) {
                val intent = PreferenceActivity.createIntent(context, Smartspace).apply {
                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            } else {
                WeatherProvider.triggerImmediateRefresh(context, showToastFeedback = true)
            }
        }
        setOnLongClickListener {
            val intent = PreferenceActivity.createIntent(context, Smartspace).apply {
                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }
        updateAccessibility()
    }

    fun setMonochrome(enabled: Boolean) {
        setThemeStyle(if (enabled) WidgetThemeStyle.MONOCHROME else WidgetThemeStyle.COLOR)
    }

    fun setThemeStyle(style: WidgetThemeStyle) {
        if (themeStyle != style) {
            themeStyle = style
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        coroutineScope?.cancel()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        coroutineScope = scope

        scope.launch {
            combine(
                prefs2.smartspaceWeatherCity.get(),
                prefs2.smartspaceWeatherTemp.get(),
                prefs2.smartspaceWeatherCode.get(),
                prefs2.smartspaceWeatherIsDay.get(),
                prefs2.smartspaceWeatherCondition.get(),
            ) { city, temp, code, day, condition ->
                val citySet = city.trim().isNotEmpty()
                val label = when {
                    !citySet -> context.getString(R.string.weather_widget_tap_to_set)
                    condition.isNotBlank() -> condition
                    else -> WeatherFormatter.wmoToConditionLabel(code, day)
                }
                WeatherUiState(
                    hasCity = citySet,
                    tempText = if (citySet) temp.ifEmpty { "--°" } else "--°",
                    wmoCode = code,
                    isDay = day,
                    conditionText = label,
                )
            }.collect { next ->
                val changed = next.tempText != tempText ||
                    next.wmoCode != wmoCode ||
                    next.isDay != isDay ||
                    next.hasCity != hasCity ||
                    next.conditionText != conditionText
                hasCity = next.hasCity
                tempText = next.tempText
                wmoCode = next.wmoCode
                isDay = next.isDay
                conditionText = next.conditionText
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

    private fun resolveInitialCondition(): String {
        val city = prefs2.smartspaceWeatherCity.firstCached().trim()
        if (city.isEmpty()) return context.getString(R.string.weather_widget_tap_to_set)
        val cached = prefs2.smartspaceWeatherCondition.firstCached()
        return cached.ifBlank { WeatherFormatter.wmoToConditionLabel(wmoCode, isDay) }
    }

    private fun updateRefreshSpinner(active: Boolean) {
        if (active) {
            if (refreshSpinner?.isRunning == true) return
            refreshSpinner = ValueAnimator.ofFloat(0f, 360f).apply {
                duration = 900L
                repeatCount = ValueAnimator.INFINITE
                addUpdateListener { anim ->
                    refreshSweep = anim.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else {
            refreshSpinner?.cancel()
            refreshSpinner = null
        }
    }

    private fun triggerTapFeedback() {
        triggerIconAnimation()
        scaleAnimator?.cancel()
        scaleAnimator = ValueAnimator.ofFloat(0.95f, 1f).apply {
            duration = 280L
            interpolator = OvershootInterpolator(1.6f)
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
            duration = 620L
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
        val padH = 3f * density
        val maxPillH = min(h - 4f * density, 58f * density)
        val maxPillW = (w - padH * 2f).coerceAtLeast(32f * density)
        val pillH = min(maxPillH, maxPillW / 2.65f).coerceAtLeast(30f * density)
        val pillW = min(maxPillW, pillH * 3.22f).coerceAtLeast(pillH * 2.55f)
        val left = (w - pillW) / 2f
        val top = (h - pillH) / 2f
        pillRect.set(left, top, left + pillW, top + pillH)

        val nightMask = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val isDark = nightMask == Configuration.UI_MODE_NIGHT_YES
        val palette = if (themeStyle == WidgetThemeStyle.MATERIAL_YOU) {
            WidgetMaterialYouPalette.resolve(context)
        } else {
            null
        }

        canvas.save()
        canvas.scale(pressScale, pressScale, pillRect.centerX(), pillRect.centerY())

        pillBgPaint.color = when {
            palette != null -> palette.surface
            isDark -> Color.rgb(24, 25, 29)
            else -> Color.rgb(244, 245, 247)
        }
        val cornerRadius = pillH / 2f
        canvas.drawRoundRect(pillRect, cornerRadius, cornerRadius, pillBgPaint)

        pillStrokePaint.strokeWidth = 1f * density
        pillStrokePaint.color = when {
            palette != null -> ColorUtils.setAlphaComponent(palette.outline, if (isDark) 96 else 110)
            isDark -> Color.argb(46, 255, 255, 255)
            else -> Color.argb(30, 0, 0, 0)
        }
        canvas.drawRoundRect(pillRect, cornerRadius, cornerRadius, pillStrokePaint)

        val iconSize = pillH * 0.44f
        val innerPad = 14f * density
        val iconTextGap = 12f * density
        val cy = pillRect.centerY()

        tempPaint.textSize = pillH * 0.30f
        tempPaint.color = when {
            palette != null -> palette.onSurface
            isDark -> Color.rgb(240, 242, 246)
            else -> Color.rgb(24, 26, 30)
        }

        val statusLabel = if (isRefreshing) context.getString(R.string.weather_widget_updating) else conditionText
        conditionPaint.textSize = pillH * 0.21f
        conditionPaint.color = when {
            palette != null -> palette.onSurfaceVariant
            isDark -> Color.rgb(174, 180, 192)
            else -> Color.rgb(92, 99, 112)
        }

        val maxContentWidth = (pillRect.width() - innerPad * 2f)
            .coerceAtLeast(iconSize + iconTextGap + 24f * density)
        val textMaxWidth = (maxContentWidth - iconSize - iconTextGap).coerceAtLeast(24f * density)
        val fittedCondition = fitTextWithEllipsis(statusLabel, conditionPaint, textMaxWidth)
        val textBlockWidth = min(
            textMaxWidth,
            maxOf(tempPaint.measureText(tempText), conditionPaint.measureText(fittedCondition)),
        )
        val contentWidth = iconSize + iconTextGap + textBlockWidth
        val contentLeft = pillRect.centerX() - contentWidth / 2f
        val iconCx = contentLeft + iconSize / 2f
        val textStart = contentLeft + iconSize + iconTextGap

        WeatherCanvasRenderer.drawWeatherGlyph(
            canvas = canvas,
            cx = iconCx,
            cy = cy,
            r = iconSize * 0.48f,
            wmoCode = wmoCode,
            isDay = isDay,
            themeStyle = themeStyle,
            isDark = isDark,
            palette = palette,
            animT = iconAnimProgress,
            density = density,
            iconFillPaint = iconFillPaint,
            iconStrokePaint = iconStrokePaint,
            arcRect = arcRect,
            shapePath = shapePath,
        )

        val tempFm = tempPaint.fontMetrics
        val condFm = conditionPaint.fontMetrics
        val tempH = tempFm.descent - tempFm.ascent
        val condH = condFm.descent - condFm.ascent
        val lineGap = 1f * density
        val totalTextH = tempH + condH + lineGap
        val textTop = cy - totalTextH / 2f

        canvas.drawText(tempText, textStart, textTop - tempFm.ascent, tempPaint)
        canvas.drawText(fittedCondition, textStart, textTop + tempH + lineGap - condFm.ascent, conditionPaint)

        if (isRefreshing) {
            val spinR = 4.5f * density
            val spinCx = pillRect.right - innerPad * 0.72f
            val spinCy = pillRect.top + pillH * 0.32f
            spinnerRect.set(spinCx - spinR, spinCy - spinR, spinCx + spinR, spinCy + spinR)
            iconStrokePaint.strokeWidth = 1.6f * density
            iconStrokePaint.color = palette?.primary ?: if (isDark) Color.WHITE else Color.rgb(36, 98, 224)
            canvas.drawArc(spinnerRect, refreshSweep, 240f, false, iconStrokePaint)
        }

        canvas.restore()
    }

    private fun fitTextWithEllipsis(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        val ellipsis = "..."
        var end = text.length
        while (end > 1 && paint.measureText(text.substring(0, end) + ellipsis) > maxWidth) {
            end--
        }
        return if (end <= 1) text.take(1) + ellipsis else text.substring(0, end) + ellipsis
    }

    private fun updateAccessibility() {
        contentDescription = "${context.getString(R.string.weather_widget_label)}: $tempText $conditionText"
    }

    private data class WeatherUiState(
        val hasCity: Boolean,
        val tempText: String,
        val wmoCode: Int,
        val isDay: Boolean,
        val conditionText: String,
    )
}
