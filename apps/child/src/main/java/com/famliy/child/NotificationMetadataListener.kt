package com.famliy.child

import android.app.Notification
import android.app.RemoteInput
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import org.json.JSONArray
import org.json.JSONObject

/**
 * Captures only user-visible notification content from the three explicitly selected
 * messaging apps. Other apps are metadata-only. Android/app redaction and truncation
 * remain authoritative; this cannot recover hidden or unavailable message text.
 */
class NotificationMetadataListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName
        val isMessaging = pkg in messagingPackages
        val extras = sbn.notification.extras
        val prefs = getSharedPreferences("famliy_notification_store", MODE_PRIVATE)
        val old = try { JSONArray(prefs.getString("events", "[]")) } catch (_: Exception) { JSONArray() }
        val event = JSONObject()
            .put("package", pkg)
            .put("postedAt", sbn.postTime)
            .put("notificationKey", sbn.key)
            .put("contentCaptured", isMessaging)

        if (isMessaging) {
            event.put("title", extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty())
            event.put("text", extractVisibleText(extras))
            event.put("conversation", extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString().orEmpty())
            event.put("messages", extractMessages(extras))
        } else {
            event.put("countOnly", true)
        }
        old.put(event)
        // Keep a bounded local history; sync to the parent's account is a separate backend task.
        val bounded = JSONArray()
        for (i in maxOf(0, old.length() - 500) until old.length()) bounded.put(old.getJSONObject(i))
        prefs.edit().putString("events", bounded.toString()).putInt(pkg, prefs.getInt(pkg, 0) + 1)
            .putLong(pkg + "_last_seen", sbn.postTime).apply()
    }

    private fun extractVisibleText(extras: Bundle): String {
        val parts = linkedSetOf<String>()
        listOf(
            Notification.EXTRA_TEXT,
            Notification.EXTRA_BIG_TEXT,
            Notification.EXTRA_SUB_TEXT,
            Notification.EXTRA_SUMMARY_TEXT
        ).forEach { key -> extras.getCharSequence(key)?.toString()?.takeIf { it.isNotBlank() }?.let(parts::add) }
        return parts.joinToString("\n")
    }

    private fun extractMessages(extras: Bundle): JSONArray {
        val result = JSONArray()
        val items = extras.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return result
        items.forEach { item ->
            val b = item as? Bundle ?: return@forEach
            val text = b.getCharSequence("text")?.toString().orEmpty()
            if (text.isNotBlank()) result.put(JSONObject()
                .put("text", text)
                .put("sender", b.getCharSequence("sender")?.toString().orEmpty())
                .put("timestamp", b.getLong("time", 0L)))
        }
        return result
    }

    companion object {
        private val messagingPackages = setOf(
            "com.whatsapp",
            "com.instagram.android",
            "org.telegram.messenger"
        )
    }
}
