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
import com.android.launcher3.util.SafeCloseable;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

public class ListenableHostView extends LauncherAppWidgetHostView {

    private Set<Runnable> mUpdateListeners = Collections.EMPTY_SET;
    private boolean mIsCustomRingerWidget = false;
    private boolean mIsMonochromeRingerWidget = false;
    private boolean mIsCustomWeatherWidget = false;
    private boolean mIsMonochromeWeatherWidget = false;

    ListenableHostView(Context context) {
        super(context);
    }

    @Override
    public void setAppWidget(int appWidgetId, AppWidgetProviderInfo info) {
        mIsCustomRingerWidget = RingerModeWidgetHostHelper.isRingerWidget(getContext(), info);
        mIsMonochromeRingerWidget =
                RingerModeWidgetHostHelper.isMonochromeRingerWidget(getContext(), info);
        mIsCustomWeatherWidget = WeatherWidgetHostHelper.isWeatherWidget(getContext(), info);
        mIsMonochromeWeatherWidget =
                WeatherWidgetHostHelper.isMonochromeWeatherWidget(getContext(), info);
        super.setAppWidget(appWidgetId, info);
        if (mIsCustomRingerWidget) {
            WeatherWidgetHostHelper.detachIfPresent(this);
            RingerModeWidgetHostHelper.attachToHostView(this, mIsMonochromeRingerWidget);
        } else if (mIsCustomWeatherWidget) {
            RingerModeWidgetHostHelper.detachIfPresent(this);
            WeatherWidgetHostHelper.attachToHostView(this, mIsMonochromeWeatherWidget);
        } else {
            RingerModeWidgetHostHelper.detachIfPresent(this);
            WeatherWidgetHostHelper.detachIfPresent(this);
        }
    }

    @Override
    public void updateAppWidget(RemoteViews remoteViews) {
        if (mIsCustomRingerWidget) {
            RingerModeWidgetHostHelper.attachToHostView(this, mIsMonochromeRingerWidget);
            mUpdateListeners.forEach(Runnable::run);
            return;
        }
        if (mIsCustomWeatherWidget) {
            WeatherWidgetHostHelper.attachToHostView(this, mIsMonochromeWeatherWidget);
            mUpdateListeners.forEach(Runnable::run);
            return;
        }
        super.updateAppWidget(remoteViews);
        mUpdateListeners.forEach(Runnable::run);
    }

    @Override
    protected View getDefaultView() {
        if (mIsCustomRingerWidget) {
            return RingerModeWidgetHostHelper.createFallbackView(
                    getContext(), mIsMonochromeRingerWidget);
        }
        if (mIsCustomWeatherWidget) {
            return WeatherWidgetHostHelper.createFallbackView(
                    getContext(), mIsMonochromeWeatherWidget);
        }
        return super.getDefaultView();
    }

    @Override
    protected View getErrorView() {
        if (mIsCustomRingerWidget) {
            return RingerModeWidgetHostHelper.createFallbackView(
                    getContext(), mIsMonochromeRingerWidget);
        }
        if (mIsCustomWeatherWidget) {
            return WeatherWidgetHostHelper.createFallbackView(
                    getContext(), mIsMonochromeWeatherWidget);
        }
        return super.getErrorView();
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        return super.onInterceptTouchEvent(ev);
    }

    @Override
    public void requestDisallowInterceptTouchEvent(boolean disallowIntercept) {
        if (mIsCustomRingerWidget && disallowIntercept) {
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
