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
import android.widget.Toast
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Newspaper
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lawnchair.LawnchairLauncher
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.asState
import app.lawnchair.ui.placeholder.PlaceholderHighlight
import app.lawnchair.ui.placeholder.fade
import app.lawnchair.ui.placeholder.placeholder
import app.lawnchair.ui.preferences.PreferenceActivity
import app.lawnchair.ui.preferences.navigation.HomeScreen
import app.lawnchair.ui.theme.LawnchairTheme
import app.lawnchair.util.ProvideLifecycleState
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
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
    private var categoryBarBounds: Rect = Rect.Zero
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
                                onCategoryBarBoundsChange = { bounds ->
                                    categoryBarBounds = bounds
                                },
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
        private var startedInCategoryBar = false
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
                    startedInCategoryBar = categoryBarBounds.contains(
                        androidx.compose.ui.geometry.Offset(ev.x, ev.y),
                    )
                    draggingClose = false
                    velocityTracker?.recycle()
                    velocityTracker = VelocityTracker.obtain().apply { addMovement(ev) }
                }

                MotionEvent.ACTION_MOVE -> {
                    if (startedInCategoryBar) return false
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
                    startedInCategoryBar = false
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

private val BraveAccentStart = Color(0xFFFF4D00)
private val BraveAccentEnd = Color(0xFFFF8800)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InAppFeedOverlayContent(
    launcher: LawnchairLauncher,
    mode: InAppFeedMode,
    progress: Float,
    onCategoryBarBoundsChange: (Rect) -> Unit,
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

    var articles by remember { mutableStateOf<List<NewsArticle>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }
    var hasError by remember { mutableStateOf(false) }
    var refreshNonce by remember { mutableIntStateOf(0) }
    var forceRefreshPending by remember { mutableStateOf(false) }
    var loadedCacheKey by remember { mutableStateOf("") }
    var lastHydratedKey by remember { mutableStateOf("") }

    val activeVisible = progress > 0.05f
    LaunchedEffect(activeVisible, sourceId, customUrl, refreshNonce) {
        if (!activeVisible) return@LaunchedEffect
        val force = forceRefreshPending
        forceRefreshPending = false
        val currentKey = "$sourceId:$customUrl"
        if (
            !force &&
            articles.isNotEmpty() &&
            loadedCacheKey == currentKey &&
            NewsFeedRepository.isCacheFreshInMemory(sourceId, customUrl)
        ) {
            return@LaunchedEffect
        }
        isLoading = true
        hasError = false
        val result = NewsFeedRepository.loadArticles(
            context = launcher,
            sourceId = sourceId,
            customUrl = customUrl,
            forceRefresh = force,
        )
        result
            .onSuccess { list ->
                articles = list
                loadedCacheKey = currentKey
                if (force) {
                    lastHydratedKey = ""
                }
                hasError = list.isEmpty()
            }
            .onFailure {
                if (articles.isEmpty()) {
                    hasError = true
                } else {
                    Toast.makeText(
                        launcher,
                        R.string.feed_empty_or_error,
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        isLoading = false
    }

    val articleUrlsKey = remember(articles) { articles.joinToString("|") { it.url } }
    val hydrationKey = "$sourceId:$customUrl:$refreshNonce:$articleUrlsKey"
    LaunchedEffect(activeVisible, hydrationKey) {
        if (!activeVisible || articles.isEmpty() || lastHydratedKey == hydrationKey) {
            return@LaunchedEffect
        }
        lastHydratedKey = hydrationKey
        val hydrated = NewsFeedRepository.hydrateMissingThumbnails(
            context = launcher,
            sourceId = sourceId,
            customUrl = customUrl,
            articles = articles,
        )
        if (hydrated.isNotEmpty()) {
            articles = articles.map { item ->
                val img = hydrated[item.url]
                if (img != null && item.imageUrl == null) item.copy(imageUrl = img) else item
            }
        }
    }

    val triggerRefresh: () -> Unit = {
        forceRefreshPending = true
        refreshNonce++
    }

    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.93f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            BraveFeedHeader(
                isLoading = isLoading,
                onRefresh = triggerRefresh,
                onOpenSettings = onOpenSettings,
                onClose = onClose,
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp),
            ) {
                if (isLoading) {
                    LinearProgressIndicator(
                        color = BraveAccentStart,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned { coords ->
                        onCategoryBarBoundsChange(coords.boundsInRoot())
                    },
            ) {
                items(NewsSource.entries, key = { it.id }) { candidate ->
                    val selected = candidate.id == sourceId
                    FilterChip(
                        selected = selected,
                        onClick = {
                            if (candidate.id != sourceId) {
                                scope.launch { prefs2.newsFeedSource.set(candidate.id) }
                            } else {
                                triggerRefresh()
                            }
                        },
                        label = {
                            Text(
                                text = stringResource(id = candidate.labelRes),
                                maxLines = 1,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        },
                        shape = CircleShape,
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = BraveAccentStart.copy(alpha = 0.16f),
                            selectedLabelColor = MaterialTheme.colorScheme.onSurface,
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = selected,
                            selectedBorderColor = BraveAccentStart.copy(alpha = 0.65f),
                        ),
                    )
                }
            }

            PullToRefreshBox(
                isRefreshing = isLoading,
                onRefresh = triggerRefresh,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                when {
                    isLoading && articles.isEmpty() -> {
                        LoadingSkeletonList()
                    }

                    !isLoading && hasError && articles.isEmpty() -> {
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
                                Button(onClick = triggerRefresh) {
                                    Text(text = stringResource(id = R.string.feed_retry))
                                }
                            }
                        }
                    }

                    else -> {
                        LazyColumn(
                            contentPadding = PaddingValues(
                                start = 14.dp,
                                end = 14.dp,
                                top = 6.dp,
                                bottom = 20.dp,
                            ),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            itemsIndexed(
                                items = articles,
                                key = { _, item -> item.url },
                            ) { index, article ->
                                val showAsHero = article.imageUrl != null &&
                                    (index == 0 || index % 6 == 0)
                                val onClick = {
                                    NewsFeedRepository.openArticleUrl(
                                        context = launcher,
                                        rawUrl = article.url,
                                        preferBrave = preferBrave,
                                    )
                                }
                                if (showAsHero) {
                                    HeroNewsCard(article = article, onClick = onClick)
                                } else {
                                    CompactNewsCard(article = article, onClick = onClick)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BraveFeedHeader(
    isLoading: Boolean,
    onRefresh: () -> Unit,
    onOpenSettings: () -> Unit,
    onClose: () -> Unit,
) {
    val rotationTransition = rememberInfiniteTransition(label = "refreshSpin")
    val spinAngle by rotationTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "refreshAngle",
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 6.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(
                    Brush.linearGradient(listOf(BraveAccentStart, BraveAccentEnd)),
                ),
        ) {
            Icon(
                imageVector = Icons.Rounded.Newspaper,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(19.dp),
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(id = R.string.feed_header_title),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
            if (isLoading) {
                Text(
                    text = stringResource(id = R.string.feed_updating),
                    style = MaterialTheme.typography.labelSmall,
                    color = BraveAccentStart,
                    maxLines = 1,
                )
            }
        }
        IconButton(onClick = onRefresh) {
            Icon(
                imageVector = Icons.Rounded.Refresh,
                contentDescription = stringResource(id = R.string.feed_refresh),
                modifier = Modifier.graphicsLayer {
                    rotationZ = if (isLoading) spinAngle else 0f
                },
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
}

@Composable
private fun HeroNewsCard(
    article: NewsArticle,
    onClick: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f),
        ),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f),
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .clickable(onClick = onClick),
    ) {
        Column {
            article.imageUrl?.let { url ->
                ArticleThumbnailImage(
                    imageUrl = url,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f),
                )
            }
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                PublisherMetaRow(article = article)
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = article.title,
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!article.summary.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = article.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactNewsCard(
    article: NewsArticle,
    onClick: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.84f),
        ),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.24f),
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                PublisherMetaRow(article = article)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = article.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!article.imageUrl.isNullOrEmpty()) {
                Spacer(modifier = Modifier.width(12.dp))
                ArticleThumbnailImage(
                    imageUrl = article.imageUrl,
                    modifier = Modifier
                        .size(width = 96.dp, height = 88.dp)
                        .clip(RoundedCornerShape(14.dp)),
                )
            }
        }
    }
}

@Composable
private fun PublisherMetaRow(article: NewsArticle) {
    val context = LocalContext.current
    val faviconUrl = remember(article.domain) { NewsFeedRepository.faviconUrl(article.domain) }
    val initial = article.source.firstOrNull()?.uppercaseChar()?.toString() ?: "N"

    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(18.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
        ) {
            if (faviconUrl != null) {
                SubcomposeAsyncImage(
                    model = remember(faviconUrl) {
                        ImageRequest.Builder(context)
                            .data(faviconUrl)
                            .crossfade(true)
                            .build()
                    },
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                    error = {
                        Text(
                            text = initial,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    },
                )
            } else {
                Text(
                    text = initial,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
        Spacer(modifier = Modifier.width(7.dp))
        Text(
            text = article.source,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (article.publishedLabel.isNotEmpty()) {
            Text(
                text = " • ${article.publishedLabel}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun ArticleThumbnailImage(
    imageUrl: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val request = remember(imageUrl) {
        ImageRequest.Builder(context)
            .data(imageUrl)
            .crossfade(true)
            .build()
    }
    SubcomposeAsyncImage(
        model = request,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainer),
        loading = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .placeholder(
                        visible = true,
                        highlight = PlaceholderHighlight.fade(),
                    ),
            )
        },
        error = {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Newspaper,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.size(28.dp),
                )
            }
        },
    )
}

@Composable
private fun LoadingSkeletonList() {
    LazyColumn(
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(250.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .placeholder(visible = true, highlight = PlaceholderHighlight.fade()),
            )
        }
        items(6) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(106.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .placeholder(visible = true, highlight = PlaceholderHighlight.fade()),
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
