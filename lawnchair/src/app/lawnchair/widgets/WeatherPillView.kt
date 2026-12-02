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
import app.lawnchair.smartspace.provider.SmartspaceProvider
import app.lawnchair.smartspace.provider.WeatherProvider
import app.lawnchair.ui.preferences.PreferenceActivity
import app.lawnchair.ui.preferences.navigation.Smartspace
import com.android.launcher3.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Interactive Nothing OS-style Weather pill widget displaying only the dynamic weather
 * condition icon and current temperature, backed by [WeatherProvider].
 */
class WeatherPillView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var monochrome: Boolean = false
    private var coroutineScope: CoroutineScope? = null

    private val prefs2 = PreferenceManager2.getInstance(context)
    private var tempText: String = prefs2.smartspaceWeatherTemp.firstCached().ifEmpty { "--°" }
    private var wmoCode: Int = prefs2.smartspaceWeatherCode.firstCached()
    private var isDay: Boolean = prefs2.smartspaceWeatherIsDay.firstCached()
    private var hasCity: Boolean = prefs2.smartspaceWeatherCity.firstCached().trim().isNotEmpty()

    private var iconAnimProgress = 1f
    private var pressScale = 1f
    private var iconAnimator: ValueAnimator? = null
    private var scaleAnimator: ValueAnimator? = null

    private val pillRect = RectF()
    private val arcRect = RectF()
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
                SmartspaceProvider.INSTANCE.get(context).dataSources
                    .filterIsInstance<WeatherProvider>()
                    .firstOrNull()
                    ?.refreshNow()
            }
        }
        updateAccessibility()
    }

    fun setMonochrome(enabled: Boolean) {
        if (monochrome != enabled) {
            monochrome = enabled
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
            ) { city, temp, code, day ->
                WeatherUiState(
                    hasCity = city.trim().isNotEmpty(),
                    tempText = if (city.trim().isEmpty()) "--°" else temp.ifEmpty { "--°" },
                    wmoCode = code,
                    isDay = day,
                )
            }.collect { next ->
                val changed = next.tempText != tempText ||
                    next.wmoCode != wmoCode ||
                    next.isDay != isDay ||
                    next.hasCity != hasCity
                hasCity = next.hasCity
                tempText = next.tempText
                wmoCode = next.wmoCode
                isDay = next.isDay
                updateAccessibility()
                if (changed) {
                    triggerIconAnimation()
                } else {
                    invalidate()
                }
            }
        }
    }

    override fun onDetachedFromWindow() {
        iconAnimator?.cancel()
        scaleAnimator?.cancel()
        coroutineScope?.cancel()
        coroutineScope = null
        super.onDetachedFromWindow()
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

        canvas.save()
        canvas.scale(pressScale, pressScale, pillRect.centerX(), pillRect.centerY())

        pillBgPaint.color = if (isDark) Color.rgb(24, 25, 29) else Color.rgb(244, 245, 247)
        val cornerRadius = pillH / 2f
        canvas.drawRoundRect(pillRect, cornerRadius, cornerRadius, pillBgPaint)

        pillStrokePaint.strokeWidth = 1f * density
        pillStrokePaint.color = if (isDark) Color.argb(46, 255, 255, 255) else Color.argb(30, 0, 0, 0)
        canvas.drawRoundRect(pillRect, cornerRadius, cornerRadius, pillStrokePaint)

        val iconSize = pillH * 0.48f
        val textSize = pillH * 0.35f
        tempPaint.textSize = textSize
        tempPaint.color = if (isDark) Color.rgb(240, 242, 246) else Color.rgb(24, 26, 30)

        val gap = 7f * density
        val textW = tempPaint.measureText(tempText)
        val totalContentW = iconSize + gap + textW
        val startX = pillRect.centerX() - totalContentW / 2f
        val iconCx = startX + iconSize / 2f
        val cy = pillRect.centerY()

        drawWeatherGlyph(canvas, iconCx, cy, iconSize * 0.46f, isDark, density)

        val fm = tempPaint.fontMetrics
        val textBaseline = cy - (fm.ascent + fm.descent) / 2f
        canvas.drawText(tempText, startX + iconSize + gap, textBaseline, tempPaint)

        canvas.restore()
    }

    private fun drawWeatherGlyph(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        isDark: Boolean,
        density: Float,
    ) {
        val animT = iconAnimProgress
        val monoInk = if (isDark) Color.rgb(240, 242, 246) else Color.rgb(26, 28, 34)
        val sunColor = if (monochrome) monoInk else Color.rgb(255, 179, 0)
        val moonColor = if (monochrome) monoInk else Color.rgb(144, 202, 249)
        val cloudColor = if (monochrome) {
            ColorUtils.setAlphaComponent(monoInk, if (isDark) 232 else 220)
        } else {
            if (isDark) Color.rgb(222, 228, 238) else Color.rgb(122, 134, 154)
        }
        val rainColor = if (monochrome) monoInk else Color.rgb(66, 165, 245)
        val snowColor = if (monochrome) monoInk else Color.rgb(128, 222, 234)
        val boltColor = if (monochrome) monoInk else Color.rgb(255, 213, 79)

        when (wmoCode) {
            0 -> {
                if (isDay) {
                    drawSun(canvas, cx, cy, r * 0.92f, sunColor, animT, density)
                } else {
                    drawMoon(canvas, cx, cy, r * 0.92f, moonColor, animT, density)
                }
            }

            1, 2 -> {
                val drift = if (animT < 1f) sin(animT * PI * 2.0).toFloat() * (1f - animT) * 2.0f * density else 0f
                if (isDay) {
                    drawSun(canvas, cx - r * 0.28f, cy - r * 0.28f, r * 0.56f, sunColor, animT, density)
                } else {
                    drawMoon(canvas, cx - r * 0.26f, cy - r * 0.28f, r * 0.52f, moonColor, animT, density)
                }
                drawCloud(canvas, cx + r * 0.14f + drift, cy + r * 0.24f, r * 0.78f, cloudColor)
            }

            3, 45, 48 -> {
                val drift = if (animT < 1f) sin(animT * PI * 2.0).toFloat() * (1f - animT) * 2.5f * density else 0f
                drawCloud(canvas, cx + drift, cy + r * 0.08f, r * 0.95f, cloudColor)
            }

            51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 -> {
                drawCloud(canvas, cx, cy - r * 0.14f, r * 0.88f, cloudColor)
                iconStrokePaint.color = rainColor
                iconStrokePaint.strokeWidth = 1.8f * density
                val dropOffset = if (animT < 1f) sin(animT * PI).toFloat() * 2.5f * density else 0f
                for (i in -1..1) {
                    val dx = cx + i * r * 0.42f
                    val dy = cy + r * 0.36f + dropOffset * ((i + 2) * 0.4f)
                    canvas.drawLine(dx, dy, dx - r * 0.14f, dy + r * 0.38f, iconStrokePaint)
                }
            }

            71, 73, 75, 77, 85, 86 -> {
                drawCloud(canvas, cx, cy - r * 0.14f, r * 0.88f, cloudColor)
                iconFillPaint.color = snowColor
                val fall = if (animT < 1f) sin(animT * PI).toFloat() * 2.0f * density else 0f
                for (i in -1..1) {
                    val sx = cx + i * r * 0.42f
                    val sy = cy + r * 0.52f + fall * (if (i == 0) 1f else 0.6f)
                    canvas.drawCircle(sx, sy, 1.5f * density, iconFillPaint)
                }
            }

            95, 96, 99 -> {
                drawCloud(canvas, cx, cy - r * 0.16f, r * 0.88f, cloudColor)
                val pulse = if (animT < 1f) 0.7f + 0.3f * sin(animT * PI * 3.0).toFloat() else 1f
                iconFillPaint.color = ColorUtils.setAlphaComponent(boltColor, (pulse * 255).roundToInt().coerceIn(80, 255))
                shapePath.reset()
                shapePath.moveTo(cx + r * 0.06f, cy + r * 0.12f)
                shapePath.lineTo(cx - r * 0.20f, cy + r * 0.52f)
                shapePath.lineTo(cx + r * 0.02f, cy + r * 0.52f)
                shapePath.lineTo(cx - r * 0.12f, cy + r * 0.92f)
                shapePath.lineTo(cx + r * 0.24f, cy + r * 0.42f)
                shapePath.lineTo(cx + r * 0.02f, cy + r * 0.42f)
                shapePath.close()
                canvas.drawPath(shapePath, iconFillPaint)
            }

            else -> {
                if (isDay) {
                    drawSun(canvas, cx, cy, r * 0.92f, sunColor, animT, density)
                } else {
                    drawMoon(canvas, cx, cy, r * 0.92f, moonColor, animT, density)
                }
            }
        }
    }

    private fun drawSun(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        color: Int,
        animT: Float,
        density: Float,
    ) {
        val rot = if (animT < 1f) animT * 45f else 0f
        val pulse = if (animT < 1f) 1f + sin(animT * PI).toFloat() * 0.12f else 1f
        iconFillPaint.color = color
        canvas.drawCircle(cx, cy, r * 0.46f * pulse, iconFillPaint)

        iconStrokePaint.color = color
        iconStrokePaint.strokeWidth = 1.7f * density
        canvas.save()
        canvas.rotate(rot, cx, cy)
        for (i in 0 until 8) {
            val angle = i * (PI / 4.0)
            val x1 = cx + (r * 0.66f * cos(angle)).toFloat()
            val y1 = cy + (r * 0.66f * sin(angle)).toFloat()
            val x2 = cx + (r * 0.92f * cos(angle)).toFloat()
            val y2 = cy + (r * 0.92f * sin(angle)).toFloat()
            canvas.drawLine(x1, y1, x2, y2, iconStrokePaint)
        }
        canvas.restore()
    }

    private fun drawMoon(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        color: Int,
        animT: Float,
        density: Float,
    ) {
        val rock = if (animT < 1f) sin(animT * PI * 2.0).toFloat() * (1f - animT) * 14f else 0f
        canvas.save()
        canvas.rotate(rock, cx, cy)
        iconStrokePaint.color = color
        iconStrokePaint.strokeWidth = 2.0f * density
        arcRect.set(cx - r * 0.68f, cy - r * 0.68f, cx + r * 0.68f, cy + r * 0.68f)
        canvas.drawArc(arcRect, -40f, 235f, false, iconStrokePaint)
        iconFillPaint.color = color
        canvas.drawCircle(cx + r * 0.42f, cy - r * 0.46f, 1.4f * density, iconFillPaint)
        canvas.restore()
    }

    private fun drawCloud(canvas: Canvas, cx: Float, cy: Float, r: Float, color: Int) {
        iconFillPaint.color = color
        val baseTop = cy - r * 0.05f
        val baseBottom = cy + r * 0.42f
        arcRect.set(cx - r * 0.78f, baseTop, cx + r * 0.78f, baseBottom)
        canvas.drawRoundRect(arcRect, r * 0.24f, r * 0.24f, iconFillPaint)
        canvas.drawCircle(cx - r * 0.22f, cy - r * 0.08f, r * 0.36f, iconFillPaint)
        canvas.drawCircle(cx + r * 0.24f, cy - r * 0.02f, r * 0.28f, iconFillPaint)
    }

    private fun updateAccessibility() {
        contentDescription = context.getString(R.string.weather_widget_label) + ": " + tempText
    }

    private data class WeatherUiState(
        val hasCity: Boolean,
        val tempText: String,
        val wmoCode: Int,
        val isDay: Boolean,
    )
}
