package io.nekohasekai.sagernet.appwidget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle

/** Compact controls with a second row of metrics when expanded. */
class StatusWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) =
        Widgets.push(context, goAsync())

    override fun onAppWidgetOptionsChanged(
        context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle,
    ) = Widgets.push(context, goAsync())

    // Re-rendering refreshes the ids the speed updates go to.
    override fun onDeleted(context: Context, appWidgetIds: IntArray) = Widgets.push(context, goAsync())

    override fun onDisabled(context: Context) = Widgets.forgetIds()
}
