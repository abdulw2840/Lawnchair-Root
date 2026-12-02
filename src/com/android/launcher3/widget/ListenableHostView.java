/*
 * Copyright (C) 2024 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.launcher3.widget;

import android.appwidget.AppWidgetProviderInfo;
import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.RemoteViews;

import app.lawnchair.widgets.RingerModeWidgetHostHelper;
import app.lawnchair.widgets.WeatherWidgetHostHelper;
import app.lawnchair.widgets.WidgetThemeStyle;
import com.android.launcher3.util.SafeCloseable;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

public class ListenableHostView extends LauncherAppWidgetHostView {

    private Set<Runnable> mUpdateListeners = Collections.EMPTY_SET;
    private @androidx.annotation.Nullable WidgetThemeStyle mRingerWidgetStyle = null;
    private @androidx.annotation.Nullable WeatherWidgetHostHelper.WeatherWidgetSpec mWeatherWidgetSpec = null;

    ListenableHostView(Context context) {
        super(context);
    }

    @Override
    public void setAppWidget(int appWidgetId, AppWidgetProviderInfo info) {
        mRingerWidgetStyle = RingerModeWidgetHostHelper.resolveThemeStyle(getContext(), info);
        mWeatherWidgetSpec = WeatherWidgetHostHelper.resolveSpec(getContext(), info);
        super.setAppWidget(appWidgetId, info);
        if (mRingerWidgetStyle != null) {
            WeatherWidgetHostHelper.detachIfPresent(this);
            RingerModeWidgetHostHelper.attachToHostView(this, mRingerWidgetStyle);
        } else if (mWeatherWidgetSpec != null) {
            RingerModeWidgetHostHelper.detachIfPresent(this);
            WeatherWidgetHostHelper.attachToHostView(this, mWeatherWidgetSpec);
        } else {
            RingerModeWidgetHostHelper.detachIfPresent(this);
            WeatherWidgetHostHelper.detachIfPresent(this);
        }
    }

    @Override
    public void updateAppWidget(RemoteViews remoteViews) {
        if (mRingerWidgetStyle != null) {
            RingerModeWidgetHostHelper.attachToHostView(this, mRingerWidgetStyle);
            mUpdateListeners.forEach(Runnable::run);
            return;
        }
        if (mWeatherWidgetSpec != null) {
            WeatherWidgetHostHelper.attachToHostView(this, mWeatherWidgetSpec);
            mUpdateListeners.forEach(Runnable::run);
            return;
        }
        super.updateAppWidget(remoteViews);
        mUpdateListeners.forEach(Runnable::run);
    }

    @Override
    protected View getDefaultView() {
        if (mRingerWidgetStyle != null) {
            return RingerModeWidgetHostHelper.createFallbackView(getContext(), mRingerWidgetStyle);
        }
        if (mWeatherWidgetSpec != null) {
            return WeatherWidgetHostHelper.createFallbackView(getContext(), mWeatherWidgetSpec);
        }
        return super.getDefaultView();
    }

    @Override
    protected View getErrorView() {
        if (mRingerWidgetStyle != null) {
            return RingerModeWidgetHostHelper.createFallbackView(getContext(), mRingerWidgetStyle);
        }
        if (mWeatherWidgetSpec != null) {
            return WeatherWidgetHostHelper.createFallbackView(getContext(), mWeatherWidgetSpec);
        }
        return super.getErrorView();
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        return super.onInterceptTouchEvent(ev);
    }

    @Override
    public void requestDisallowInterceptTouchEvent(boolean disallowIntercept) {
        if (mRingerWidgetStyle != null && disallowIntercept) {
            cancelLongPress();
        }
        super.requestDisallowInterceptTouchEvent(disallowIntercept);
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName(LauncherAppWidgetHostView.class.getName());
    }

    /**
     * Adds a callback to be run everytime the provided app widget updates.
     * @return a closable to remove this callback
     */
    public SafeCloseable addUpdateListener(Runnable callback) {
        if (mUpdateListeners == Collections.EMPTY_SET) {
            mUpdateListeners = Collections.newSetFromMap(new WeakHashMap<>());
        }
        mUpdateListeners.add(callback);
        return () -> mUpdateListeners.remove(callback);
    }
}
