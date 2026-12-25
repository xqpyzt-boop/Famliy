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

    /** Runs as a job so the alert still goes out if the app is closed or the network is down. */
    fun startSos(context: Context) {
        val now = System.currentTimeMillis()
        val device = DeviceReader(context)
        sosPosition.set(device.startLocating())
        if (device.hasLocation) SosLocationService.start(context)
        ChildStore(context).startSos(now)
        val request = OneTimeWorkRequestBuilder<SosWorker>()
            .setInputData(workDataOf(SosWorker.TRIGGERED_AT to now))
            .setConstraints(online)
            .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
            .apply { if (Build.VERSION.SDK_INT >= 31) setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST) }
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(SOS, ExistingWorkPolicy.REPLACE, request)
    }
}

class SyncWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        SharingNotice.update(applicationContext)
        val error = ChildSync.run(applicationContext)
        return if (error != null && error !is ApiException) Result.retry() else Result.success()
    }
}

class SosWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val store = ChildStore(applicationContext)
        val token = store.token ?: return Result.failure()
        val triggeredAt = inputData.getLong(TRIGGERED_AT, System.currentTimeMillis())
        // Missing only when Android restarted the app since the button was pressed.
        val search = ChildSync.sosPosition.get() ?: DeviceReader(applicationContext).startLocating()
        return try {
            // The alert goes first, without waiting for a position.
            val id = childApi.sendSos(token, triggeredAt, point = null)
            store.setSos(SosState.SENT, id)
            // Then a rough position as soon as there is one, and a precise one when it is found.
            val first = search.first(DeviceReader.SEARCH_SECONDS)
            if (first != null) childApi.sendSos(token, triggeredAt, first)
            val best = search.best(DeviceReader.SEARCH_SECONDS)
            if (best != null && best != first) childApi.sendSos(token, triggeredAt, best)
            ChildSync.sosPosition.compareAndSet(search, null)
            Result.success()
        } catch (e: IOException) {
            if (e is ApiException && e.code == "device_not_paired") {
                ChildSync.forgetIfUnpaired(applicationContext, e)
                return Result.failure()
            }
            // Repeating is safe: the server recognises the same press by its time.
            if (store.sosState == SosState.SENDING) store.setSos(SosState.WAITING_FOR_NETWORK)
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
