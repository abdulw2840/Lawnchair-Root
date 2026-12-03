package app.lawnchair.views

import android.content.Context
import android.graphics.Color
import android.graphics.Picture
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.RectF
import android.util.AttributeSet
import android.util.Log
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver.OnGlobalLayoutListener
import app.lawnchair.LawnchairLauncher
import app.lawnchair.launcher
import app.lawnchair.workspace.LaunchSourceResolver
import app.lawnchair.workspace.TransitionDiagnostics
import com.android.launcher3.AbstractFloatingView
import com.android.launcher3.GestureNavContract
import com.android.launcher3.Insettable
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.android.launcher3.folder.FolderIcon
import com.android.launcher3.icons.BitmapInfo
import com.android.launcher3.model.data.ItemInfo
import com.android.launcher3.model.data.ItemInfoWithIcon
import com.android.launcher3.util.Executors
import com.android.launcher3.util.Themes
import com.android.launcher3.util.window.RefreshRateTracker.Companion.getSingleFrameMs
import com.android.launcher3.views.FloatingIconView.getLocationBoundsForView
import com.android.launcher3.views.FloatingIconViewCompanion.setPropertiesVisible
import kotlin.math.roundToInt

/**
 * Displays a hardware Surface holding the closing app's target icon (including 2x2 Large Folder
 * direct-launch slots) and passes its position and [android.view.SurfaceControl] to [GestureNavContract].
 */
class LawnchairFloatingSurfaceView @JvmOverloads constructor(
    context: Context?,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : AbstractFloatingView(context, attrs, defStyleAttr),
    OnGlobalLayoutListener,
    Insettable,
    SurfaceHolder.Callback2 {

    private val mTmpPosition = RectF()
    private val mLauncher: LawnchairLauncher = context!!.launcher
    private val mIconPosition = RectF()
    private val mIconBounds = Rect()
    private val mPicture = Picture()
    private val mRemoveViewRunnable = Runnable { removeViewFromParentAndRecycle() }
    private val mAutoCloseRunnable = Runnable {
        if (mIsOpen) {
            close(false)
        }
    }

    private val mSurfaceView: SurfaceView = SurfaceView(context)

    private var mIcon: View? = null
    private var mTargetItemInfo: ItemInfo? = null
    private var mContract: GestureNavContract? = null

    init {
        mSurfaceView.setZOrderOnTop(true)
        mSurfaceView.holder.setFormat(PixelFormat.TRANSLUCENT)
        mSurfaceView.holder.addCallback(this)

        mIsOpen = true
        addView(mSurfaceView)
    }

    override fun handleClose(animate: Boolean) {
        Executors.MAIN_EXECUTOR.handler.removeCallbacks(mAutoCloseRunnable)
        setCurrentIconVisible(true)
        mContract = null
        mIcon = null
        mTargetItemInfo = null
        mIsOpen = false
        mIconPosition.setEmpty()

        // Remove & recycle after a single frame so the underlying icon swaps cleanly without flicker.
        Executors.MAIN_EXECUTOR.handler.removeCallbacks(mRemoveViewRunnable)
        Executors.MAIN_EXECUTOR.handler.postDelayed(
            mRemoveViewRunnable,
            mLauncher.getSingleFrameMs().toLong(),
        )
    }

    private fun removeViewFromParentAndRecycle() {
        runCatching {
            mPicture.beginRecording(1, 1)
            mPicture.endRecording()
        }
        val currentParent = parent as? ViewGroup
        if (currentParent != null) {
            currentParent.removeView(this)
        }
        if (parent == null && !mIsOpen) {
            mLauncher.viewCache.recycleView(R.layout.floating_surface_view, this)
        }
    }

    private fun removeViewImmediate() {
        Executors.MAIN_EXECUTOR.handler.removeCallbacks(mAutoCloseRunnable)
        Executors.MAIN_EXECUTOR.handler.removeCallbacks(mRemoveViewRunnable)
        removeViewFromParentAndRecycle()
    }

    override fun isOfType(type: Int): Boolean {
        return (type and TYPE_ICON_SURFACE) != 0
    }

    override fun canInterceptEventsInSystemGestureRegion(): Boolean = true

    override fun onControllerInterceptTouchEvent(ev: MotionEvent?): Boolean {
        close(false)
        removeViewImmediate()
        return false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        close(false)
        removeViewImmediate()
        return false
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnGlobalLayoutListener(this)
        Executors.MAIN_EXECUTOR.handler.removeCallbacks(mAutoCloseRunnable)
        Executors.MAIN_EXECUTOR.handler.postDelayed(mAutoCloseRunnable, AUTO_CLOSE_TIMEOUT_MS)
        updateIconLocation()
    }

    override fun onDetachedFromWindow() {
        Executors.MAIN_EXECUTOR.handler.removeCallbacks(mAutoCloseRunnable)
        viewTreeObserver.removeOnGlobalLayoutListener(this)
        setCurrentIconVisible(true)
        super.onDetachedFromWindow()
    }

    override fun onGlobalLayout() {
        updateIconLocation()
    }

    override fun setInsets(insets: Rect?) {}

    private fun getIcon(): View? {
        val contract = mContract ?: return null
        return mLauncher.getFirstHomeElementForAppClose(
            contract.stableViewInfo,
            contract.componentName.packageName,
            contract.user,
        )
    }

    private fun updateIconLocation() {
        val contract = mContract ?: return
        val icon = getIcon()
        val targetItem = if (icon is FolderIcon) {
            LaunchSourceResolver.findClosingItemInFolder(
                icon,
                contract.stableViewInfo,
                contract.componentName.packageName,
                contract.user,
            )
        } else {
            null
        }

        val iconChanged = mIcon !== icon || mTargetItemInfo !== targetItem
        if (iconChanged) {
            setCurrentIconVisible(true)
            mIcon = icon
            mTargetItemInfo = targetItem
            setCurrentIconVisible(false)
        }

        if (icon != null && icon.isAttachedToWindow && icon.width > 0 && icon.height > 0) {
            val resolvedFolderSlot = targetItem != null &&
                LaunchSourceResolver.resolveBoundsInDragLayer(
                    mLauncher,
                    icon,
                    targetItem,
                    isOpening = false,
                    outRect = mTmpPosition,
                    outViewBounds = mIconBounds,
                )
            if (!resolvedFolderSlot) {
                getLocationBoundsForView(mLauncher, icon, false, mTmpPosition, mIconBounds)
            }

            if (!mTmpPosition.isEmpty && mTmpPosition != mIconPosition) {
                mIconPosition.set(mTmpPosition)
                val lp = (mSurfaceView.layoutParams as? LayoutParams)
                    ?: LayoutParams(0, 0)
                lp.width = mIconPosition.width().roundToInt().coerceAtLeast(1)
                lp.height = mIconPosition.height().roundToInt().coerceAtLeast(1)
                lp.leftMargin = mIconPosition.left.roundToInt()
                lp.topMargin = mIconPosition.top.roundToInt()
                mSurfaceView.layoutParams = lp
                mSurfaceView.requestLayout()
            }
        } else if (icon == null) {
            mIconPosition.set(0f, 0f, 0f, 0f)
        }

        if (mIcon != null && (iconChanged || !mIconBounds.isEmpty) && !mIconBounds.isEmpty) {
            recordIconPicture()
            drawOnSurface()
        }

        if (!mIconPosition.isEmpty) {
            sendIconInfo()
        }
    }

    private fun recordIconPicture() {
        val icon = mIcon ?: return
        val w = mIconBounds.width().coerceAtLeast(1)
        val h = mIconBounds.height().coerceAtLeast(1)
        setCurrentIconVisible(true)
        try {
            val c = mPicture.beginRecording(w, h)
            val targetItem = mTargetItemInfo
            if (icon is FolderIcon && targetItem != null) {
                val useTheme = Themes.isThemedIconEnabled(mLauncher)
                val drawablePair = Utilities.getFullDrawable(mLauncher, targetItem, w, h, useTheme)
                val drawable = drawablePair?.first
                if (drawable != null) {
                    drawable.setBounds(0, 0, w, h)
                    drawable.draw(c)
                    drawablePair.second?.let { badge ->
                        badge.setBounds(0, 0, w, h)
                        badge.draw(c)
                    }
                    return
                }
                if (targetItem is ItemInfoWithIcon) {
                    val flags = if (useTheme) BitmapInfo.FLAG_THEMED else 0
                    val themedDrawable = targetItem.newIcon(mLauncher, flags)
                    themedDrawable.setBounds(0, 0, w, h)
                    themedDrawable.draw(c)
                    return
                }
            }
            c.translate(-mIconBounds.left.toFloat(), -mIconBounds.top.toFloat())
            icon.draw(c)
        } catch (t: Throwable) {
            Log.e(TAG, "recordIconPicture failed", t)
        } finally {
            runCatching { mPicture.endRecording() }
            setCurrentIconVisible(false)
        }
    }

    private fun sendIconInfo() {
        val contract = mContract ?: return
        if (mIconPosition.isEmpty) return
        if (Utilities.ATLEAST_Q) {
            contract.sendEndPosition(mIconPosition, mLauncher, mSurfaceView.surfaceControl)
        } else {
            contract.sendEndPosition(mIconPosition, mLauncher, null)
        }
    }

    override fun surfaceCreated(surfaceHolder: SurfaceHolder) {
        drawOnSurface()
        sendIconInfo()
    }

    override fun surfaceChanged(
        surfaceHolder: SurfaceHolder,
        format: Int,
        width: Int,
        height: Int,
    ) {
        drawOnSurface()
    }

    override fun surfaceDestroyed(surfaceHolder: SurfaceHolder) {}

    override fun surfaceRedrawNeeded(surfaceHolder: SurfaceHolder) {
        drawOnSurface()
    }

    private fun drawOnSurface() {
        val surfaceHolder = mSurfaceView.holder
        if (!surfaceHolder.surface.isValid) return
        val c = runCatching { surfaceHolder.lockHardwareCanvas() }.getOrNull() ?: return
        try {
            c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            mPicture.draw(c)
        } finally {
            runCatching { surfaceHolder.unlockCanvasAndPost(c) }
        }
    }

    private fun setCurrentIconVisible(isVisible: Boolean) {
        val icon = mIcon ?: return
        val targetItem = mTargetItemInfo
        if (icon is FolderIcon && targetItem != null) {
            icon.setHiddenDirectSlotItem(if (isVisible) null else targetItem)
        } else {
            setPropertiesVisible(icon, isVisible)
        }
    }

    companion object {
        private const val TAG = "LawnchairFloatingSurface"
        private const val AUTO_CLOSE_TIMEOUT_MS = 750L

        /**
         * Shows the surfaceView for the provided [GestureNavContract].
         */
        @JvmStatic
        fun show(launcher: LawnchairLauncher, contract: GestureNavContract?) {
            if (contract == null || launcher.isDestroyed) return
            val view: LawnchairFloatingSurfaceView = launcher.viewCache.getView(
                R.layout.floating_surface_view,
                launcher,
                launcher.dragLayer,
            )
            view.removeViewImmediate()
            view.mContract = contract
            view.mIcon = null
            view.mTargetItemInfo = null
            view.mIconPosition.setEmpty()
            view.mIsOpen = true

            TransitionDiagnostics.logRecovery(
                launcher,
                action = "gncSurfaceShow",
                detail = "pkg=${contract.componentName.packageName}",
            )
            launcher.dragLayer.addView(view)
        }
    }
}
