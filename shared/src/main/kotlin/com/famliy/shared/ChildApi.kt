package com.famliy.shared

import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Everything the child app can send. There is no call that accepts notification text. */
class ChildApi(private val client: SupabaseClient) {
    val isConfigured: Boolean get() = client.isConfigured

    fun pair(code: String): PairedDevice {
        val result = client.rpc("child_pair", buildJsonObject { put("p_code", asciiDigits(code)) }).asObject()
        return PairedDevice(result.required("token"), result.required("child_name"), result.string("parent_phone"))
    }

    /** Sends the running totals for [day]; repeating a call is harmless. Returns the parent's phone number. */
    fun sync(
        token: String,
        day: String,
        activity: List<AppActivity>,
        locationSharing: Boolean,
        usageAccess: Boolean,
        notificationAccess: Boolean,
    ): String? = client.rpc("child_sync", buildJsonObject {
        put("p_token", token)
        put("p_day", day)
        putJsonArray("p_activity") {
            activity.sortedByDescending { it.minutes }.take(MAX_ACTIVITY).forEach {
                addJsonObject {
                    put("package", it.packageName)
                    put("label", it.label)
                    put("minutes", it.minutes)
                    put("notifications", it.notifications)
                }
            }
        }
        put("p_location_sharing", locationSharing)
        put("p_usage_access", usageAccess)
        put("p_notification_access", notificationAccess)
    }).asObject().string("parent_phone")

    fun reportLocation(token: String, point: GeoPoint) {
        client.rpc("child_report_location", buildJsonObject {
            put("p_token", token)
            put("p_latitude", point.latitude)
            put("p_longitude", point.longitude)
            put("p_accuracy_m", point.accuracyM)
            put("p_recorded_at", point.recordedAt)
        })
    }

    fun stopLocation(token: String) {
        client.rpc("child_stop_location", buildJsonObject { put("p_token", token) })
    }

    /** Returns the alert's id. Call again with the same [triggeredAt] to add a position. */
    fun sendSos(token: String, triggeredAt: Long, point: GeoPoint?): String =
        client.rpc("child_send_sos", buildJsonObject {
            put("p_token", token)
            put("p_triggered_at", triggeredAt)
            if (point != null) {
                put("p_latitude", point.latitude)
                put("p_longitude", point.longitude)
                put("p_accuracy_m", point.accuracyM)
            }
        }).asObject().required("id")

    fun isSosAcknowledged(token: String, sosId: String): Boolean =
        client.rpc("child_sos_status", buildJsonObject {
            put("p_token", token)
            put("p_sos_id", sosId)
        }).asObject().flag("acknowledged")

    private companion object {
        const val MAX_ACTIVITY = 300
    }
}
