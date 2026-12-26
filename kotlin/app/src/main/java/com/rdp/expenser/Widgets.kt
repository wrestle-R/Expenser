package com.rdp.expenser

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.RemoteViews
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

private val widgetRefreshes = Executors.newSingleThreadExecutor()
private val refreshQueued = AtomicBoolean()

internal fun scheduleWidgetRefresh(context: Context) {
    val app = context.applicationContext
    if (!refreshQueued.compareAndSet(false, true)) return
    widgetRefreshes.execute {
        refreshQueued.set(false)
        refreshWidgets(app)
    }
}

internal fun refreshWidgets(context: Context) {
    val manager = AppWidgetManager.getInstance(context)
    val ids = manager.getAppWidgetIds(ComponentName(context, TransactionsWidget::class.java))
    for (id in ids) TransactionsWidget.render(context, manager, id)
}

private fun widgetAction(context: Context, route: String): PendingIntent =
    PendingIntent.getActivity(context, route.hashCode(),
        Intent(context, MainActivity::class.java).putExtra("route", route),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

class TransactionsWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        val app = context.applicationContext
        val targets = ids.copyOf()
        widgetRefreshes.execute {
            try {
                val widgetManager = AppWidgetManager.getInstance(app)
                for (id in targets) render(app, widgetManager, id)
            } finally {
                pending.finish()
            }
        }
        SyncWorker.enqueue(context)
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        val pending = goAsync()
        val app = context.applicationContext
        widgetRefreshes.execute {
            try {
                render(app, AppWidgetManager.getInstance(app), id)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        internal fun render(context: Context, manager: AppWidgetManager, id: Int) {
            val app = context.expenser
            val owner = app.remote.owner() ?: DEVICE_OWNER
            val height = manager.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 100)
            val rowLimit = ((height - 46) / 28).coerceIn(1, 7)
            val hidden = app.data.get(owner, "settings", "privacy")?.optBoolean("hidden") == true
            val rows = if (hidden) emptyList() else app.data.list(owner, "transactions")
                .sortedByDescending { it.text("date") }.take(rowLimit)
            val view = RemoteViews(context.packageName, R.layout.transactions_widget)
            view.setTextViewText(R.id.widget_rows, rows.joinToString("\n") {
                val name = it.text("description").ifBlank { it.text("category") }.ifBlank { "Transaction" }.take(22)
                "$name   ${money(it.number("amount"))}"
            }.ifBlank { if (hidden) "Transactions hidden" else "No transactions yet" })
            view.setOnClickPendingIntent(R.id.widget_body, widgetAction(context, "Transactions"))
            manager.updateAppWidget(id, view)
        }
    }
}

class QuickAddWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val view = RemoteViews(context.packageName, R.layout.quick_add_widget)
        view.setOnClickPendingIntent(R.id.widget_body, widgetAction(context, "Add transaction"))
        manager.updateAppWidget(ids, view)
    }
}
