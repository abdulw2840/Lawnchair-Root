package app.lawnchair.feed

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.text.Html
import android.util.AtomicFile
import android.util.Xml
import android.widget.Toast
import androidx.annotation.StringRes
import com.android.launcher3.R
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser

enum class NewsSource(
    val id: String,
    @StringRes val labelRes: Int,
    val urls: List<String>,
) {
    TOP(
        id = "top",
        labelRes = R.string.feed_source_top,
        urls = listOf(
            "https://feeds.bbci.co.uk/news/rss.xml",
            "https://www.theverge.com/rss/index.xml",
            "https://feeds.arstechnica.com/arstechnica/index",
        ),
    ),
    WORLD(
        id = "world",
        labelRes = R.string.feed_source_world,
        urls = listOf("https://feeds.bbci.co.uk/news/world/rss.xml"),
    ),
    TECH(
        id = "tech",
        labelRes = R.string.feed_source_tech,
        urls = listOf(
            "https://www.theverge.com/rss/index.xml",
            "https://feeds.arstechnica.com/arstechnica/index",
        ),
    ),
    SCIENCE(
        id = "science",
        labelRes = R.string.feed_source_science,
        urls = listOf("https://www.sciencedaily.com/rss/all.xml"),
    ),
    GOOGLE_NEWS(
        id = "google",
        labelRes = R.string.feed_source_google,
        urls = listOf("https://news.google.com/rss"),
    ),
    HACKER_NEWS(
        id = "hackernews",
        labelRes = R.string.feed_source_hackernews,
        urls = listOf("https://hnrss.org/frontpage"),
    ),
    CUSTOM(
        id = "custom",
        labelRes = R.string.feed_source_custom,
        urls = emptyList(),
    ),
    ;

    companion object {
        fun fromId(id: String): NewsSource = entries.firstOrNull { it.id == id } ?: TOP
    }
}

data class NewsArticle(
    val title: String,
    val url: String,
    val source: String,
    val publishedLabel: String,
    val publishedEpochMs: Long = 0L,
    val imageUrl: String? = null,
    val domain: String? = null,
    val summary: String? = null,
)

object NewsFeedRepository {
    const val BRAVE_PACKAGE = "com.brave.browser"
    const val GOOGLE_APP_PACKAGE = "com.google.android.googlequicksearchbox"
    private const val CACHE_TTL_MS = 12 * 60 * 60 * 1000L
    private const val CACHE_FILE_NAME = "news_feed_cache.json"
    private const val MAX_ARTICLES = 36
    private const val OG_MAX_BYTES = 32 * 1024

    private data class CachedFeed(
        val articles: List<NewsArticle>,
        val fetchedAtMs: Long,
        val thumbnailsHydrated: Boolean = false,
    )

    private val cache = ConcurrentHashMap<String, CachedFeed>()
    private val diskMutex = Mutex()

    @Volatile
    private var diskLoaded = false
    private val ogImageCache = ConcurrentHashMap<String, String>()
    private val ogNoImage = "__none__"

    private val imgSrcRegex = Regex(
        """<img[^>]+src\s*=\s*["']([^"']+)["']""",
        RegexOption.IGNORE_CASE,
    )
    private val metaTagRegex = Regex(
        """<meta\b[^>]*>""",
        RegexOption.IGNORE_CASE,
    )
    private val attrRegex = Regex(
        """(property|name|content)\s*=\s*["']([^"']*)["']""",
        RegexOption.IGNORE_CASE,
    )

    private val rfc822Patterns = listOf(
        "EEE, dd MMM yyyy HH:mm:ss Z",
        "EEE, dd MMM yyyy HH:mm:ss z",
        "dd MMM yyyy HH:mm:ss Z",
        "yyyy-MM-dd'T'HH:mm:ssXXX",
        "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
        "yyyy-MM-dd'T'HH:mm:ss'Z'",
    )

    fun resolveFeedUrls(sourceId: String, customUrl: String): List<String> {
        val source = NewsSource.fromId(sourceId)
        return if (source == NewsSource.CUSTOM) {
            listOfNotNull(normalizeHttpUrl(customUrl).takeIf { it.isNotEmpty() })
        } else {
            source.urls
        }
    }

    fun cacheKeyFor(sourceId: String, customUrl: String): String {
        val urls = resolveFeedUrls(sourceId, customUrl)
        return "$sourceId:${urls.joinToString("|")}"
    }

    fun isCacheFreshInMemory(sourceId: String, customUrl: String): Boolean {
        val key = cacheKeyFor(sourceId, customUrl)
        val cached = cache[key] ?: return false
        return System.currentTimeMillis() - cached.fetchedAtMs < CACHE_TTL_MS
    }

    suspend fun loadArticles(
        context: Context,
        sourceId: String,
        customUrl: String,
        forceRefresh: Boolean = false,
    ): Result<List<NewsArticle>> = withContext(Dispatchers.IO) {
        val urls = resolveFeedUrls(sourceId, customUrl)
        if (urls.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Feed URL is empty or invalid"))
        }
        ensureDiskCacheLoaded(context)
        val cacheKey = "$sourceId:${urls.joinToString("|")}"
        val now = System.currentTimeMillis()
        val cached = cache[cacheKey]
        if (!forceRefresh && cached != null && now - cached.fetchedAtMs < CACHE_TTL_MS) {
            return@withContext Result.success(refreshRelativeTimes(cached.articles))
        }
        val networkResult = runCatching {
            val combined = coroutineScope {
                urls.map { url ->
                    async {
                        runCatching { fetchAndParse(url) }.getOrDefault(emptyList())
                    }
                }.awaitAll()
            }
            val merged = mergeFeedLists(combined)
            if (merged.isEmpty()) {
                throw IllegalStateException("No articles returned")
            }
            cache[cacheKey] = CachedFeed(
                articles = merged,
                fetchedAtMs = System.currentTimeMillis(),
                thumbnailsHydrated = false,
            )
            persistDiskCache(context)
            merged
        }
        if (networkResult.isFailure && !forceRefresh && cached != null) {
            return@withContext Result.success(refreshRelativeTimes(cached.articles))
        }
        networkResult
    }

    suspend fun hydrateMissingThumbnails(
        context: Context,
        sourceId: String,
        customUrl: String,
        articles: List<NewsArticle>,
    ): Map<String, String> = withContext(Dispatchers.IO) {
        val cacheKey = cacheKeyFor(sourceId, customUrl)
        if (cache[cacheKey]?.thumbnailsHydrated == true) {
            return@withContext emptyMap()
        }
        val candidates = articles
            .filter {
                it.imageUrl == null &&
                    !it.domain.isNullOrEmpty() &&
                    !it.domain.endsWith("news.google.com") &&
                    ogImageCache[it.url] != ogNoImage
            }
            .take(15)
        if (candidates.isEmpty()) {
            markThumbnailsHydrated(context, cacheKey, emptyMap())
            return@withContext emptyMap()
        }

        val semaphore = Semaphore(4)
        val resolved = ConcurrentHashMap<String, String>()
        coroutineScope {
            candidates.map { article ->
                async {
                    val cached = ogImageCache[article.url]
                    if (cached != null) {
                        if (cached != ogNoImage) resolved[article.url] = cached
                        return@async
                    }
                    semaphore.withPermit {
                        val found = fetchOgImage(article.url)
                        if (found != null) {
                            ogImageCache[article.url] = found
                            resolved[article.url] = found
                        } else {
                            ogImageCache[article.url] = ogNoImage
                        }
                    }
                }
            }.awaitAll()
        }
        markThumbnailsHydrated(context, cacheKey, resolved)
        resolved
    }

    private suspend fun markThumbnailsHydrated(
        context: Context,
        cacheKey: String,
        resolvedImages: Map<String, String>,
    ) {
        val entry = cache[cacheKey] ?: return
        val updatedArticles = if (resolvedImages.isEmpty()) {
            entry.articles
        } else {
            entry.articles.map { item ->
                val img = resolvedImages[item.url]
                if (img != null && item.imageUrl == null) item.copy(imageUrl = img) else item
            }
        }
        cache[cacheKey] = entry.copy(
            articles = updatedArticles,
            thumbnailsHydrated = true,
        )
        persistDiskCache(context)
    }

    private fun refreshRelativeTimes(articles: List<NewsArticle>): List<NewsArticle> {
        return articles.map { item ->
            if (item.publishedEpochMs > 0L) {
                item.copy(publishedLabel = formatRelativeTime(item.publishedEpochMs, item.publishedLabel))
            } else {
                item
            }
        }
    }

    private suspend fun ensureDiskCacheLoaded(context: Context) {
        if (diskLoaded) return
        diskMutex.withLock {
            if (diskLoaded) return
            val file = File(context.cacheDir, CACHE_FILE_NAME)
            if (file.isFile) {
                runCatching {
                    val root = JSONObject(file.readText(Charsets.UTF_8))
                    val keys = root.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val obj = root.optJSONObject(key) ?: continue
                        val fetchedAtMs = obj.optLong("fetchedAtMs", 0L)
                        val hydrated = obj.optBoolean("thumbnailsHydrated", false)
                        val arr = obj.optJSONArray("articles") ?: continue
                        val list = ArrayList<NewsArticle>(arr.length())
                        for (i in 0 until arr.length()) {
                            val item = arr.optJSONObject(i) ?: continue
                            list.add(
                                NewsArticle(
                                    title = item.optString("title"),
                                    url = item.optString("url"),
                                    source = item.optString("source"),
                                    publishedLabel = item.optString("publishedLabel"),
                                    publishedEpochMs = item.optLong("publishedEpochMs", 0L),
                                    imageUrl = item.optString("imageUrl").takeIf { it.isNotEmpty() },
                                    domain = item.optString("domain").takeIf { it.isNotEmpty() },
                                    summary = item.optString("summary").takeIf { it.isNotEmpty() },
                                ),
                            )
                        }
                        if (list.isNotEmpty()) {
                            cache.putIfAbsent(key, CachedFeed(list, fetchedAtMs, hydrated))
                        }
                    }
                }
            }
            diskLoaded = true
        }
    }

    private suspend fun persistDiskCache(context: Context) {
        diskMutex.withLock {
            runCatching {
                val root = JSONObject()
                val now = System.currentTimeMillis()
                for ((key, entry) in cache) {
                    // Retain cached feeds up to 24h on disk; refresh happens at 12h.
                    if (now - entry.fetchedAtMs > CACHE_TTL_MS * 2) continue
                    val arr = JSONArray()
                    for (a in entry.articles) {
                        arr.put(
                            JSONObject().apply {
                                put("title", a.title)
                                put("url", a.url)
                                put("source", a.source)
                                put("publishedLabel", a.publishedLabel)
                                put("publishedEpochMs", a.publishedEpochMs)
                                a.imageUrl?.let { put("imageUrl", it) }
                                a.domain?.let { put("domain", it) }
                                a.summary?.let { put("summary", it) }
                            },
                        )
                    }
                    root.put(
                        key,
                        JSONObject().apply {
                            put("fetchedAtMs", entry.fetchedAtMs)
                            put("thumbnailsHydrated", entry.thumbnailsHydrated)
                            put("articles", arr)
                        },
                    )
                }
                val file = File(context.cacheDir, CACHE_FILE_NAME)
                val atomic = AtomicFile(file)
                val fos = atomic.startWrite()
                try {
                    fos.write(root.toString().toByteArray(Charsets.UTF_8))
                    atomic.finishWrite(fos)
                } catch (e: Exception) {
                    atomic.failWrite(fos)
                    throw e
                }
            }
        }
    }

    fun faviconUrl(domain: String?): String? {
        val clean = domain?.trim()?.takeIf { it.isNotEmpty() && '.' in it } ?: return null
        return "https://www.google.com/s2/favicons?sz=64&domain=${Uri.encode(clean)}"
    }

    fun isPackageInstalled(context: Context, packageName: String): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(0),
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(packageName, 0)
            }
            true
        }.getOrDefault(false)
    }

    fun openArticleUrl(context: Context, rawUrl: String, preferBrave: Boolean) {
        val safeUrl = normalizeHttpUrl(rawUrl)
        if (safeUrl.isEmpty()) return
        val uri = Uri.parse(safeUrl)
        if (preferBrave && isPackageInstalled(context, BRAVE_PACKAGE)) {
            val braveIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                setPackage(BRAVE_PACKAGE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(braveIntent) }.isSuccess) {
                return
            }
        }
        val fallback = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(fallback) }
    }

    fun openApp(context: Context, packageName: String, displayName: String): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (intent != null && runCatching { context.startActivity(intent) }.isSuccess) {
            return true
        }
        Toast.makeText(
            context,
            context.getString(R.string.feed_app_not_installed, displayName),
            Toast.LENGTH_SHORT,
        ).show()
        return false
    }

    private fun mergeFeedLists(lists: List<List<NewsArticle>>): List<NewsArticle> {
        val seenUrls = hashSetOf<String>()
        val result = mutableListOf<NewsArticle>()
        if (lists.size == 1) {
            return lists.first().take(MAX_ARTICLES)
        }
        // Interleave multiple feeds round-robin so publishers stay varied like Brave News,
        // while prioritizing stories that have timestamps/thumbnails.
        val maxLen = lists.maxOfOrNull { it.size } ?: 0
        for (idx in 0 until maxLen) {
            for (list in lists) {
                val item = list.getOrNull(idx) ?: continue
                if (seenUrls.add(item.url)) {
                    result.add(item)
                    if (result.size >= MAX_ARTICLES) return result
                }
            }
        }
        return result
    }

    private fun normalizeHttpUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val parsed = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return ""
        val scheme = parsed.scheme?.lowercase()
        return when {
            scheme == "https" || scheme == "http" -> trimmed
            scheme == null && trimmed.startsWith("//") -> "https:$trimmed"
            scheme == null && '.' in trimmed -> "https://$trimmed"
            else -> ""
        }
    }

    private fun fetchAndParse(feedUrl: String): List<NewsArticle> {
        val conn = (URL(feedUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 8_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Mozilla/5.0 (Android) LawnchairFeed/1.0")
            setRequestProperty("Accept", "application/rss+xml, application/atom+xml, application/xml, text/xml")
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code")
            }
            val feedDomain = Uri.parse(feedUrl).host?.removePrefix("www.")
            conn.inputStream.use { stream -> parseFeedStream(stream, feedDomain) }
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchOgImage(articleUrl: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(articleUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 4_000
                readTimeout = 4_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 15) Chrome/130.0 Mobile")
            }
            if (conn.responseCode !in 200..299) return null
            val contentType = conn.contentType?.lowercase().orEmpty()
            if (contentType.isNotEmpty() && "html" !in contentType) return null
            val html = conn.inputStream.use { input ->
                val buf = ByteArray(OG_MAX_BYTES)
                var total = 0
                while (total < OG_MAX_BYTES) {
                    val read = input.read(buf, total, OG_MAX_BYTES - total)
                    if (read <= 0) break
                    total += read
                }
                String(buf, 0, total, Charsets.UTF_8)
            }
            extractMetaImage(html)
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun extractMetaImage(html: String): String? {
        for (match in metaTagRegex.findAll(html)) {
            val tag = match.value
            var key = ""
            var value = ""
            for (attr in attrRegex.findAll(tag)) {
                val attrName = attr.groupValues[1].lowercase()
                val attrVal = attr.groupValues[2]
                if (attrName == "property" || attrName == "name") {
                    key = attrVal.lowercase()
                } else if (attrName == "content") {
                    value = attrVal
                }
            }
            if (key == "og:image" || key == "twitter:image" || key == "twitter:image:src") {
                val candidate = normalizeHttpUrl(value)
                if (candidate.isNotEmpty() && !isTrackerImage(candidate)) {
                    return candidate
                }
            }
        }
        return null
    }

    private fun parseFeedStream(stream: InputStream, fallbackDomain: String?): List<NewsArticle> {
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            setInput(stream, null)
        }
        val results = mutableListOf<NewsArticle>()
        var channelTitle = ""
        var inChannelHeader = false
        var inEntry = false
        var title = ""
        var link = ""
        var source = ""
        var sourceUrl = ""
        var pubDate = ""
        var descriptionHtml = ""
        var contentHtml = ""
        var bestImageUrl = ""
        var bestImageWidth = -1
        var currentTag = ""

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT && results.size < MAX_ARTICLES) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    val tag = parser.name?.lowercase().orEmpty()
                    when {
                        tag == "channel" || tag == "feed" -> {
                            inChannelHeader = true
                        }

                        tag == "item" || tag == "entry" -> {
                            inChannelHeader = false
                            inEntry = true
                            title = ""
                            link = ""
                            source = ""
                            sourceUrl = ""
                            pubDate = ""
                            descriptionHtml = ""
                            contentHtml = ""
                            bestImageUrl = ""
                            bestImageWidth = -1
                            currentTag = ""
                        }

                        inEntry -> {
                            currentTag = tag
                            if (tag == "link") {
                                val href = parser.getAttributeValue(null, "href")
                                val rel = parser.getAttributeValue(null, "rel")
                                val type = parser.getAttributeValue(null, "type")?.lowercase().orEmpty()
                                if (!href.isNullOrBlank()) {
                                    if (type.startsWith("image/") || rel == "enclosure") {
                                        val img = normalizeHttpUrl(href)
                                        if (img.isNotEmpty() && !isTrackerImage(img) && bestImageUrl.isEmpty()) {
                                            bestImageUrl = img
                                        }
                                    } else if (rel.isNullOrBlank() || rel == "alternate") {
                                        link = href.trim()
                                    }
                                }
                            } else if (tag == "source") {
                                parser.getAttributeValue(null, "url")?.let { urlAttr ->
                                    if (sourceUrl.isEmpty()) sourceUrl = urlAttr.trim()
                                }
                            } else if (
                                tag == "media:thumbnail" ||
                                tag == "media:content" ||
                                tag == "enclosure" ||
                                tag == "itunes:image" ||
                                tag == "thumbnail"
                            ) {
                                val mediaType = parser.getAttributeValue(null, "type")?.lowercase().orEmpty()
                                val medium = parser.getAttributeValue(null, "medium")?.lowercase().orEmpty()
                                val urlAttr = parser.getAttributeValue(null, "url")
                                    ?: parser.getAttributeValue(null, "href")
                                val looksLikeImage = mediaType.startsWith("image/") ||
                                    medium == "image" ||
                                    tag == "media:thumbnail" ||
                                    tag == "itunes:image" ||
                                    tag == "thumbnail" ||
                                    looksLikeImageUrl(urlAttr.orEmpty())
                                if (looksLikeImage && !urlAttr.isNullOrBlank()) {
                                    val candidate = normalizeHttpUrl(urlAttr)
                                    val width = parser.getAttributeValue(null, "width")?.toIntOrNull() ?: 0
                                    if (
                                        candidate.isNotEmpty() &&
                                        !isTrackerImage(candidate) &&
                                        width >= bestImageWidth
                                    ) {
                                        bestImageUrl = candidate
                                        bestImageWidth = width
                                    }
                                }
                            }
                        }

                        inChannelHeader -> {
                            currentTag = tag
                        }
                    }
                }

                XmlPullParser.TEXT -> {
                    val text = parser.text.orEmpty()
                    if (inEntry) {
                        when (currentTag) {
                            "title" -> title += text
                            "link" -> if (link.isEmpty()) link += text
                            "source", "dc:creator", "author", "name" -> if (source.isEmpty()) source += text
                            "pubdate", "updated", "published", "dc:date" -> if (pubDate.isEmpty()) pubDate += text
                            "description", "summary" -> descriptionHtml += text
                            "content:encoded", "content" -> contentHtml += text
                        }
                    } else if (inChannelHeader && currentTag == "title" && channelTitle.length < 40) {
                        channelTitle += text
                    }
                }

                XmlPullParser.END_TAG -> {
                    val tag = parser.name?.lowercase().orEmpty()
                    if ((tag == "item" || tag == "entry") && inEntry) {
                        val cleanTitle = cleanHtmlText(title)
                        val cleanLink = normalizeHttpUrl(link)
                        if (cleanTitle.isNotEmpty() && cleanLink.isNotEmpty()) {
                            var resolvedSource = cleanHtmlText(source)
                            var resolvedTitle = cleanTitle
                            if (resolvedSource.isEmpty()) {
                                val splitIdx = cleanTitle.lastIndexOf(" - ")
                                if (splitIdx > 12 && splitIdx < cleanTitle.length - 3) {
                                    resolvedSource = cleanTitle.substring(splitIdx + 3).trim()
                                    resolvedTitle = cleanTitle.substring(0, splitIdx).trim()
                                }
                            }
                            if (resolvedSource.isEmpty()) {
                                resolvedSource = cleanHtmlText(channelTitle)
                                    .replace(" - Home", "")
                                    .replace(" - World", "")
                                    .trim()
                            }
                            val sourceDomain = normalizeHttpUrl(sourceUrl)
                                .takeIf { it.isNotEmpty() }
                                ?.let { Uri.parse(it).host?.removePrefix("www.") }
                            val linkDomain = Uri.parse(cleanLink).host?.removePrefix("www.")
                            val resolvedDomain = sourceDomain ?: linkDomain ?: fallbackDomain
                            if (resolvedSource.isEmpty()) {
                                resolvedSource = resolvedDomain.orEmpty()
                            }

                            val imageFromXml = bestImageUrl.ifEmpty {
                                extractFirstHtmlImage(contentHtml).ifEmpty {
                                    extractFirstHtmlImage(descriptionHtml)
                                }
                            }.takeIf { it.isNotEmpty() }

                            val epochMs = parseTimestampMs(pubDate)
                            val relLabel = formatRelativeTime(epochMs, pubDate)
                            val cleanSummary = cleanSummarySnippet(descriptionHtml, resolvedTitle)

                            results.add(
                                NewsArticle(
                                    title = resolvedTitle,
                                    url = cleanLink,
                                    source = resolvedSource,
                                    publishedLabel = relLabel,
                                    publishedEpochMs = epochMs,
                                    imageUrl = imageFromXml,
                                    domain = resolvedDomain,
                                    summary = cleanSummary,
                                ),
                            )
                        }
                        inEntry = false
                        currentTag = ""
                    } else {
                        currentTag = ""
                    }
                }
            }
            eventType = parser.next()
        }
        return results
    }

    private fun extractFirstHtmlImage(html: String): String {
        if (html.isBlank()) return ""
        for (match in imgSrcRegex.findAll(html)) {
            val candidate = normalizeHttpUrl(match.groupValues[1])
            if (candidate.isNotEmpty() && !isTrackerImage(candidate)) {
                return candidate
            }
        }
        return ""
    }

    private fun looksLikeImageUrl(url: String): Boolean {
        val lower = url.lowercase().substringBefore('?')
        return lower.endsWith(".jpg") ||
            lower.endsWith(".jpeg") ||
            lower.endsWith(".png") ||
            lower.endsWith(".webp")
    }

    private fun isTrackerImage(url: String): Boolean {
        val lower = url.lowercase()
        return "feedburner" in lower ||
            "1x1" in lower ||
            "pixel" in lower ||
            "doubleclick" in lower ||
            lower.endsWith(".gif")
    }

    private fun cleanSummarySnippet(rawHtml: String, title: String): String? {
        if (rawHtml.isBlank()) return null
        // Skip Google News multi-link bullet HTML blocks
        if ("<ol>" in rawHtml.lowercase() || "<li" in rawHtml.lowercase()) return null
        val plain = cleanHtmlText(rawHtml).replace(Regex("""\s+"""), " ").trim()
        if (plain.length < 24 || plain.equals(title, ignoreCase = true)) return null
        return if (plain.length > 140) plain.take(137).trimEnd() + "…" else plain
    }

    private fun cleanHtmlText(raw: String): String {
        if (raw.isBlank()) return ""
        return Html.fromHtml(raw.trim(), Html.FROM_HTML_MODE_LEGACY).toString().trim()
    }

    private fun parseTimestampMs(raw: String): Long {
        val cleaned = raw.trim()
        if (cleaned.isEmpty()) return 0L
        for (pattern in rfc822Patterns) {
            val fmt = SimpleDateFormat(pattern, Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val parsed = runCatching { fmt.parse(cleaned)?.time }.getOrNull()
            if (parsed != null && parsed > 0L) return parsed
        }
        return 0L
    }

    private fun formatRelativeTime(epochMs: Long, rawFallback: String): String {
        if (epochMs > 0L) {
            val diff = (System.currentTimeMillis() - epochMs).coerceAtLeast(0L)
            val mins = TimeUnit.MILLISECONDS.toMinutes(diff)
            return when {
                mins < 2L -> "Just now"
                mins < 60L -> "${mins}m ago"
                mins < 24L * 60L -> "${mins / 60L}h ago"
                else -> "${mins / (24L * 60L)}d ago"
            }
        }
        val cleaned = rawFallback.trim()
        if (cleaned.isEmpty()) return ""
        return cleaned
            .replace(Regex("""\s*[+-]\d{4}$"""), "")
            .replace(" GMT", "")
            .replace(Regex("""T(\d{2}:\d{2}).*"""), " $1")
            .trim()
    }
}
