package app.lawnchair.widgets

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.media.AudioManager
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.android.launcher3.R
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * Interactive Nothing OS-style 3-segment Ringer Mode pill widget (Silent | Vibrate | Sound)
 * supporting both tap-to-switch and smooth horizontal sliding across the 3 circular slots.
 */
class RingerModePillView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var themeStyle: WidgetThemeStyle = WidgetThemeStyle.COLOR
    private var coroutineScope: CoroutineScope? = null
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private var activeIndex = RingerModeController.getCurrentIndex(context)
    private var thumbPosition = activeIndex.toFloat()
    private var thumbScale = 1f
    private var iconAnimProgress = 1f

    private var thumbAnimator: ValueAnimator? = null
    private var iconAnimator: ValueAnimator? = null

    private var downX = 0f
    private var downY = 0f
    private var isDragging = false
    private var lastHapticSegment = activeIndex

    private val pillRect = RectF()
    private val glyphBounds = RectF()
    private val bellPath = Path()

    private val pillBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val pillStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val slotRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val slotFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val activePuckPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val activeRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val dotHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val iconFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val iconStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val ringerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.RINGER_MODE_CHANGED_ACTION && !isDragging) {
                val systemIndex = RingerModeController.getCurrentIndex(context)
                if (systemIndex != activeIndex) {
                    activeIndex = systemIndex
                    animateThumbTo(systemIndex.toFloat(), 1f)
                    triggerIconAnimation()
                }
            }
        }
    }

    private var receiverRegistered = false

    init {
        isClickable = true
        isFocusable = true
        updateContentDescription(activeIndex)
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
        coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

        activeIndex = RingerModeController.getCurrentIndex(context)
        thumbPosition = activeIndex.toFloat()
        iconAnimProgress = 1f

        if (!receiverRegistered) {
            ContextCompat.registerReceiver(
                context,
                ringerReceiver,
                IntentFilter(AudioManager.RINGER_MODE_CHANGED_ACTION),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            receiverRegistered = true
        }
        invalidate()
    }

    override fun onDetachedFromWindow() {
        thumbAnimator?.cancel()
        iconAnimator?.cancel()
        if (receiverRegistered) {
            runCatching { context.unregisterReceiver(ringerReceiver) }
            receiverRegistered = false
        }
        coroutineScope?.cancel()
        coroutineScope = null
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE && !isDragging) {
            val systemIndex = RingerModeController.getCurrentIndex(context)
            if (systemIndex != activeIndex) {
                activeIndex = systemIndex
                thumbPosition = systemIndex.toFloat()
                invalidate()
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                isDragging = false
                lastHapticSegment = segmentIndexForX(event.x)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = abs(event.x - downX)
                val dy = abs(event.y - downY)
                if (!isDragging && dx > touchSlop * 0.45f && dx >= dy) {
                    isDragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    thumbAnimator?.cancel()
                    thumbScale = 1.07f
                }
                if (isDragging) {
                    val continuousPos = continuousIndexForX(event.x)
                    thumbPosition = continuousPos
                    val hovered = continuousPos.roundToInt().coerceIn(0, 2)
                    if (hovered != lastHapticSegment) {
                        lastHapticSegment = hovered
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                val targetIndex = if (isDragging) {
                    thumbPosition.roundToInt().coerceIn(0, 2)
                } else {
                    segmentIndexForX(event.x)
                }
                isDragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                selectSegment(targetIndex)
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                isDragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                animateThumbTo(activeIndex.toFloat(), 1f)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun selectSegment(targetIndex: Int) {
        val clamped = targetIndex.coerceIn(0, 2)
        val changed = clamped != activeIndex
        activeIndex = clamped
        animateThumbTo(clamped.toFloat(), 1f)
        triggerIconAnimation()
        performHapticFeedback(
            if (changed) HapticFeedbackConstants.CONTEXT_CLICK else HapticFeedbackConstants.CLOCK_TICK,
        )
        updateContentDescription(clamped)

        val scope = coroutineScope ?: return
        RingerModeController.setModeByIndex(context, clamped, scope) { actualIndex ->
            if (actualIndex != activeIndex) {
                activeIndex = actualIndex
                animateThumbTo(actualIndex.toFloat(), 1f)
                triggerIconAnimation()
                updateContentDescription(actualIndex)
            }
        }
    }

    private fun animateThumbTo(targetPos: Float, targetScale: Float) {
        thumbAnimator?.cancel()
        val startPos = thumbPosition
        val startScale = thumbScale
        thumbAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 280L
            interpolator = OvershootInterpolator(1.22f)
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                thumbPosition = startPos + (targetPos - startPos) * f
                thumbScale = startScale + (targetScale - startScale) * f
                invalidate()
            }
            start()
        }
    }

    private fun triggerIconAnimation() {
        iconAnimator?.cancel()
        iconAnimProgress = 0f
        iconAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 540L
            interpolator = DecelerateInterpolator(1.6f)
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
        val maxPillHeight = min(h - 4f * density, 58f * density)
        val maxPillWidth = (w - padH * 2f).coerceAtLeast(32f * density)
        val pillHeight = min(maxPillHeight, maxPillWidth / 2.65f).coerceAtLeast(30f * density)
        val pillWidth = min(maxPillWidth, pillHeight * 3.22f).coerceAtLeast(pillHeight * 2.55f)
        val left = (w - pillWidth) / 2f
        val top = (h - pillHeight) / 2f
        pillRect.set(left, top, left + pillWidth, top + pillHeight)

        val nightMask = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val isDark = nightMask == Configuration.UI_MODE_NIGHT_YES
        val palette = if (themeStyle == WidgetThemeStyle.MATERIAL_YOU) {
            WidgetMaterialYouPalette.resolve(context)
        } else {
            null
        }

        // Capsule surface
        pillBgPaint.color = when {
            palette != null -> palette.surface
            isDark -> Color.rgb(24, 25, 29)
            else -> Color.rgb(244, 245, 247)
        }
        val cornerRadius = pillHeight / 2f
        canvas.drawRoundRect(pillRect, cornerRadius, cornerRadius, pillBgPaint)

        pillStrokePaint.strokeWidth = 1f * density
        pillStrokePaint.color = when {
            palette != null -> ColorUtils.setAlphaComponent(palette.outline, if (isDark) 96 else 110)
            isDark -> Color.argb(46, 255, 255, 255)
            else -> Color.argb(30, 0, 0, 0)
        }
        canvas.drawRoundRect(pillRect, cornerRadius, cornerRadius, pillStrokePaint)

        val slotPadding = 4.5f * density
        val circleDiameter = (pillHeight - slotPadding * 2f).coerceAtLeast(16f * density)
        val circleRadius = circleDiameter / 2f
        val centersStart = pillRect.left + slotPadding + circleRadius
        val centersEnd = pillRect.right - slotPadding - circleRadius
        val step = (centersEnd - centersStart) / 2f

        // Three signature circular wells
        slotFillPaint.color = when {
            palette != null -> palette.surfaceVariant
            isDark -> Color.rgb(34, 36, 41)
            else -> Color.rgb(233, 235, 239)
        }
        slotRingPaint.strokeWidth = 1f * density
        slotRingPaint.color = when {
            palette != null -> ColorUtils.setAlphaComponent(palette.outline, 72)
            isDark -> Color.argb(36, 255, 255, 255)
            else -> Color.argb(24, 0, 0, 0)
        }
        for (i in 0..2) {
            val cx = centersStart + step * i
            canvas.drawCircle(cx, pillRect.centerY(), circleRadius - 1f * density, slotFillPaint)
            canvas.drawCircle(cx, pillRect.centerY(), circleRadius - 1f * density, slotRingPaint)
        }

        // Sliding circular puck + dot-matrix animated pulse ring
        val thumbCx = centersStart + step * thumbPosition.coerceIn(0f, 2f)
        val thumbAccent = interpolatedAccentColor(thumbPosition, isDark, palette)
        val puckRadius = (circleRadius - 1f * density) * thumbScale

        val puckFill = interpolatedPuckFillColor(thumbPosition, isDark, palette)
        activePuckPaint.color = puckFill
        canvas.drawCircle(thumbCx, pillRect.centerY(), puckRadius, activePuckPaint)

        activeRingPaint.strokeWidth = 2.0f * density
        activeRingPaint.color = thumbAccent
        canvas.drawCircle(thumbCx, pillRect.centerY(), puckRadius, activeRingPaint)

        if (iconAnimProgress < 1f) {
            val haloAlpha = ((1f - iconAnimProgress) * 180).roundToInt().coerceIn(0, 255)
            dotHaloPaint.color = ColorUtils.setAlphaComponent(thumbAccent, haloAlpha)
            dotHaloPaint.strokeWidth = 1.6f * density
            dotHaloPaint.pathEffect = DashPathEffect(floatArrayOf(2f * density, 3.2f * density), 0f)
            val haloRadius = puckRadius + iconAnimProgress * 3.8f * density
            canvas.drawCircle(thumbCx, pillRect.centerY(), haloRadius, dotHaloPaint)
            dotHaloPaint.pathEffect = null
        }

        val inactiveColor = when {
            palette != null -> ColorUtils.setAlphaComponent(palette.onSurfaceVariant, 210)
            isDark -> Color.argb(175, 204, 208, 216)
            else -> Color.argb(170, 74, 80, 90)
        }
        val activeGlyphColor = when {
            palette != null -> interpolatedActiveGlyphColor(thumbPosition, palette)
            themeStyle == WidgetThemeStyle.MONOCHROME && isDark -> Color.rgb(20, 22, 26)
            else -> Color.WHITE
        }
        val glyphRadius = circleRadius * 0.45f

        for (i in 0..2) {
            val cx = centersStart + step * i
            val cy = pillRect.centerY()
            val closeness = (1f - abs(thumbPosition - i)).coerceIn(0f, 1f)
            val tint = ColorUtils.blendARGB(inactiveColor, activeGlyphColor, closeness)
            val animT = if (i == activeIndex) iconAnimProgress else 1f

            when (i) {
                RingerModeController.INDEX_SILENT ->
                    drawSilentIcon(canvas, cx, cy, glyphRadius, tint, animT, density)

                RingerModeController.INDEX_VIBRATE ->
                    drawVibrateIcon(canvas, cx, cy, glyphRadius, tint, animT, density)

                else ->
                    drawSoundIcon(canvas, cx, cy, glyphRadius, tint, animT, density)
            }
        }
    }

    private fun drawSilentIcon(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        color: Int,
        animT: Float,
        density: Float,
    ) {
        val rockAngle = if (animT < 1f) sin(animT * PI * 3.0).toFloat() * (1f - animT) * 10f else 0f
        canvas.save()
        canvas.rotate(rockAngle, cx, cy - r * 0.5f)
        drawBellSilhouette(canvas, cx, cy, r * 0.90f, color, density)
        canvas.restore()

        val slashProgress = animT.coerceIn(0f, 1f)
        if (slashProgress > 0f) {
            iconStrokePaint.color = color
            iconStrokePaint.strokeWidth = 2.0f * density
            val sx = cx - r * 0.78f
            val sy = cy - r * 0.78f
            val ex = sx + r * 1.56f * slashProgress
            val ey = sy + r * 1.56f * slashProgress
            canvas.drawLine(sx, sy, ex, ey, iconStrokePaint)
        }
    }

    private fun drawVibrateIcon(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        color: Int,
        animT: Float,
        density: Float,
    ) {
        val shakeDx = if (animT < 1f) {
            sin(animT * PI * 7.0).toFloat() * (1f - animT) * 2.5f * density
        } else {
            0f
        }
        val phoneW = r * 0.72f
        val phoneH = r * 1.24f

        canvas.save()
        canvas.translate(shakeDx, 0f)
        glyphBounds.set(cx - phoneW / 2f, cy - phoneH / 2f, cx + phoneW / 2f, cy + phoneH / 2f)
        iconStrokePaint.color = color
        iconStrokePaint.strokeWidth = 1.85f * density
        canvas.drawRoundRect(glyphBounds, 2.2f * density, 2.2f * density, iconStrokePaint)

        iconFillPaint.color = color
        canvas.drawCircle(cx, cy + phoneH * 0.3f, 0.9f * density, iconFillPaint)
        canvas.restore()

        val waveExpand = if (animT < 1f) 1f + sin(animT * PI).toFloat() * 0.25f else 1f
        iconStrokePaint.strokeWidth = 1.6f * density
        val leftX = cx - phoneW * 0.92f * waveExpand
        val rightX = cx + phoneW * 0.92f * waveExpand
        val waveH = phoneH * 0.34f
        canvas.drawLine(leftX, cy - waveH, leftX - 1.5f * density, cy, iconStrokePaint)
        canvas.drawLine(leftX - 1.5f * density, cy, leftX, cy + waveH, iconStrokePaint)
        canvas.drawLine(rightX, cy - waveH, rightX + 1.5f * density, cy, iconStrokePaint)
        canvas.drawLine(rightX + 1.5f * density, cy, rightX, cy + waveH, iconStrokePaint)
    }

    private fun drawSoundIcon(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        color: Int,
        animT: Float,
        density: Float,
    ) {
        val swingAngle = if (animT < 1f) sin(animT * PI * 4.0).toFloat() * (1f - animT) * 16f else 0f
        canvas.save()
        canvas.rotate(swingAngle, cx, cy - r * 0.55f)
        drawBellSilhouette(canvas, cx - r * 0.1f, cy, r * 0.88f, color, density)
        canvas.restore()

        val waveScale = if (animT < 1f) 0.78f + animT * 0.22f else 1f
        val waveAlpha = if (animT < 1f) ((0.35f + 0.65f * animT) * 255).roundToInt() else 255
        iconStrokePaint.color = ColorUtils.setAlphaComponent(color, waveAlpha)
        iconStrokePaint.strokeWidth = 1.65f * density

        val arcCenterX = cx + r * 0.32f
        val r1 = r * 0.42f * waveScale
        val r2 = r * 0.74f * waveScale
        glyphBounds.set(arcCenterX - r1, cy - r1, arcCenterX + r1, cy + r1)
        canvas.drawArc(glyphBounds, -42f, 84f, false, iconStrokePaint)
        glyphBounds.set(arcCenterX - r2, cy - r2, arcCenterX + r2, cy + r2)
        canvas.drawArc(glyphBounds, -44f, 88f, false, iconStrokePaint)
    }

    private fun drawBellSilhouette(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        color: Int,
        density: Float,
    ) {
        iconFillPaint.color = color
        iconStrokePaint.color = color
        iconStrokePaint.strokeWidth = 1.85f * density

        bellPath.reset()
        bellPath.moveTo(cx - r * 0.58f, cy + r * 0.42f)
        bellPath.lineTo(cx - r * 0.46f, cy + r * 0.18f)
        bellPath.quadTo(cx - r * 0.46f, cy - r * 0.54f, cx, cy - r * 0.54f)
        bellPath.quadTo(cx + r * 0.46f, cy - r * 0.54f, cx + r * 0.46f, cy + r * 0.18f)
        bellPath.lineTo(cx + r * 0.58f, cy + r * 0.42f)
        bellPath.close()

        canvas.drawPath(bellPath, iconFillPaint)
        canvas.drawCircle(cx, cy - r * 0.66f, 1.3f * density, iconFillPaint)
        canvas.drawCircle(cx, cy + r * 0.62f, 1.7f * density, iconFillPaint)
    }

    private fun segmentIndexForX(x: Float): Int = continuousIndexForX(x).roundToInt().coerceIn(0, 2)

    private fun continuousIndexForX(x: Float): Float {
        if (pillRect.width() <= 0f) return activeIndex.toFloat()
        val normalized = ((x - pillRect.left) / pillRect.width()).coerceIn(0f, 1f)
        return (normalized * 2f).coerceIn(0f, 2f)
    }

    private fun accentColorForIndex(
        index: Int,
        isDark: Boolean,
        palette: WidgetMaterialYouPalette?,
    ): Int {
        if (themeStyle == WidgetThemeStyle.MONOCHROME) {
            return if (isDark) Color.rgb(242, 243, 246) else Color.rgb(24, 25, 29)
        }
        if (palette != null) {
            return when (index) {
                RingerModeController.INDEX_SILENT -> palette.tertiary
                RingerModeController.INDEX_VIBRATE -> palette.secondary
                else -> palette.primary
            }
        }
        return when (index) {
            RingerModeController.INDEX_SILENT -> Color.rgb(215, 25, 33)
            RingerModeController.INDEX_VIBRATE -> Color.rgb(79, 86, 102)
            else -> Color.rgb(46, 158, 91)
        }
    }

    private fun interpolatedAccentColor(
        pos: Float,
        isDark: Boolean,
        palette: WidgetMaterialYouPalette?,
    ): Int {
        if (themeStyle == WidgetThemeStyle.MONOCHROME) {
            return if (isDark) Color.rgb(242, 243, 246) else Color.rgb(24, 25, 29)
        }
        val clamped = pos.coerceIn(0f, 2f)
        return if (clamped <= 1f) {
            ColorUtils.blendARGB(
                accentColorForIndex(0, isDark, palette),
                accentColorForIndex(1, isDark, palette),
                clamped,
            )
        } else {
            ColorUtils.blendARGB(
                accentColorForIndex(1, isDark, palette),
                accentColorForIndex(2, isDark, palette),
                clamped - 1f,
            )
        }
    }

    private fun interpolatedPuckFillColor(
        pos: Float,
        isDark: Boolean,
        palette: WidgetMaterialYouPalette?,
    ): Int {
        if (themeStyle == WidgetThemeStyle.MONOCHROME) {
            return if (isDark) Color.rgb(242, 243, 246) else Color.rgb(24, 25, 29)
        }
        if (palette != null) {
            return interpolatedAccentColor(pos, isDark, palette)
        }
        val silentFill = Color.rgb(215, 25, 33)
        val vibrateFill = if (isDark) Color.rgb(66, 70, 82) else Color.rgb(34, 37, 44)
        val soundFill = Color.rgb(46, 158, 91)
        val clamped = pos.coerceIn(0f, 2f)
        return if (clamped <= 1f) {
            ColorUtils.blendARGB(silentFill, vibrateFill, clamped)
        } else {
            ColorUtils.blendARGB(vibrateFill, soundFill, clamped - 1f)
        }
    }

    private fun interpolatedActiveGlyphColor(pos: Float, palette: WidgetMaterialYouPalette): Int {
        val clamped = pos.coerceIn(0f, 2f)
        return if (clamped <= 1f) {
            ColorUtils.blendARGB(palette.onTertiary, palette.onSecondary, clamped)
        } else {
            ColorUtils.blendARGB(palette.onSecondary, palette.onPrimary, clamped - 1f)
        }
    }

    private fun updateContentDescription(index: Int) {
        val resId = when (index) {
            RingerModeController.INDEX_SILENT -> R.string.ringer_mode_silent
            RingerModeController.INDEX_VIBRATE -> R.string.ringer_mode_vibrate
            else -> R.string.ringer_mode_sound
        }
        contentDescription = "${context.getString(R.string.ringer_mode_widget_label)}: ${context.getString(resId)}"
    }
}
