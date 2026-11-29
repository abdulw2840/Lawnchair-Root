package app.lawnchair.feed

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.text.Html
import android.util.Xml
import android.widget.Toast
import androidx.annotation.StringRes
import com.android.launcher3.R
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser

enum class NewsSource(
    val id: String,
    @StringRes val labelRes: Int,
    val url: String,
) {
    TOP("top", R.string.feed_source_top, "https://news.google.com/rss"),
    WORLD("world", R.string.feed_source_world, "https://feeds.bbci.co.uk/news/world/rss.xml"),
    TECH("tech", R.string.feed_source_tech, "https://feeds.arstechnica.com/arstechnica/index"),
    SCIENCE("science", R.string.feed_source_science, "https://www.sciencedaily.com/rss/all.xml"),
    HACKER_NEWS("hackernews", R.string.feed_source_hackernews, "https://hnrss.org/frontpage"),
    CUSTOM("custom", R.string.feed_source_custom, ""),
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
)

object NewsFeedRepository {
    const val BRAVE_PACKAGE = "com.brave.browser"
    const val GOOGLE_APP_PACKAGE = "com.google.android.googlequicksearchbox"
    private const val CACHE_TTL_MS = 10 * 60 * 1000L
    private const val MAX_ARTICLES = 30

    private data class CachedFeed(
        val articles: List<NewsArticle>,
        val fetchedAtMs: Long,
    )

    private val cache = ConcurrentHashMap<String, CachedFeed>()

    fun resolveFeedUrl(sourceId: String, customUrl: String): String {
        val source = NewsSource.fromId(sourceId)
        return if (source == NewsSource.CUSTOM) {
            normalizeHttpUrl(customUrl)
        } else {
            source.url
        }
    }

    suspend fun loadArticles(
        feedUrl: String,
        forceRefresh: Boolean = false,
    ): Result<List<NewsArticle>> = withContext(Dispatchers.IO) {
        val normalized = normalizeHttpUrl(feedUrl)
        if (normalized.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Feed URL is empty or invalid"))
        }
        val now = System.currentTimeMillis()
        val cached = cache[normalized]
        if (!forceRefresh && cached != null && now - cached.fetchedAtMs < CACHE_TTL_MS) {
            return@withContext Result.success(cached.articles)
        }
        runCatching {
            val articles = fetchAndParse(normalized)
            if (articles.isNotEmpty()) {
                cache[normalized] = CachedFeed(articles, System.currentTimeMillis())
            }
            articles
        }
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

    private fun normalizeHttpUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val parsed = runCatching { Uri.parse(trimmed) }.getOrNull() ?: return ""
        val scheme = parsed.scheme?.lowercase()
        return if (scheme == "https" || scheme == "http") {
            trimmed
        } else if (scheme == null && '.' in trimmed) {
            "https://$trimmed"
        } else {
            ""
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
            conn.inputStream.use { stream -> parseFeedStream(stream) }
        } finally {
            conn.disconnect()
        }
    }

    private fun parseFeedStream(stream: InputStream): List<NewsArticle> {
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            setInput(stream, null)
        }
        val results = mutableListOf<NewsArticle>()
        var inEntry = false
        var title = ""
        var link = ""
        var source = ""
        var pubDate = ""
        var currentTag = ""

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT && results.size < MAX_ARTICLES) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    val tag = parser.name?.lowercase().orEmpty()
                    if (tag == "item" || tag == "entry") {
                        inEntry = true
                        title = ""
                        link = ""
                        source = ""
                        pubDate = ""
                        currentTag = ""
                    } else if (inEntry) {
                        currentTag = tag
                        if (tag == "link") {
                            val href = parser.getAttributeValue(null, "href")
                            val rel = parser.getAttributeValue(null, "rel")
                            if (!href.isNullOrBlank() && (rel.isNullOrBlank() || rel == "alternate")) {
                                link = href.trim()
                            }
                        }
                    }
                }

                XmlPullParser.TEXT -> {
                    if (inEntry) {
                        val text = parser.text.orEmpty()
                        when (currentTag) {
                            "title" -> title += text
                            "link" -> if (link.isEmpty()) link += text
                            "source", "dc:creator", "author", "name" -> if (source.isEmpty()) source += text
                            "pubdate", "updated", "published", "dc:date" -> if (pubDate.isEmpty()) pubDate += text
                        }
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
                                resolvedSource = Uri.parse(cleanLink).host?.removePrefix("www.").orEmpty()
                            }
                            results.add(
                                NewsArticle(
                                    title = resolvedTitle,
                                    url = cleanLink,
                                    source = resolvedSource,
                                    publishedLabel = formatPublishedLabel(pubDate),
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

    private fun cleanHtmlText(raw: String): String {
        if (raw.isBlank()) return ""
        return Html.fromHtml(raw.trim(), Html.FROM_HTML_MODE_LEGACY).toString().trim()
    }

    private fun formatPublishedLabel(raw: String): String {
        val cleaned = raw.trim()
        if (cleaned.isEmpty()) return ""
        // Strip verbose timezone suffixes in RSS dates (e.g. " +0000" / " GMT")
        return cleaned
            .replace(Regex("""\s*[+-]\d{4}$"""), "")
            .replace(" GMT", "")
            .replace(Regex("""T(\d{2}:\d{2}).*"""), " $1")
            .trim()
    }
}
