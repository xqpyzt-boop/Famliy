package com.famliy.parent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.RingtoneManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.famliy.shared.ApiException
import com.famliy.shared.ChildStatus
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Raises one notification per SOS alert and removes it once the alert is closed. It rings like an
 * alarm clock, also when the phone is silent, and again at every background check until the parent
 * opens the app.
 */
object SosNotifier {
    private const val CHANNEL = "sos"
    private const val CHECK = "famliy_sos_check"
    private const val CHECK_ONLINE = "famliy_sos_check_online"
    private const val RINGING = "famliy_sos_ringing"

    /** Stored ids: the open alerts that rang, and those that had rung when the parent last used the app. */
    private const val RANG = "rang"
    private const val SEEN = "seen"

    /** Covers both the permission of Android 13 and the switch in Android's settings. */
    fun canNotify(context: Context): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()

    /** While the app is [open] on screen an alert rings once. In the background it rings again until seen. */
    @Synchronized
    fun update(context: Context, children: List<ChildStatus>, open: Boolean) {
        val manager = manager(context)
        val alerts = children.flatMap { child -> child.openSos.map { child to it } }
        val ids = alerts.map { it.second.id }.toSet()
        manager.activeNotifications.filter { it.tag !in ids }.forEach { manager.cancel(it.tag, it.id) }
        // Without permission nothing counts as rung, so the alert rings once permission is given.
        if (!canNotify(context)) return

        createChannel(manager)
        val due = ids - stored(context, if (open) RANG else SEEN)
        alerts.filter { it.second.id in due }.forEach { (child, sos) ->
            manager.notify(sos.id, 1, alert(context, "${child.name} يطلب المساعدة", sos.createdAt, rings = true))
        }
        store(context).edit { putStringSet(RANG, ids) }
        if (due.isNotEmpty()) {
            val watch = OneTimeWorkRequestBuilder<RingingWorker>().build()
            WorkManager.getInstance(context).enqueueUniqueWork(RINGING, ExistingWorkPolicy.REPLACE, watch)
        }
    }

    /** The parent is using the app, so what rang so far has done its job. */
    @Synchronized
    fun seen(context: Context) {
        val rang = stored(context, RANG)
        if (rang == stored(context, SEEN)) return
        store(context).edit { putStringSet(SEEN, rang) }
        silence(context)
    }

    fun isRinging(context: Context): Boolean = manager(context).activeNotifications.any { rings(it.notification) }

    /**
     * Ends the ringing but keeps the alert in the shade. Android ends a sound only together with its
     * notification, so a silent one takes its place.
     */
    @Synchronized
    fun silence(context: Context) {
        val manager = manager(context)
        manager.activeNotifications.filter { rings(it.notification) }.forEach {
            val title = it.notification.extras.getCharSequence(Notification.EXTRA_TITLE)
            manager.cancel(it.tag, it.id)
            manager.notify(it.tag, it.id, alert(context, title, it.notification.`when`, rings = false))
        }
    }

    private fun alert(context: Context, title: CharSequence?, time: Long, rings: Boolean): Notification {
        val intent = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val alert = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notice)
            .setContentTitle(title)
            .setContentText("اتصل به الآن، وافتح Famliy لترى موقعه.")
            // Android keeps this time current; a time written in the text would go stale.
            .setWhen(time)
            .setShowWhen(true)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setContentIntent(intent)
            .setSilent(!rings)
            .build()
        if (rings) alert.flags = alert.flags or Notification.FLAG_INSISTENT // Repeats the sound.
        return alert
    }

    private fun rings(notification: Notification) = notification.flags and Notification.FLAG_INSISTENT != 0

    /** Android keeps the sound of a channel from its first use on; another sound needs a new channel id. */
    private fun createChannel(manager: NotificationManager) {
        val channel = NotificationChannel(CHANNEL, "طلبات المساعدة SOS", NotificationManager.IMPORTANCE_HIGH)
        channel.setSound(
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build(),
        )
        channel.enableVibration(true)
        channel.vibrationPattern = longArrayOf(0, 800, 400, 800, 400, 800)
        manager.createNotificationChannel(channel)
    }

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)

    private fun store(context: Context) = context.getSharedPreferences("famliy_sos_alerts", Context.MODE_PRIVATE)

    private fun stored(context: Context, key: String): Set<String> = store(context).getStringSet(key, null).orEmpty().toSet()

    /** Android runs background jobs at most every 15 minutes, and later when the phone is idle. */
    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<SosCheckWorker>(15, TimeUnit.MINUTES).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(CHECK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /**
     * One more check as soon as Android reports a connection. The periodic check does not wait for
     * that report, because Android can take a working connection for a dead one.
     */
    fun checkOnceOnline(context: Context) {
        val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        val request = OneTimeWorkRequestBuilder<SosCheckWorker>().setConstraints(online).build()
        WorkManager.getInstance(context).enqueueUniqueWork(CHECK_ONLINE, ExistingWorkPolicy.KEEP, request)
    }

    fun stop(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(CHECK)
        WorkManager.getInstance(context).cancelUniqueWork(CHECK_ONLINE)
        update(context, emptyList(), open = false)
    }
}

class SosCheckWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        try {
            SosNotifier.update(applicationContext, Api.get(applicationContext).children(), open = false)
        } catch (e: IOException) {
            val refused = e is ApiException && e.status in 400..499 // For example after signing out.
            if (!refused) SosNotifier.checkOnceOnline(applicationContext)
        }
        // Never "retry": after an outage Android would stretch the pause between checks to hours.
        return Result.success()
    }
}

/** Silences an alert after five minutes, or as soon as a call is answered: it could be the child calling. */
class RingingWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val audio = applicationContext.getSystemService(AudioManager::class.java)
        val end = SystemClock.elapsedRealtime() + TimeUnit.MINUTES.toMillis(5)
        do {
            Thread.sleep(1000)
            if (isStopped || !SosNotifier.isRinging(applicationContext)) return Result.success()
            val inCall = audio.mode == AudioManager.MODE_IN_CALL || audio.mode == AudioManager.MODE_IN_COMMUNICATION
        } while (!inCall && SystemClock.elapsedRealtime() < end)
        SosNotifier.silence(applicationContext)
        return Result.success()
    }
}
