package com.sza.knc.android.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.widget.RemoteViews
import com.sza.knc.android.R

class GameLaunchWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        if (appWidgetIds.isEmpty()) return
        appWidgetIds.forEach { appWidgetId ->
            updateAppWidget(context.applicationContext, appWidgetManager, appWidgetId)
        }
    }

    companion object {
        fun updateAppWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int,
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_game_launch).apply {
                setImageViewResource(R.id.widget_game_icon, GameLaunchRouting.widgetIconRes())
                setTextViewText(R.id.widget_game_label, context.getString(GameLaunchRouting.widgetLabelRes()))
                setContentDescription(
                    R.id.widget_game_container,
                    context.getString(GameLaunchRouting.widgetDescriptionRes()),
                )
                setOnClickPendingIntent(
                    R.id.widget_game_container,
                    createLaunchPendingIntent(context, appWidgetId),
                )
            }
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        fun createLaunchPendingIntent(context: Context, appWidgetId: Int): PendingIntent {
            val intent = GameLaunchRouting.createWidgetLaunchIntent(context)
            return PendingIntent.getActivity(
                context,
                GameLaunchRouting.widgetRequestCode(appWidgetId),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
    }
}
