package com.matt.appupdater

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import kotlin.concurrent.thread

/** Looks once a day and shows one notification for all apps. It never installs without a tap. */
class Daily : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        thread {
            runCatching {
                Shelf.refresh(this)
                val ready = Shelf.items(this).filter { Shelf.hasUpdate(this, it) }
                if (ready.isNotEmpty()) tell(this, ready.map { it.name }) else clear(this)
            }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = false

    companion object {
        private const val ID = 1

        fun watch(c: Context) {
            val js = c.getSystemService(JobScheduler::class.java)
            if (js.getPendingJob(ID) != null) return
            js.schedule(
                JobInfo.Builder(ID, ComponentName(c, Daily::class.java)).setPeriodic(24 * 60 * 60 * 1000L)
                    .setPersisted(true).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build(),
            )
        }

        fun clear(c: Context) = c.getSystemService(NotificationManager::class.java).cancel(ID)

        private fun tell(c: Context, names: List<String>) {
            val nm = c.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("updates", "App updates", NotificationManager.IMPORTANCE_LOW))
            val open = PendingIntent.getActivity(c, ID, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            nm.notify(
                ID,
                Notification.Builder(c, "updates").setSmallIcon(R.drawable.ic_note)
                    .setContentTitle(if (names.size == 1) "1 app has an update" else "${names.size} apps have updates")
                    .setContentText(names.joinToString()).setAutoCancel(true).setContentIntent(open).build(),
            )
        }
    }
}
