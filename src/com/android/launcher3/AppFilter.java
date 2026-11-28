package com.android.launcher3;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Process;

import com.android.launcher3.util.ComponentKey;
import com.patrykmichalik.opto.core.PreferenceExtensionsKt;

import com.android.launcher3.dagger.ApplicationContext;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import javax.inject.Inject;

import app.lawnchair.preferences2.PreferenceManager2;

/**
 * Utility class to filter out components from various lists
 */
public class AppFilter {

    private static final String LAUNCHER_CLASS_NAME = "app.lawnchair.LawnchairLauncher";

    private final Context mContext;
    private final Set<ComponentName> mFilteredComponents;
    private final ComponentName mSelfLauncherComponent;

    @Inject
    public AppFilter(@ApplicationContext Context context) {
        mContext = context;
        String packageName = context.getPackageName();
        mSelfLauncherComponent = packageName != null
                ? new ComponentName(packageName, LAUNCHER_CLASS_NAME)
                : null;
        mFilteredComponents = Arrays.stream(
                context.getResources().getStringArray(R.array.filtered_components))
                .map(ComponentName::unflattenFromString)
                .collect(Collectors.toSet());
    }

    public boolean shouldShowApp(ComponentName app) {
        if (mFilteredComponents.contains(app)) {
            return false;
        }
        if (app != null && app.equals(mSelfLauncherComponent)) {
            return !isDefaultLauncher();
        }
        return true;
    }

    private boolean isDefaultLauncher() {
        String packageName = mContext.getPackageName();
        PackageManager pm = mContext.getPackageManager();
        if (packageName == null || pm == null) {
            return false;
        }
        Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        ResolveInfo resolveInfo = pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY);
        return resolveInfo != null
                && resolveInfo.activityInfo != null
                && packageName.equals(resolveInfo.activityInfo.packageName);
    }
}
