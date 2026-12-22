// ExampleWidgetProvider.kt
package com.example.limitswidget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

class ExampleWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (appWidgetId in appWidgetIds) {
            val views = RemoteViews(context.packageName, R.layout.example_widget_layout)
            // set text
            views.setTextViewText(R.id.quotaText, "Quota: --")
            // set click to trigger sync
            val syncIntent = Intent(context, ExampleWidgetProvider::class.java).apply { action = "ACTION_SYNC" }
            val pendingSync = PendingIntent.getBroadcast(context, 0, syncIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            views.setOnClickPendingIntent(R.id.syncButton, pendingSync)
            // open app on widget tap
            val clickIntent = Intent(context, MainActivity::class.java)
            val pendingClick = PendingIntent.getActivity(context, 0, clickIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            views.setOnClickPendingIntent(R.id.widgetRoot, pendingClick)
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == "ACTION_SYNC") {
            // start WorkManager sync (see ExampleSyncWorker)
            ExampleSyncWorker.enqueueSync(context)
        }
    }
}
