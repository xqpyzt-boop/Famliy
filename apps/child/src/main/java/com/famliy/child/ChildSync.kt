package com.famliy.child

import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.famliy.shared.ApiException
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Sends the child's status to the parent. Every method that talks to the server blocks. */
object ChildSync {
    private const val PERIODIC = "famliy_sync"
    private const val SOS = "famliy_sos"
    private const val SOS_ONLINE = "famliy_sos_online"
    private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /** Returns null on success, or what went wrong. */
    @Synchronized
    fun run(context: Context): IOException? {
        val store = ChildStore(context)
        val token = store.token ?: return null
        val device = DeviceReader(context)
        return try {
            if (store.stopPending) {
                childApi.stopLocation(token)
                store.stopConfirmed()
            }
            val today = LocalDate.now()
            for (day in listOf(today.minusDays(1), today)) {
                if (day < (store.pairedOn ?: today)) continue
                store.parentPhone = childApi.sync(
                    token, day.toString(), device.activity(day),
                    store.locationSharing, device.hasUsageAccess, device.hasNotificationAccess,
                )
            }
            if (store.locationSharing) {
                val point = device.startLocating().best(20)
                // The switch may have been turned off while waiting for the position.
                if (point != null && store.locationSharing) childApi.reportLocation(token, point)
            }
            store.lastSyncAt = System.currentTimeMillis()
            null
        } catch (e: IOException) {
            forgetIfUnpaired(context, e)
            e
        }
    }

    /** The parent removed this device or paired another phone: stop everything here. */
    fun forgetIfUnpaired(context: Context, error: IOException) {
        if ((error as? ApiException)?.code != "device_not_paired") return
        ChildStore(context).clearPairing()
        WorkManager.getInstance(context).cancelUniqueWork(PERIODIC)
        SharingNotice.update(context)
    }

    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES).setConstraints(online).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** The search for the position where SOS was pressed, kept until that alert is complete. */
    val sosPosition = AtomicReference<PositionSearch?>()

    /**
     * Two jobs send the alert, because jobs also run once the app is closed. The first starts at
     * once: Android can take a working connection for a dead one and hold back a job that asks for
     * a connection. The second starts as soon as a lost connection is back.
     */
    fun startSos(context: Context) {
        val now = System.currentTimeMillis()
        val device = DeviceReader(context)
        sosPosition.set(device.startLocating())
        if (device.hasLocation) SosLocationService.start(context)
        ChildStore(context).startSos(now)
        for ((name, needs) in listOf(SOS to Constraints.NONE, SOS_ONLINE to online)) {
            val request = OneTimeWorkRequestBuilder<SosWorker>()
                .setInputData(workDataOf(SosWorker.TRIGGERED_AT to now))
                .setConstraints(needs)
                .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
                .apply { if (Build.VERSION.SDK_INT >= 31) setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST) }
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE, request)
        }
    }
}

class SyncWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        SharingNotice.update(applicationContext)
        val error = ChildSync.run(applicationContext)
        // A few quick retries, then every 15 minutes again. Android would stretch endless retries to hours.
        return if (error != null && error !is ApiException && runAttemptCount < 3) Result.retry() else Result.success()
    }
}

class SosWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val store = ChildStore(applicationContext)
        val token = store.token ?: return Result.failure()
        val triggeredAt = inputData.getLong(TRIGGERED_AT, System.currentTimeMillis())
        if (store.sosDoneAt == triggeredAt) return Result.success() // By the other job.
        // Once the button is pressed again, the state belongs to the new alert.
        fun report(state: SosState, id: String? = store.sosId) {
            if (store.sosAt == triggeredAt) store.setSos(state, id)
        }
        // Null only when Android restarted the app since the button was pressed.
        val started = ChildSync.sosPosition.get()
        return try {
            // The alert goes first, without waiting for a position. Sending it twice is safe: the
            // server recognises the same press by its time.
            report(SosState.SENT, childApi.sendSos(token, triggeredAt, point = null))
            // Then a rough position as soon as there is one, and a precise one when it is found.
            val search = started ?: DeviceReader(applicationContext).startLocating()
            val first = search.first(DeviceReader.SEARCH_SECONDS)
            if (first != null) childApi.sendSos(token, triggeredAt, first)
            val best = search.best(DeviceReader.SEARCH_SECONDS)
            if (best != null && best != first) childApi.sendSos(token, triggeredAt, best)
            store.sosDoneAt = triggeredAt
            ChildSync.sosPosition.compareAndSet(search, null)
            Result.success()
        } catch (e: IOException) {
            if (e is ApiException && e.code == "device_not_paired") {
                ChildSync.forgetIfUnpaired(applicationContext, e)
                return Result.failure()
            }
            if (store.sosState == SosState.SENDING) report(SosState.WAITING_FOR_NETWORK)
            Result.retry()
        }
    }

    override fun getForegroundInfo(): ForegroundInfo {
        SharingNotice.createChannel(applicationContext)
        val notification = NotificationCompat.Builder(applicationContext, SharingNotice.CHANNEL)
            .setSmallIcon(R.drawable.ic_notice).setContentTitle("جارٍ إرسال طلب المساعدة").build()
        return ForegroundInfo(2, notification)
    }

    companion object {
        const val TRIGGERED_AT = "triggered_at"
    }
}
