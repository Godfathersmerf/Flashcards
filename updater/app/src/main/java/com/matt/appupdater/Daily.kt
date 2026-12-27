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
import android.text.format.DateUtils
import kotlin.concurrent.thread

/**
 * Looks once a day and shows one notification for all apps. It installs only if the person turned on
 * "Update apps by themselves", and then only while the phone isn't in use.
 */
class Daily : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        thread {
            runCatching { look() }.onFailure { android.util.Log.w("AppUpdater", "Daily check", it) }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = false

    private fun look() {
        Shelf.refresh(this)
        var ready = Shelf.items(this).filter { Shelf.hasUpdate(this, it) }
        val done = mutableListOf<String>()
        if (Shelf.auto(this) && Installer.allowed(this) && !Work.busy) {
            val (me, others) = ready.partition { it.pkg == packageName }
            for (item in others) if (update(item)) done += item.name
            ready = ready.filter { it.name !in done }
            tell(this, ready.map { it.name }, done)
            // This app goes last, because Android closes it while it is replaced.
            me.forEach { update(it) }
        } else tell(this, ready.map { it.name }, done)
    }

    private fun update(item: Item): Boolean = runCatching {
        val apk = Shelf.fetch(this, item) {}
        Installer.install(this, item.pkg, apk, silent = true).isEmpty().also { if (it) apk.delete() }
    }.getOrDefault(false)

    companion object {
        private const val ID = 1
        private const val DAY = 24 * 60 * 60 * 1000L

        fun watch(c: Context) {
            val js = c.getSystemService(JobScheduler::class.java)
            val auto = Shelf.auto(c)
            if (js.getPendingJob(ID)?.isRequireDeviceIdle == auto) return
            js.schedule(
                JobInfo.Builder(ID, ComponentName(c, Daily::class.java)).setPeriodic(DAY).setRequiresDeviceIdle(auto)
                    .setPersisted(true).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build(),
            )
        }

        fun clear(c: Context) = c.getSystemService(NotificationManager::class.java).cancel(ID)

        private fun tell(c: Context, ready: List<String>, done: List<String>) {
            val ends = Shelf.keyExpires(c)?.takeIf { it - System.currentTimeMillis() < 14 * DAY }
            val lines = listOfNotNull(
                if (ready.isNotEmpty()) "Ready to update: " + ready.joinToString() else null,
                if (done.isNotEmpty()) "Updated: " + done.joinToString() else null,
                ends?.let { "Your GitHub key for private apps ends " + DateUtils.formatDateTime(c, it, DateUtils.FORMAT_SHOW_DATE) + ". Make a new one." },
            )
            if (lines.isEmpty()) return clear(c)
            val nm = c.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("updates", "App updates", NotificationManager.IMPORTANCE_LOW))
            val open = PendingIntent.getActivity(c, ID, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            nm.notify(
                ID,
                Notification.Builder(c, "updates").setSmallIcon(R.drawable.ic_note)
                    .setContentTitle(if (ready.size == 1) "1 app has an update" else if (ready.size > 1) "${ready.size} apps have updates" else if (done.isNotEmpty()) "Your apps were updated" else "Your key is about to end")
                    .setContentText(lines.first()).setStyle(Notification.BigTextStyle().bigText(lines.joinToString("\n")))
                    .setAutoCancel(true).setContentIntent(open).build(),
            )
        }
    }
}
