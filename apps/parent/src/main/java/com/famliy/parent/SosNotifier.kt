package com.famliy.parent

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.famliy.shared.ApiException
import com.famliy.shared.ChildStatus
import com.famliy.shared.arabicAgo
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Raises one notification per SOS alert and removes it once the alert is closed. */
object SosNotifier {
    private const val CHANNEL = "sos"
    private const val WORK = "famliy_sos_check"

    fun canNotify(context: Context): Boolean = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    @Synchronized
    fun update(context: Context, children: List<ChildStatus>) {
        val prefs = context.getSharedPreferences("famliy_sos_shown", Context.MODE_PRIVATE)
        val shown = prefs.getStringSet("ids", null).orEmpty().toSet()
        val manager = NotificationManagerCompat.from(context)
        val open = children.flatMap { child -> child.openSos.map { child to it } }

        (shown - open.map { it.second.id }.toSet()).forEach { manager.cancel(it, 1) }
        // Without permission nothing is marked as shown, so the alert appears once permission is given.
        if (!canNotify(context)) return

        val channel = NotificationChannel(CHANNEL, "طلبات المساعدة SOS", NotificationManager.IMPORTANCE_HIGH)
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val intent = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        open.filter { it.second.id !in shown }.forEach { (child, sos) ->
            manager.notify(
                sos.id, 1,
                NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(R.drawable.ic_notice)
                    .setContentTitle("${child.name} يطلب المساعدة")
                    .setContentText("أُرسل ${arabicAgo(sos.createdAt, System.currentTimeMillis())}. اتصل به الآن.")
                    .setPriority(NotificationCompat.PRIORITY_MAX)
                    .setCategory(NotificationCompat.CATEGORY_ALARM)
                    .setContentIntent(intent)
                    .build(),
            )
        }
        prefs.edit { putStringSet("ids", open.map { it.second.id }.toSet()) }
    }

    /** Android runs background jobs at most every 15 minutes, and later when the phone is idle. */
    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<SosCheckWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    fun stop(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
        update(context, emptyList())
    }
}

class SosCheckWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result = try {
        SosNotifier.update(applicationContext, Api.get(applicationContext).children())
        Result.success()
    } catch (e: IOException) {
        if (e is ApiException && e.status in 400..499) Result.success() else Result.retry()
    }
}
