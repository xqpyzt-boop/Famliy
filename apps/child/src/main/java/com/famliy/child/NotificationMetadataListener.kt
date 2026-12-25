package com.famliy.child
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Stores notification metadata only; never reads title, body, or OTP text. */
class NotificationMetadataListener : NotificationListenerService() {
 override fun onNotificationPosted(sbn: StatusBarNotification) {
  val prefs=getSharedPreferences("famliy_notification_metadata",MODE_PRIVATE)
  val pkg=sbn.packageName
  prefs.edit().putInt(pkg,prefs.getInt(pkg,0)+1).putLong(pkg+"_last_seen",sbn.postTime).apply()
 }
}