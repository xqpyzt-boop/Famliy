package com.famliy.child

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlin.concurrent.thread

/**
 * Keeps the app "in use" while an SOS looks for the position. Without it Android stops delivering
 * positions once the dialer covers the app, unless the permission is set to "all the time".
 * Sending the alert is not its job: that is [SosWorker], which survives a lost connection.
 */
class SosLocationService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val search = ChildSync.sosPosition.get()
        if (search == null || !showNotice()) {
            stopSelf(startId)
        } else {
            thread(name = "sos-position") {
                search.best(DeviceReader.SEARCH_SECONDS)
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    private fun showNotice(): Boolean = try {
        SharingNotice.createChannel(this)
        val notice = NotificationCompat.Builder(this, SharingNotice.CHANNEL)
            .setSmallIcon(R.drawable.ic_notice)
            .setContentTitle("جارٍ تحديد موقعك لإرساله مع طلب المساعدة")
            .build()
        ServiceCompat.startForeground(this, NOTICE_ID, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        true
    } catch (_: RuntimeException) {
        // Android refuses when the app has already left the screen. The alert goes out regardless.
        false
    }

    companion object {
        private const val NOTICE_ID = 3

        /** Call while the app is on screen: only then does Android let the service use the position. */
        fun start(context: Context) {
            try {
                context.startService(Intent(context, SosLocationService::class.java))
            } catch (_: IllegalStateException) {
                // Not on screen any more. The alert goes out regardless.
            }
        }
    }
}
