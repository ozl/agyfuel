package com.example.antigravitylimits.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.os.Build

object WidgetPinHelper {

    enum class WidgetSize {
        SMALL, MEDIUM, LARGE
    }

    fun isPinSupported(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val appWidgetManager = context.getSystemService(AppWidgetManager::class.java)
            return appWidgetManager?.isRequestPinAppWidgetSupported == true
        }
        return false
    }

    fun requestPinWidget(context: Context, size: WidgetSize = WidgetSize.MEDIUM): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val appWidgetManager = context.getSystemService(AppWidgetManager::class.java) ?: return false
            val receiverClass = when (size) {
                WidgetSize.SMALL -> AntigravitySmallWidgetReceiver::class.java
                WidgetSize.MEDIUM -> AntigravityMediumWidgetReceiver::class.java
                WidgetSize.LARGE -> AntigravityLargeWidgetReceiver::class.java
            }
            val provider = ComponentName(context, receiverClass)
            if (appWidgetManager.isRequestPinAppWidgetSupported) {
                return appWidgetManager.requestPinAppWidget(provider, null, null)
            }
        }
        return false
    }
}
