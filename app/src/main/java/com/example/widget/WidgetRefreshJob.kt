package com.example.widget

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.example.data.repository.UniversityScheduleRepository
import kotlinx.coroutines.*

/** Only a deliberate refresh contacts the university. PDF work may outlive a receiver. */
class WidgetRefreshJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        work = CoroutineScope(Dispatchers.Main).launch {
            val result = runCatching {
                UniversityScheduleRepository(applicationContext).checkAndUpdateSchedule().isSuccess
            }.getOrDefault(false)
            if (isActive) {
                recordResult(result)
                jobFinished(params, false)
                ScheduleWidgetProvider.updateAllWidgets(applicationContext)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        recordResult(false)
        ScheduleWidgetProvider.updateAllWidgets(applicationContext)
        return false
    }

    companion object {
        private const val ID = 9120

        private fun Context.recordResult(ok: Boolean) {
            widgetPrefs().edit().putBoolean("success", ok)
                .putLong("finished", System.currentTimeMillis()).apply()
        }

        fun request(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (scheduler.getPendingJob(ID) != null) return
            val job = JobInfo.Builder(ID, ComponentName(context, WidgetRefreshJob::class.java))
                .setOverrideDeadline(0).build()
            if (scheduler.schedule(job) != JobScheduler.RESULT_SUCCESS) context.recordResult(false)
        }

        fun status(context: Context): String? {
            val prefs = context.widgetPrefs()
            return when {
                context.getSystemService(JobScheduler::class.java).getPendingJob(ID) != null -> "در حال به‌روزرسانی…"
                System.currentTimeMillis() - prefs.getLong("finished", 0) !in 0..120000L -> null
                prefs.getBoolean("success", false) -> "برنامه به‌روز شد"
                else -> "به‌روزرسانی ناموفق · نسخهٔ قبلی"
            }
        }
    }
}
