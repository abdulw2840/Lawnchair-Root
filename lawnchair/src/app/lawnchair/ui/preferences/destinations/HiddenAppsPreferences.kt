/*
 * Copyright 2021, Lawnchair
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair.ui.preferences.destinations

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import app.lawnchair.preferences.getAdapter
import app.lawnchair.preferences2.preferenceManager2
import app.lawnchair.root.PinOutlinedTextField
import app.lawnchair.root.RootHelperManager
import app.lawnchair.root.RootVaultDialogs
import app.lawnchair.ui.preferences.LocalIsExpandedScreen
import app.lawnchair.ui.preferences.components.AppItem
import app.lawnchair.ui.preferences.components.AppItemPlaceholder
import app.lawnchair.ui.preferences.components.layout.PreferenceLazyColumn
import app.lawnchair.ui.preferences.components.layout.PreferenceScaffold
import app.lawnchair.ui.preferences.components.layout.preferenceGroupItems
import app.lawnchair.util.appsState
import com.android.launcher3.R
import com.android.launcher3.util.MSDLPlayerWrapper
import com.google.android.msdl.data.model.MSDLToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private data class ResolvedRootPackage(
    val packageName: String,
    val label: String,
    val icon: Bitmap,
)

private fun resolvePackageInfo(context: Context, packageName: String): ResolvedRootPackage {
    val pm = context.packageManager
    val flags = PackageManager.MATCH_DISABLED_COMPONENTS or PackageManager.MATCH_UNINSTALLED_PACKAGES
    return runCatching {
        val ai = pm.getApplicationInfo(packageName, flags)
        val label = pm.getApplicationLabel(ai).toString()
        val icon = pm.getApplicationIcon(ai).toBitmap(96, 96)
        ResolvedRootPackage(packageName, label, icon)
    }.getOrElse {
        val fallbackIcon = pm.defaultActivityIcon.toBitmap(96, 96)
        ResolvedRootPackage(packageName, packageName, fallbackIcon)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HiddenAppsPreferences(
    modifier: Modifier = Modifier,
    initiallyUnlocked: Boolean = false,
) {
    val context = LocalContext.current
    val prefs2 = preferenceManager2()
    val adapter = prefs2.rootHiddenApps.getAdapter()
    val pinAdapter = prefs2.hiddenVaultPin.getAdapter()
    val hiddenPackages by adapter.state
    val savedPin by pinAdapter.state
    var isUnlocked by remember(initiallyUnlocked, savedPin) {
        mutableStateOf(initiallyUnlocked || savedPin.isEmpty())
    }
    var pinInput by remember { mutableStateOf("") }
    var pendingSetPinAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var showResetPinDialog by remember { mutableStateOf(false) }

    val pageTitle = if (hiddenPackages.isEmpty()) {
        stringResource(id = R.string.hidden_apps_label)
    } else {
        stringResource(id = R.string.hidden_apps_label_with_count, hiddenPackages.size)
    }

    if (!isUnlocked) {
        val tryUnlock = {
            if (pinInput == savedPin) {
                isUnlocked = true
            } else {
                pinInput = ""
                Toast.makeText(context, R.string.incorrect_hidden_pin, Toast.LENGTH_SHORT).show()
            }
        }
        PreferenceScaffold(
            label = stringResource(id = R.string.hidden_apps_label),
            modifier = modifier,
            isExpandedScreen = LocalIsExpandedScreen.current,
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(id = R.string.enter_hidden_pin_title),
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.height(16.dp))
                PinOutlinedTextField(
                    value = pinInput,
                    onValueChange = { pinInput = it },
                    labelRes = R.string.enter_hidden_pin_hint,
                    imeAction = ImeAction.Done,
                    onImeAction = tryUnlock,
                )
                Spacer(Modifier.height(16.dp))
                Button(onClick = tryUnlock) {
                    Text(stringResource(id = R.string.unlock_action))
                }
            }
        }
        return
    }

    RootAppManagementScreen(
        pageTitle = pageTitle,
        warningRes = R.string.root_hide_warning,
        activeHeadingRes = R.string.currently_hidden_apps,
        activeActionRes = R.string.action_unhide_app,
        inactiveActionRes = R.string.action_hide_app,
        failureToastRes = R.string.root_required_hide,
        activePackages = hiddenPackages,
        onUpdatePackages = { adapter.onChange(it) },
        topBarActions = {
            if (savedPin.isNotEmpty()) {
                TextButton(onClick = { showResetPinDialog = true }) {
                    Text(stringResource(id = R.string.reset_hidden_pin_action))
                }
            }
        },
        onBeforeActivate = { proceed ->
            if (savedPin.isEmpty()) {
                pendingSetPinAction = proceed
            } else {
                proceed()
            }
        },
        onExecuteRoot = { root, pkg, enableAction -> root.hideAppWithRoot(pkg, enableAction) },
        modifier = modifier,
    )

    if (showResetPinDialog) {
        var currentPin by remember { mutableStateOf("") }
        var newPin by remember { mutableStateOf("") }
        var currentPinError by remember { mutableStateOf<Int?>(null) }
        var newPinError by remember { mutableStateOf<Int?>(null) }
        val focusManager = LocalFocusManager.current

        val submitReset = {
            currentPinError = if (currentPin != savedPin) R.string.incorrect_hidden_pin else null
            newPinError = if (newPin.length !in 4..6 || !newPin.all { it.isDigit() }) {
                R.string.invalid_hidden_pin
            } else {
                null
            }
            if (currentPinError == null && newPinError == null) {
                pinAdapter.onChange(newPin)
                showResetPinDialog = false
                Toast.makeText(context, R.string.hidden_pin_updated, Toast.LENGTH_SHORT).show()
            }
        }

        BasicAlertDialog(onDismissRequest = { showResetPinDialog = false }) {
            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
                tonalElevation = 6.dp,
            ) {
                Column(modifier = Modifier.padding(24.dp)) {
                    Text(
                        text = stringResource(id = R.string.reset_hidden_pin_title),
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    Spacer(Modifier.height(16.dp))
                    PinOutlinedTextField(
                        value = currentPin,
                        onValueChange = {
                            currentPin = it
                            currentPinError = null
                        },
                        labelRes = R.string.current_hidden_pin_hint,
                        errorRes = currentPinError,
                        imeAction = ImeAction.Next,
                        onImeAction = { focusManager.moveFocus(FocusDirection.Down) },
                    )
                    Spacer(Modifier.height(12.dp))
                    PinOutlinedTextField(
                        value = newPin,
                        onValueChange = {
                            newPin = it
                            newPinError = null
                        },
                        labelRes = R.string.new_hidden_pin_hint,
                        errorRes = newPinError,
                        imeAction = ImeAction.Done,
                        onImeAction = submitReset,
                    )
                    Spacer(Modifier.height(20.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = { showResetPinDialog = false }) {
                            Text(stringResource(id = android.R.string.cancel))
                        }
                        Button(
                            onClick = submitReset,
                            modifier = Modifier.padding(start = 8.dp),
                        ) {
                            Text(stringResource(id = R.string.reset_hidden_pin_confirm))
                        }
                    }
                }
            }
        }
    }

    if (pendingSetPinAction != null) {
        BasicAlertDialog(onDismissRequest = { pendingSetPinAction = null }) {
            Surface(
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
                tonalElevation = 6.dp,
            ) {
                Box(modifier = Modifier.padding(24.dp)) {
                    RootVaultDialogs.SetHiddenPinContent(
                        onDismiss = { pendingSetPinAction = null },
                        onConfirm = { newPin ->
                            pinAdapter.onChange(newPin)
                            val action = pendingSetPinAction
                            pendingSetPinAction = null
                            action?.invoke()
                        },
                    )
                }
            }
        }
    }
}

@Composable
fun FrozenAppsPreferences(
    modifier: Modifier = Modifier,
) {
    val adapter = preferenceManager2().rootFrozenApps.getAdapter()
    val frozenPackages by adapter.state
    val pageTitle = if (frozenPackages.isEmpty()) {
        stringResource(id = R.string.frozen_apps_label)
    } else {
        stringResource(id = R.string.frozen_apps_label_with_count, frozenPackages.size)
    }
    RootAppManagementScreen(
        pageTitle = pageTitle,
        warningRes = R.string.root_freeze_warning,
        activeHeadingRes = R.string.currently_frozen_apps,
        activeActionRes = R.string.action_unfreeze_app,
        inactiveActionRes = R.string.action_freeze_app,
        failureToastRes = R.string.root_required_freeze,
        activePackages = frozenPackages,
        onUpdatePackages = { adapter.onChange(it) },
        onExecuteRoot = { root, pkg, enableAction -> root.freezeApp(pkg, enableAction) },
        modifier = modifier,
    )
}

@Composable
private fun RootAppManagementScreen(
    pageTitle: String,
    @StringRes warningRes: Int,
    @StringRes activeHeadingRes: Int,
    @StringRes activeActionRes: Int,
    @StringRes inactiveActionRes: Int,
    @StringRes failureToastRes: Int,
    activePackages: Set<String>,
    onUpdatePackages: (Set<String>) -> Unit,
    onExecuteRoot: suspend (RootHelperManager, String, Boolean) -> Boolean,
    modifier: Modifier = Modifier,
    topBarActions: @Composable RowScope.() -> Unit = {},
    onBeforeActivate: (proceed: () -> Unit) -> Unit = { it() },
) {
    val context = LocalContext.current
    val msdl = MSDLPlayerWrapper.INSTANCE.get(context)
    val scope = rememberCoroutineScope()
    val rootManager = remember { RootHelperManager.INSTANCE.get(context) }
    val toggleMutex = remember { Mutex() }
    val latestActivePackages by rememberUpdatedState(activePackages)

    val apps by appsState()
    val resolvedActive by produceState(initialValue = emptyList(), activePackages) {
        value = withContext(Dispatchers.IO) {
            activePackages
                .map { resolvePackageInfo(context, it) }
                .sortedBy { it.label.lowercase() }
        }
    }
    val installedAvailable = remember(apps, activePackages) {
        apps.filter {
            val pkg = it.key.componentName.packageName
            pkg != context.packageName && pkg !in activePackages
        }
    }

    fun togglePackage(pkg: String, enableAction: Boolean) {
        val perform = {
            msdl.playToken(MSDLToken.TAP_MEDIUM_EMPHASIS)
            scope.launch {
                toggleMutex.withLock {
                    if (!enableAction) {
                        // Remove from tracked set before unhiding so RootHiddenPackageReceiver won't re-hide it
                        onUpdatePackages(latestActivePackages - pkg)
                    }
                    val ok = onExecuteRoot(rootManager, pkg, enableAction)
                    if (ok) {
                        if (enableAction) {
                            onUpdatePackages(latestActivePackages + pkg)
                        }
                    } else {
                        if (!enableAction) {
                            onUpdatePackages(latestActivePackages + pkg)
                        }
                        Toast.makeText(context, context.getString(failureToastRes), Toast.LENGTH_SHORT).show()
                    }
                }
            }
            Unit
        }
        if (enableAction) {
            onBeforeActivate(perform)
        } else {
            perform()
        }
    }

    val state = rememberLazyListState()
    PreferenceScaffold(
        label = pageTitle,
        modifier = modifier,
        isExpandedScreen = LocalIsExpandedScreen.current,
        actions = topBarActions,
    ) { padding ->
        PreferenceLazyColumn(padding, state = state) {
            item {
                Text(
                    text = stringResource(id = warningRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            if (resolvedActive.isNotEmpty()) {
                preferenceGroupItems(
                    items = resolvedActive,
                    isFirstChild = false,
                    heading = { stringResource(id = activeHeadingRes) },
                    key = { _, item -> "active_${item.packageName}" },
                ) { _, item ->
                    AppItem(
                        label = item.label,
                        icon = item.icon,
                        onClick = { togglePackage(item.packageName, false) },
                        endWidget = {
                            TextButton(onClick = { togglePackage(item.packageName, false) }) {
                                Text(text = stringResource(id = activeActionRes))
                            }
                        },
                    )
                }
            }

            if (apps.isNotEmpty()) {
                preferenceGroupItems(
                    items = installedAvailable,
                    isFirstChild = false,
                    heading = { stringResource(id = R.string.installed_apps_label) },
                    key = { _, app -> "installed_${app.key}" },
                ) { _, app ->
                    val pkg = app.key.componentName.packageName
                    AppItem(
                        app = app,
                        onClick = { togglePackage(pkg, true) },
                        endWidget = {
                            TextButton(onClick = { togglePackage(pkg, true) }) {
                                Text(text = stringResource(id = inactiveActionRes))
                            }
                        },
                    )
                }
            } else {
                preferenceGroupItems(
                    count = 15,
                    isFirstChild = false,
                ) {
                    AppItemPlaceholder {
                        Spacer(Modifier.width(24.dp))
                    }
                }
            }
        }
    }
}
