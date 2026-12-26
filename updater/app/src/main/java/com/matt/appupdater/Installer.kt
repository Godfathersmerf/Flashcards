package com.matt.appupdater

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Passes an APK to Android, which checks its signature and asks the person to confirm. */
object Installer {
    private val waiting = ConcurrentHashMap<Int, CompletableFuture<String>>()

    fun allowed(c: Context) = c.packageManager.canRequestPackageInstalls()

    fun allowScreen(c: Context) = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + c.packageName))

    /** Waits for Android's answer: empty when it is installed, otherwise what went wrong. Call off the main thread. */
    fun install(c: Context, pkg: String, apk: File): String {
        val pi = c.packageManager.packageInstaller
        val p = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        p.setAppPackageName(pkg)
        // From Android 12, an app that this one installed before can be updated without asking again.
        if (Build.VERSION.SDK_INT >= 31) p.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = pi.createSession(p)
        val answer = CompletableFuture<String>()
        waiting[id] = answer
        try {
            pi.openSession(id).use { s ->
                s.openWrite("app", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    s.fsync(out)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0) // Android fills in the result
                s.commit(PendingIntent.getBroadcast(c, id, Intent(c, Result::class.java), flags).intentSender)
            }
            return answer.get(5, TimeUnit.MINUTES)
        } catch (e: TimeoutException) {
            return "Android didn't answer. Try again."
        } finally {
            waiting.remove(id)
            runCatching { pi.abandonSession(id) } // Does nothing once it has finished.
        }
    }

    class Result : BroadcastReceiver() {
        @Suppress("DEPRECATION")
        override fun onReceive(c: Context, i: Intent) {
            val status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)?.let { c.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                return
            }
            val detail = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
            waiting[i.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)]?.complete(
                when {
                    status == PackageInstaller.STATUS_SUCCESS -> ""
                    status == PackageInstaller.STATUS_FAILURE_ABORTED -> "Canceled. Nothing changed."
                    status == PackageInstaller.STATUS_FAILURE_CONFLICT || "UPDATE_INCOMPATIBLE" in detail ->
                        "Android refused it, because it was signed with a different key than the app on this phone. Don't uninstall the app: that erases its data."
                    status == PackageInstaller.STATUS_FAILURE_STORAGE -> "There isn't enough free space on this phone."
                    else -> "Android could not install it: $detail"
                },
            )
        }
    }
}
