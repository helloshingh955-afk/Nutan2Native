package com.abhishek.nutan2

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

class NutanWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val prefs = context.getSharedPreferences("nutan2_store", Context.MODE_PRIVATE)
        val totalSecs = listOf("M", "E", "R", "G", "K", "C", "O").sumOf { prefs.getLong("sec_$it", 0L) }
        val hrs = totalSecs / 3600
        val mins = (totalSecs % 3600) / 60

        val intent = Intent(context, MainActivity::class.java)
        val pi = PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)

        for (id in ids) {
            val views = RemoteViews(context.packageName, R.layout.widget_nutan2)
            views.setTextViewText(R.id.widgetTimer, "${hrs}h${mins}m")
            views.setOnClickPendingIntent(R.id.widgetRoot, pi)
            manager.updateAppWidget(id, views)
        }
    }
}
