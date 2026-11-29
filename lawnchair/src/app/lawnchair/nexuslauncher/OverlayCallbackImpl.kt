package app.lawnchair.nexuslauncher

import android.app.Activity
import android.content.Context
import android.os.Bundle
import app.lawnchair.FeedBridge
import app.lawnchair.LawnchairLauncher
import app.lawnchair.feed.InAppFeedMode
import app.lawnchair.feed.InAppFeedOverlay
import app.lawnchair.preferences.PreferenceManager
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import com.android.launcher3.Launcher
import com.android.launcher3.LauncherPrefs
import com.android.systemui.plugins.shared.LauncherOverlayManager
import com.android.systemui.plugins.shared.LauncherOverlayManager.LauncherOverlay
import com.android.systemui.plugins.shared.LauncherOverlayManager.LauncherOverlayCallbacks
import com.google.android.libraries.launcherclient.ISerializableScrollCallback
import com.google.android.libraries.launcherclient.LauncherClient
import com.google.android.libraries.launcherclient.LauncherClientCallbacks
import com.google.android.libraries.launcherclient.LauncherClientService
import com.google.android.libraries.launcherclient.StaticInteger

/**
 * Implements [LauncherOverlay] and passes all the corresponding events to [LauncherClient],
 * see [LauncherClientService.setClient], or falls back to [InAppFeedOverlay] for built-in news
 * and quick-launch providers.
 *
 * Implements [LauncherClientCallbacks] and sends all the corresponding callbacks to [Launcher].
 */
class OverlayCallbackImpl(private val mLauncher: LawnchairLauncher) :
    LauncherOverlay,
    LauncherClientCallbacks,
    LauncherOverlayManager,
    ISerializableScrollCallback {
    private val mClient: LauncherClient
    private val mInAppOverlay = InAppFeedOverlay(mLauncher)
    private var mUsingInAppOverlay = false
    private var mEnableFeed: Boolean
    private var mAttachedToWindow = false
    private var mFlagsChanged = false
    private var mLauncherOverlayCallbacks: LauncherOverlayCallbacks? = null
    private var mWasOverlayAttached = false
    private var mFlags = 0

    init {
        val prefs = PreferenceManager2.getInstance(mLauncher)
        mEnableFeed = prefs.enableFeed.firstCached()
        mClient = LauncherClient(
            mLauncher,
            this,
            StaticInteger((if (mEnableFeed) 1 else 0) or 2 or 4 or 8),
        )
    }

    private fun resolveInAppMode(): InAppFeedMode? {
        val provider = PreferenceManager.getInstance(mLauncher).feedProvider.get()
        return when (provider) {
            FeedBridge.PROVIDER_BUILTIN_NEWS -> InAppFeedMode.NEWS_READER

            FeedBridge.PROVIDER_BRAVE -> InAppFeedMode.QUICK_BRAVE

            FeedBridge.PROVIDER_GOOGLE_DISCOVER -> InAppFeedMode.QUICK_GOOGLE

            else -> {
                val bridge = FeedBridge.getInstance(mLauncher)
                if (bridge.resolveBridge(provider) != null) {
                    null
                } else {
                    InAppFeedMode.NEWS_READER
                }
            }
        }
    }

    private fun syncOverlayMode(enable: Boolean) {
        mEnableFeed = enable
        if (!enable) {
            mUsingInAppOverlay = false
            mInAppOverlay.detach()
            mClient.setEnableFeed(false)
            mWasOverlayAttached = false
            mLauncher.setLauncherOverlay(null)
            return
        }
        val inAppMode = resolveInAppMode()
        if (inAppMode != null) {
            mUsingInAppOverlay = true
            mClient.setEnableFeed(false)
            mWasOverlayAttached = false
            mInAppOverlay.setMode(inAppMode)
            if (mAttachedToWindow) {
                mInAppOverlay.attach()
            }
            mLauncher.setLauncherOverlay(mInAppOverlay)
        } else {
            mUsingInAppOverlay = false
            mInAppOverlay.detach()
            mClient.setEnableFeed(true)
            mClient.reconnect()
        }
    }

    fun reconnect() {
        syncOverlayMode(mEnableFeed)
    }

    fun setEnableFeed(enable: Boolean) {
        syncOverlayMode(enable)
    }

    fun canHandleBack(): Boolean = mUsingInAppOverlay && mInAppOverlay.isVisible

    fun handleBackPressed(): Boolean = mUsingInAppOverlay && mInAppOverlay.handleBackPressed()

    override fun onDeviceProvideChanged() {
        if (!mUsingInAppOverlay) {
            mClient.redraw()
        }
    }

    override fun onAttachedToWindow() {
        mAttachedToWindow = true
        mClient.onAttachedToWindow()
        syncOverlayMode(mEnableFeed)
    }

    override fun onDetachedFromWindow() {
        mAttachedToWindow = false
        mInAppOverlay.detach()
        mClient.onDetachedFromWindow()
    }

    override fun openOverlay() {
        if (mUsingInAppOverlay) {
            mInAppOverlay.openOverlay(true)
        } else {
            mClient.showOverlay(true)
        }
    }

    override fun hideOverlay(animate: Boolean) {
        if (mUsingInAppOverlay) {
            mInAppOverlay.hideOverlay(animate)
        } else {
            mClient.hideOverlay(animate)
        }
    }

    override fun hideOverlay(duration: Int) {
        if (mUsingInAppOverlay) {
            mInAppOverlay.hideOverlay(duration)
        } else {
            mClient.hideOverlay(duration)
        }
    }

    fun onActivityCreated(activity: Activity, bundle: Bundle?) = Unit

    override fun onActivityStarted() {
        if (!mUsingInAppOverlay) {
            mClient.onStart()
        }
    }

    override fun onActivityResumed() {
        if (!mUsingInAppOverlay) {
            mClient.onResume()
        }
    }

    override fun onActivityPaused() {
        if (!mUsingInAppOverlay) {
            mClient.onPause()
        }
    }

    override fun onActivityStopped() {
        if (!mUsingInAppOverlay) {
            mClient.onStop()
        }
    }

    fun onActivitySaveInstanceState(activity: Activity, bundle: Bundle) = Unit

    override fun onActivityDestroyed() {
        mInAppOverlay.detach()
        mClient.onDestroy()
    }

    override fun onOverlayScrollChanged(progress: Float) {
        mLauncherOverlayCallbacks?.onOverlayScrollChanged(progress)
    }

    override fun onServiceStateChanged(overlayAttached: Boolean, hotwordActive: Boolean) {
        onServiceStateChanged(overlayAttached)
    }

    override fun onServiceStateChanged(overlayAttached: Boolean) {
        if (mUsingInAppOverlay) return
        if (overlayAttached != mWasOverlayAttached) {
            mWasOverlayAttached = overlayAttached
            mLauncher.setLauncherOverlay(if (overlayAttached) this else null)
        }
    }

    override fun onScrollInteractionBegin() {
        if (mUsingInAppOverlay) {
            mInAppOverlay.onScrollInteractionBegin()
        } else {
            mClient.startScroll()
        }
    }

    override fun onScrollInteractionEnd() {
        if (mUsingInAppOverlay) {
            mInAppOverlay.onScrollInteractionEnd()
        } else {
            mClient.endScroll()
        }
    }

    override fun onScrollChange(progress: Float, rtl: Boolean) {
        if (mUsingInAppOverlay) {
            mInAppOverlay.onScrollChange(progress, rtl)
        } else {
            mClient.setScroll(progress)
        }
    }

    override fun setOverlayCallbacks(callbacks: LauncherOverlayCallbacks?) {
        mLauncherOverlayCallbacks = callbacks
        mInAppOverlay.setOverlayCallbacks(callbacks)
    }

    override fun setPersistentFlags(flags: Int) {
        val newFlags = flags and (8 or 16)
        if (newFlags != mFlags) {
            mFlagsChanged = true
            mFlags = newFlags
            LauncherPrefs.getDevicePrefs(mLauncher).edit().putInt(PREF_PERSIST_FLAGS, newFlags).apply()
        }
    }

    companion object {
        private const val PREF_PERSIST_FLAGS = "pref_persistent_flags"

        fun minusOneAvailable(context: Context): Boolean = true
    }
}
