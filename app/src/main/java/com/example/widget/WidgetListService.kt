package com.example.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.widget.RemoteViewsService
import com.example.domain.calendar.PersianCalendarHelper
import java.util.Calendar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/** Collection adapter for Android 7–11. Newer launchers get the rows inline. */
class WidgetListService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory {
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1)
        return object : RemoteViewsFactory {
            private var day: WidgetDay? = null
            override fun onCreate() = Unit
            override fun onDestroy() { day = null }
            override fun onDataSetChanged() {
                val today = PersianCalendarHelper.getTodayJdn()
                day = runBlocking(Dispatchers.IO) {
                    loadDay(applicationContext, selectedDate(id, today), today, Calendar.getInstance())
                }
            }
            override fun getCount() = day?.rows?.size ?: 0
            override fun getViewAt(position: Int) = day?.let {
                if (position in it.rows.indices) it.rowView(applicationContext, position) else null
            }
            override fun getLoadingView() = null
            override fun getViewTypeCount() = 1
            override fun getItemId(position: Int) = position.toLong()
            override fun hasStableIds() = false
        }
    }
}
