package app.lawnchair.feed

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lawnchair.LawnchairLauncher
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.asState
import app.lawnchair.ui.preferences.PreferenceActivity
import app.lawnchair.ui.preferences.navigation.HomeScreen
import app.lawnchair.ui.theme.LawnchairTheme
import app.lawnchair.util.ProvideLifecycleState
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.android.systemui.plugins.shared.LauncherOverlayManager.LauncherOverlay
import com.android.systemui.plugins.shared.LauncherOverlayManager.LauncherOverlayCallbacks
import kotlin.math.abs
import kotlinx.coroutines.launch

enum class InAppFeedMode {
    NEWS_READER,
    QUICK_BRAVE,
    QUICK_GOOGLE,
}

class InAppFeedOverlay(
    private val launcher: LawnchairLauncher,
) : LauncherOverlay {

    private var callbacks: LauncherOverlayCallbacks? = null
    private var container: FeedContainerLayout? = null
    private var attached = false
    private var progressState by mutableFloatStateOf(0f)
    private var modeState by mutableStateOf(InAppFeedMode.NEWS_READER)
    private var animator: ValueAnimator? = null
    private var lastFlingVelocity = 0f
    private var isDragging = false

    val isVisible: Boolean
        get() = progressState > 0f

    fun setMode(mode: InAppFeedMode) {
        if (modeState != mode) {
            modeState = mode
            if (progressState > 0f) {
                setProgress(0f)
            }
        }
    }

    fun attach() {
        if (attached) return
        attached = true
        ensureView()
    }

    fun detach() {
        if (!attached) return
        attached = false
        animator?.cancel()
        animator = null
        setProgress(0f)
        val view = container ?: return
        (view.parent as? ViewGroup)?.removeView(view)
        container = null
    }

    fun handleBackPressed(): Boolean {
        if (progressState <= 0f) return false
        hideOverlay(animate = true)
        return true
    }

    fun openOverlay(animate: Boolean) {
        if (!attached) attach()
        if (modeState != InAppFeedMode.NEWS_READER) {
            launchQuickTarget()
            return
        }
        if (animate) {
            animateTo(1f)
        } else {
            setProgress(1f)
        }
    }

    fun hideOverlay(animate: Boolean) {
        animator?.cancel()
        if (progressState <= 0f) return
        if (animate) {
            animateTo(0f)
        } else {
            setProgress(0f)
        }
    }

    fun hideOverlay(duration: Int) {
        animator?.cancel()
        if (progressState <= 0f) return
        if (duration <= 0) {
            setProgress(0f)
        } else {
            animateTo(0f, duration.toLong())
        }
    }

    override fun setOverlayCallbacks(cb: LauncherOverlayCallbacks?) {
        callbacks = cb
        cb?.onOverlayScrollChanged(progressState)
    }

    override fun onFlingVelocity(velocity: Float) {
        lastFlingVelocity = velocity
    }

    override fun onScrollInteractionBegin() {
        animator?.cancel()
        isDragging = true
        lastFlingVelocity = 0f
        if (!attached) attach()
        ensureView()
    }

    override fun onScrollInteractionEnd() {
        isDragging = false
        val flingOpen = lastFlingVelocity > FLING_VELOCITY_THRESHOLD
        if (modeState != InAppFeedMode.NEWS_READER) {
            if (progressState >= QUICK_LAUNCH_THRESHOLD || flingOpen) {
                launchQuickTarget()
            }
            animateTo(0f, QUICK_SETTLE_MS)
            return
        }
        if (progressState >= OPEN_THRESHOLD || flingOpen) {
            animateTo(1f)
        } else {
            animateTo(0f)
        }
    }

    override fun onScrollChange(progress: Float, rtl: Boolean) {
        setProgress(progress.coerceIn(0f, 1f))
    }

    override fun onOverlayMotionEvent(ev: MotionEvent, scrollProgress: Float) {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> onScrollInteractionBegin()

            MotionEvent.ACTION_MOVE -> {
                if (!isDragging) onScrollInteractionBegin()
                setProgress(scrollProgress.coerceIn(0f, 1f))
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isDragging) {
                    setProgress(scrollProgress.coerceIn(0f, 1f))
                    onScrollInteractionEnd()
                }
            }
        }
    }

    private fun launchQuickTarget() {
        when (modeState) {
            InAppFeedMode.QUICK_BRAVE -> {
                NewsFeedRepository.openApp(
                    launcher,
                    NewsFeedRepository.BRAVE_PACKAGE,
                    "Brave",
                )
            }

            InAppFeedMode.QUICK_GOOGLE -> {
                NewsFeedRepository.openApp(
                    launcher,
                    NewsFeedRepository.GOOGLE_APP_PACKAGE,
                    "Google",
                )
            }

            InAppFeedMode.NEWS_READER -> Unit
        }
    }

    private fun ensureView(): FeedContainerLayout? {
        container?.let { existing ->
            if (existing.parent != null) return existing
        }
        val contentParent = launcher.rootView.parent as? ViewGroup ?: return null
        val view = FeedContainerLayout(launcher).apply {
            visibility = View.GONE
            isClickable = false
            isFocusable = false
        }
        view.addView(
            ComposeView(launcher).apply {
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
                setContent {
                    LawnchairTheme {
                        ProvideLifecycleState {
                            InAppFeedOverlayContent(
                                launcher = launcher,
                                mode = modeState,
                                progress = progressState,
                                onClose = { hideOverlay(animate = true) },
                                onOpenSettings = {
                                    hideOverlay(animate = false)
                                    launcher.startActivity(
                                        PreferenceActivity.createIntent(launcher, HomeScreen),
                                    )
                                },
                            )
                        }
                    }
                }
            },
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        contentParent.addView(
            view,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        container = view
        updateContainerTransform(progressState)
        return view
    }

    private fun animateTo(target: Float, durationMs: Long = ANIM_DURATION_MS) {
        animator?.cancel()
        val start = progressState
        if (abs(start - target) < 0.001f) {
            setProgress(target)
            return
        }
        animator = ValueAnimator.ofFloat(start, target).apply {
            duration = durationMs
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                setProgress(anim.animatedValue as Float)
            }
            addListener(
                object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        animator = null
                    }
                },
            )
            start()
        }
    }

    private fun setProgress(raw: Float) {
        val clamped = raw.coerceIn(0f, 1f)
        progressState = clamped
        updateContainerTransform(clamped)
        callbacks?.onOverlayScrollChanged(clamped)
    }

    private fun updateContainerTransform(progress: Float) {
        val view = container ?: return
        val visible = progress > 0.001f
        if (visible && view.visibility != View.VISIBLE) {
            view.visibility = View.VISIBLE
        } else if (!visible && view.visibility != View.GONE) {
            view.visibility = View.GONE
        }
        val interactive = modeState == InAppFeedMode.NEWS_READER && progress >= 0.99f
        view.isClickable = interactive
        view.isFocusable = interactive

        if (modeState == InAppFeedMode.NEWS_READER) {
            val width = view.width.takeIf { it > 0 } ?: launcher.resources.displayMetrics.widthPixels
            val rtl = Utilities.isRtl(launcher.resources)
            val sign = if (rtl) 1f else -1f
            view.translationX = (1f - progress) * width * sign
            view.alpha = 1f
        } else {
            view.translationX = 0f
            view.alpha = (progress * 2.5f).coerceIn(0f, 1f)
        }
    }

    private inner class FeedContainerLayout(context: Context) : FrameLayout(context) {
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private var downX = 0f
        private var downY = 0f
        private var draggingClose = false
        private var velocityTracker: VelocityTracker? = null

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            updateContainerTransform(progressState)
        }

        override fun onDetachedFromWindow() {
            velocityTracker?.recycle()
            velocityTracker = null
            super.onDetachedFromWindow()
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            if (modeState != InAppFeedMode.NEWS_READER || progressState < 0.99f) {
                return false
            }
            val rtl = Utilities.isRtl(resources)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    downY = ev.rawY
                    draggingClose = false
                    velocityTracker?.recycle()
                    velocityTracker = VelocityTracker.obtain().apply { addMovement(ev) }
                }

                MotionEvent.ACTION_MOVE -> {
                    velocityTracker?.addMovement(ev)
                    val dx = ev.rawX - downX
                    val dy = ev.rawY - downY
                    val isDismissDirection = if (rtl) dx > touchSlop else dx < -touchSlop
                    if (isDismissDirection && abs(dx) > abs(dy) * 1.3f) {
                        draggingClose = true
                        animator?.cancel()
                        return true
                    }
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    draggingClose = false
                    velocityTracker?.recycle()
                    velocityTracker = null
                }
            }
            return false
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (modeState != InAppFeedMode.NEWS_READER) return false
            if (!draggingClose && progressState < 0.99f) return false
            val rtl = Utilities.isRtl(resources)
            val widthPx = width.coerceAtLeast(1).toFloat()
            velocityTracker?.addMovement(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val closeDelta = if (rtl) dx else -dx
                    val newProgress = (1f - (closeDelta / widthPx)).coerceIn(0f, 1f)
                    setProgress(newProgress)
                    return true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    velocityTracker?.computeCurrentVelocity(1000)
                    val vx = velocityTracker?.xVelocity ?: 0f
                    velocityTracker?.recycle()
                    velocityTracker = null
                    draggingClose = false
                    val flingClose = if (rtl) vx > 700f else vx < -700f
                    if (flingClose || progressState < 0.72f) {
                        animateTo(0f)
                    } else {
                        animateTo(1f)
                    }
                    return true
                }
            }
            return true
        }
    }

    companion object {
        private const val OPEN_THRESHOLD = 0.30f
        private const val QUICK_LAUNCH_THRESHOLD = 0.25f
        private const val FLING_VELOCITY_THRESHOLD = 600f
        private const val ANIM_DURATION_MS = 240L
        private const val QUICK_SETTLE_MS = 160L
    }
}

@Composable
private fun InAppFeedOverlayContent(
    launcher: LawnchairLauncher,
    mode: InAppFeedMode,
    progress: Float,
    onClose: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    if (mode != InAppFeedMode.NEWS_READER) {
        QuickPullPill(
            mode = mode,
            progress = progress,
        )
        return
    }

    val prefs2 = remember(launcher) { PreferenceManager2.getInstance(launcher) }
    val scope = rememberCoroutineScope()
    val sourceId by prefs2.newsFeedSource.asState()
    val customUrl by prefs2.newsFeedCustomUrl.asState()
    val preferBrave by prefs2.newsFeedOpenInBrave.asState()
    val braveInstalled = remember(launcher) {
        NewsFeedRepository.isPackageInstalled(launcher, NewsFeedRepository.BRAVE_PACKAGE)
    }

    val source = remember(sourceId) { NewsSource.fromId(sourceId) }
    val feedUrl = remember(sourceId, customUrl) {
        NewsFeedRepository.resolveFeedUrl(sourceId, customUrl)
    }

    var articles by remember { mutableStateOf<List<NewsArticle>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }
    var hasError by remember { mutableStateOf(false) }
    var refreshNonce by remember { mutableIntStateOf(0) }
    var showSourceMenu by remember { mutableStateOf(false) }

    val activeVisible = progress > 0.05f
    LaunchedEffect(activeVisible, feedUrl, refreshNonce) {
        if (!activeVisible || feedUrl.isEmpty()) {
            if (activeVisible && feedUrl.isEmpty()) {
                articles = emptyList()
                hasError = true
                isLoading = false
            }
            return@LaunchedEffect
        }
        isLoading = true
        hasError = false
        val result = NewsFeedRepository.loadArticles(
            feedUrl = feedUrl,
            forceRefresh = refreshNonce > 0,
        )
        result
            .onSuccess { list ->
                articles = list
                hasError = list.isEmpty()
            }
            .onFailure {
                if (articles.isEmpty()) {
                    hasError = true
                }
            }
        isLoading = false
    }

    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Box {
                    AssistChip(
                        onClick = { showSourceMenu = true },
                        label = {
                            Text(
                                text = stringResource(id = source.labelRes),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        trailingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                    )
                    DropdownMenu(
                        expanded = showSourceMenu,
                        onDismissRequest = { showSourceMenu = false },
                    ) {
                        NewsSource.entries.forEach { candidate ->
                            DropdownMenuItem(
                                text = { Text(stringResource(id = candidate.labelRes)) },
                                trailingIcon = if (candidate == source) {
                                    {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = null,
                                        )
                                    }
                                } else {
                                    null
                                },
                                onClick = {
                                    showSourceMenu = false
                                    scope.launch {
                                        prefs2.newsFeedSource.set(candidate.id)
                                    }
                                    refreshNonce++
                                },
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.weight(1f))
                if (braveInstalled) {
                    IconButton(
                        onClick = {
                            NewsFeedRepository.openApp(
                                launcher,
                                NewsFeedRepository.BRAVE_PACKAGE,
                                "Brave",
                            )
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.OpenInBrowser,
                            contentDescription = stringResource(id = R.string.feed_provider_brave),
                        )
                    }
                }
                IconButton(onClick = { refreshNonce++ }) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(id = R.string.feed_refresh),
                    )
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(
                        imageVector = Icons.Rounded.Settings,
                        contentDescription = stringResource(id = R.string.settings_button_text),
                    )
                }
                IconButton(onClick = onClose) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(id = android.R.string.cancel),
                    )
                }
            }

            AnimatedVisibility(visible = isLoading && articles.isEmpty()) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp))
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = stringResource(id = R.string.feed_loading),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (!isLoading && hasError && articles.isEmpty()) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = stringResource(id = R.string.feed_empty_or_error),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Button(onClick = { refreshNonce++ }) {
                            Text(text = stringResource(id = R.string.feed_retry))
                        }
                    }
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(articles, key = { it.url }) { article ->
                        FeedArticleCard(
                            article = article,
                            onClick = {
                                NewsFeedRepository.openArticleUrl(
                                    context = launcher,
                                    rawUrl = article.url,
                                    preferBrave = preferBrave,
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FeedArticleCard(
    article: NewsArticle,
    onClick: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            val meta = listOf(article.source, article.publishedLabel)
                .filter { it.isNotBlank() }
                .joinToString(" • ")
            if (meta.isNotEmpty()) {
                Text(
                    text = meta,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(6.dp))
            }
            Text(
                text = article.title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun QuickPullPill(
    mode: InAppFeedMode,
    progress: Float,
) {
    if (progress <= 0.01f) return
    val appName = if (mode == InAppFeedMode.QUICK_BRAVE) "Brave" else "Google"
    Box(
        contentAlignment = Alignment.CenterStart,
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            tonalElevation = 6.dp,
            modifier = Modifier.padding(start = (progress * 48f).coerceAtMost(48f).dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.OpenInBrowser,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(id = R.string.feed_release_to_open, appName),
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.Unspecified,
                )
            }
        }
    }
}
