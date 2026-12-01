package app.lawnchair.ui.popup

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.util.AttributeSet
import android.util.Log
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import androidx.cardview.widget.CardView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import app.lawnchair.data.wallpaper.Wallpaper
import app.lawnchair.data.wallpaper.model.WallpaperViewModel
import app.lawnchair.data.wallpaper.service.WallpaperService
import app.lawnchair.launcher
import app.lawnchair.util.decodeSampledBitmapFromFile
import app.lawnchair.util.observeOnce
import app.lawnchair.views.component.IconFrame
import com.android.launcher3.R
import com.android.launcher3.util.Themes
import java.io.File
import java.io.FileInputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class WallpaperCarouselView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr) {

    private val launcher = context.launcher
    private val viewModel = WallpaperViewModel(launcher.application)
    private val deviceProfile = launcher.deviceProfile
    private var currentItemIndex = 0
    private var isSettingWallpaper = false
    private var lastRenderedWallpapers: List<Wallpaper> = emptyList()
    private val iconFrame = IconFrame(context).apply {
        setIcon(R.drawable.ic_tick)
        setBackgroundWithRadius(Themes.getColorAccent(context), 100F)
        isClickable = false
        isFocusable = false
    }
    private val loadingView = ProgressBar(context).apply { isIndeterminate = true }
    private val viewScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    init {
        orientation = HORIZONTAL
        addView(loadingView)
        observeWallpapers()
    }

    private fun observeWallpapers() {
        viewModel.wallpapers.observeOnce(context as LifecycleOwner) { wallpapers ->
            visibility = if (wallpapers.isEmpty()) GONE else VISIBLE
            loadingView.visibility = if (wallpapers.isEmpty()) GONE else VISIBLE
            if (wallpapers.isNotEmpty()) displayWallpapers(wallpapers)
        }
    }

    private fun displayWallpapers(wallpapers: List<Wallpaper>) {
        lastRenderedWallpapers = wallpapers
        removeAllViews()
        val totalWidth = calculateTotalWidth()
        val firstItemWidth = if (wallpapers.size <= 1) totalWidth.toDouble() else totalWidth * 0.4
        val itemWidth = calculateItemWidth(totalWidth, wallpapers.size, firstItemWidth)
        val margin = (totalWidth * 0.03).toInt()

        wallpapers.forEachIndexed { index, wallpaper ->
            val cardView = createCardView(index, firstItemWidth, itemWidth, margin, wallpaper)
            addView(cardView)
            loadWallpaperImage(wallpaper, cardView, index == currentItemIndex)
        }
        loadingView.visibility = GONE
    }

    private fun calculateTotalWidth(): Int {
        return width.takeIf { it > 0 }
            ?: (deviceProfile.deviceProperties.widthPx * if (deviceProfile.deviceProperties.isLandscape || deviceProfile.deviceProperties.isPhone) 0.5 else 0.8).toInt()
    }

    private fun calculateItemWidth(totalWidth: Int, itemCount: Int, firstItemWidth: Double): Double {
        if (itemCount <= 1) return totalWidth.toDouble()
        val remainingWidth = totalWidth - firstItemWidth
        val marginBetweenItems = totalWidth * 0.03
        return (remainingWidth - (marginBetweenItems * (itemCount - 1))) / (itemCount - 1)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createCardView(
        index: Int,
        firstItemWidth: Double,
        itemWidth: Double,
        margin: Int,
        wallpaper: Wallpaper,
    ): CardView {
        return CardView(context).apply {
            radius = Themes.getDialogCornerRadius(context) / 2
            layoutParams = LayoutParams(
                if (index == currentItemIndex) firstItemWidth.toInt() else itemWidth.toInt(),
                LayoutParams.MATCH_PARENT,
            ).apply { setMargins(if (index > 0) margin else 0, 0, 0, 0) }

            setOnClickListener {
                if (isSettingWallpaper) return@setOnClickListener
                if (index != currentItemIndex) {
                    animateWidthTransition(index, firstItemWidth, itemWidth)
                }
                setWallpaper(index, wallpaper)
            }
        }
    }

    private fun loadWallpaperImage(wallpaper: Wallpaper, cardView: CardView, isCurrent: Boolean) {
        // Read view dimensions on the main thread before decoding off-thread.
        val reqWidth = cardView.layoutParams?.width ?: 0
        val reqHeight = height.takeIf { it > 0 } ?: reqWidth
        viewScope.launch {
            val bitmap = withContext(Dispatchers.IO) {
                decodeSampledWallpaper(wallpaper.imagePath, reqWidth, reqHeight)
            }
            addImageView(cardView, bitmap, isCurrent)
        }
    }

    /**
     * Decode the wallpaper roughly at the size it is shown at. Carousel thumbnails are small, so
     * decoding full-resolution wallpapers (which can be several megabytes each) risks OutOfMemory.
     */
    private fun decodeSampledWallpaper(path: String, reqWidth: Int, reqHeight: Int): Bitmap? {
        val file = File(path).takeIf { it.exists() } ?: return null
        val targetWidth = if (reqWidth > 0) reqWidth else 512
        val targetHeight = if (reqHeight > 0) reqHeight else 512
        return try {
            decodeSampledBitmapFromFile(file.path, targetWidth, targetHeight)
        } catch (_: OutOfMemoryError) {
            null
        }
    }

    private fun addImageView(cardView: CardView, bitmap: Bitmap?, isCurrent: Boolean) {
        val imageView = ImageView(context).apply {
            setImageDrawable(ContextCompat.getDrawable(context, R.drawable.ic_deepshortcut_placeholder))
            scaleType = ImageView.ScaleType.CENTER_CROP
            alpha = 0f
        }
        cardView.addView(imageView)
        if (bitmap != null) {
            imageView.setImageBitmap(bitmap)
            imageView.animate().alpha(1f).setDuration(200L).withEndAction {
                if (isCurrent) addIconFrameToCenter(cardView)
            }.start()
        }
    }

    private fun setWallpaper(targetIndex: Int, wallpaper: Wallpaper) {
        if (isSettingWallpaper) return
        isSettingWallpaper = true
        val targetCardView = getChildAt(targetIndex) as? CardView
        if (targetCardView == null) {
            isSettingWallpaper = false
            return
        }
        val spinner = createLoadingSpinner()
        val appContext = context.applicationContext

        (iconFrame.parent as? ViewGroup)?.removeView(iconFrame)
        targetCardView.addView(spinner)

        wallpaperApplyScope.launch {
            try {
                val file = File(wallpaper.imagePath)
                if (file.isFile) {
                    val manager = WallpaperManager.getInstance(appContext)
                    val streamedId = runCatching {
                        FileInputStream(file).use { stream ->
                            manager.setStream(
                                stream,
                                null,
                                true,
                                WallpaperManager.FLAG_SYSTEM,
                            )
                        }
                    }.getOrDefault(0)
                    if (streamedId <= 0) {
                        val bitmap = decodeSampledWallpaper(wallpaper.imagePath, 2048, 2048)
                        if (bitmap != null) {
                            try {
                                manager.setBitmap(
                                    bitmap,
                                    null,
                                    true,
                                    WallpaperManager.FLAG_SYSTEM,
                                )
                            } finally {
                                bitmap.recycle()
                            }
                        }
                    }
                    WallpaperService.INSTANCE.get(appContext).updateWallpaperRank(wallpaper)
                }
            } catch (e: Exception) {
                Log.e("WallpaperCarouselView", "Failed to set wallpaper: ${e.message}")
            } catch (e: OutOfMemoryError) {
                Log.e("WallpaperCarouselView", "Out of memory setting wallpaper", e)
            } finally {
                withContext(Dispatchers.Main) {
                    isSettingWallpaper = false
                    if (targetCardView.isAttachedToWindow) {
                        targetCardView.removeView(spinner)
                        if (currentItemIndex == targetIndex) {
                            addIconFrameToCenter(targetCardView)
                        }
                    }
                }
            }
        }
    }

    private fun createLoadingSpinner() = ProgressBar(context).apply {
        isIndeterminate = true
        layoutParams = FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER
        }
    }

    private fun addIconFrameToCenter(cardView: CardView? = getChildAt(currentItemIndex) as? CardView) {
        if (cardView == null) return
        (iconFrame.parent as? ViewGroup)?.removeView(iconFrame)
        cardView.addView(
            iconFrame,
            FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER
            },
        )
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        viewModel.clearListener()
        viewScope.cancel()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && (w != oldw || childCount == 0)) {
            val current = viewModel.wallpapers.value
            if (current.isNotEmpty() && (current != lastRenderedWallpapers || w != oldw || childCount == 0)) {
                displayWallpapers(current)
            }
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val targetWidth = calculateTotalWidth().takeIf { it > 0 }
            ?: resources.getDimensionPixelSize(R.dimen.bg_popup_item_width)
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(targetWidth, MeasureSpec.EXACTLY),
            heightMeasureSpec,
        )
    }

    private fun animateWidthTransition(newIndex: Int, firstItemWidth: Double, itemWidth: Double) {
        currentItemIndex = newIndex
        for (i in 0 until childCount) {
            (getChildAt(i) as? CardView)?.let { cardView ->
                val targetWidth = if (i == currentItemIndex) firstItemWidth.toInt() else itemWidth.toInt()
                if (cardView.layoutParams.width != targetWidth) {
                    ValueAnimator.ofInt(cardView.layoutParams.width, targetWidth).apply {
                        duration = 300L
                        addUpdateListener {
                            cardView.layoutParams.width = it.animatedValue as Int
                            cardView.requestLayout()
                        }
                        start()
                    }
                }
                if (i == currentItemIndex && !isSettingWallpaper) {
                    addIconFrameToCenter(cardView)
                }
            }
        }
    }

    companion object {
        private val wallpaperApplyScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
