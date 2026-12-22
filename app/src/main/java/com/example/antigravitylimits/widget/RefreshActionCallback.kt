package com.example.antigravitylimits.widget

import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.action.ActionCallback
import com.example.antigravitylimits.data.worker.QuotaSyncWorker

class RefreshActionCallback : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        QuotaSyncWorker.enqueueImmediateSync(context)
    }
}
