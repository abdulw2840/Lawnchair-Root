package app.lawnchair.ui.preferences.components

import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lawnchair.FeedBridge
import app.lawnchair.feed.NewsFeedRepository
import app.lawnchair.icons.CustomAdaptiveIconDrawable
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences.preferenceManager
import app.lawnchair.ui.preferences.components.controls.ListPreference
import app.lawnchair.ui.preferences.components.controls.ListPreferenceEntry
import com.android.launcher3.R
import com.google.accompanist.drawablepainter.rememberDrawablePainter

data class ProviderInfo(
    val name: String,
    val packageName: String,
    val icon: Drawable?,
)

fun getProviders(context: Context): List<ProviderInfo> {
    val unprivilegedRelease =
        context.applicationInfo.flags and
            (ApplicationInfo.FLAG_DEBUGGABLE or ApplicationInfo.FLAG_SYSTEM) == 0
    return FeedBridge.getAvailableProviders(context)
        .filter { !unprivilegedRelease || it.packageName != NewsFeedRepository.GOOGLE_APP_PACKAGE }
        .map {
            ProviderInfo(
                name = it.loadLabel(context.packageManager).toString(),
                packageName = it.packageName,
                icon = CustomAdaptiveIconDrawable.wrapNonNull(it.loadIcon(context.packageManager)),
            )
        }
        .toList()
}

fun getEntries(context: Context): List<ListPreferenceEntry<String>> {
    val externalProviders = getProviders(context)
    val autoBridge = FeedBridge.getInstance(context).resolveAnyInstalledBridge()
    val autoBridgeLabel = autoBridge?.let { bridge ->
        externalProviders.firstOrNull { it.packageName == bridge.packageName }?.name
            ?: bridge.packageName
    }
    val builtInEntries = listOf(
        ListPreferenceEntry(
            value = FeedBridge.PROVIDER_AUTO,
            label = {
                if (autoBridgeLabel != null) {
                    stringResource(R.string.feed_provider_auto_bridge, autoBridgeLabel)
                } else {
                    stringResource(R.string.feed_provider_auto_builtin)
                }
            },
        ),
        ListPreferenceEntry(
            value = FeedBridge.PROVIDER_BUILTIN_NEWS,
            label = { stringResource(R.string.feed_provider_builtin_news) },
        ),
        ListPreferenceEntry(
            value = FeedBridge.PROVIDER_BRAVE,
            label = { stringResource(R.string.feed_provider_brave) },
        ),
        ListPreferenceEntry(
            value = FeedBridge.PROVIDER_GOOGLE_DISCOVER,
            label = { stringResource(R.string.feed_provider_google_discover) },
        ),
    )
    val externalEntries = externalProviders.map {
        ListPreferenceEntry(
            value = it.packageName,
            endWidget = {
                if (it.icon != null) {
                    Image(
                        painter = rememberDrawablePainter(drawable = it.icon),
                        contentDescription = null,
                        modifier = Modifier.requiredSize(48.dp),
                    )
                }
            },
            label = { it.name },
        )
    }
    return builtInEntries + externalEntries
}

@Composable
fun FeedPreference(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val adapter = preferenceManager().feedProvider.getAdapter()
    val preferredPackage = adapter.state.value
    val entries = remember { getEntries(context) }
    val resolvedValue = remember(preferredPackage, entries) {
        if (entries.any { it.value == preferredPackage }) {
            preferredPackage
        } else {
            val resolvedExternal = FeedBridge.getInstance(context).resolveBridge(preferredPackage)?.packageName
            if (resolvedExternal != null && entries.any { it.value == resolvedExternal }) {
                resolvedExternal
            } else {
                FeedBridge.PROVIDER_AUTO
            }
        }
    }
    val resolvedEntry = entries.firstOrNull { it.value == resolvedValue }

    ListPreference(
        value = resolvedValue,
        onValueChange = adapter::onChange,
        entries = entries,
        label = stringResource(R.string.feed_provider),
        modifier = modifier,
        endWidget = resolvedEntry?.endWidget,
    )
}
