package com.famliy.shared

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/** All times are milliseconds since the Unix epoch. */
data class GeoPoint(val latitude: Double, val longitude: Double, val accuracyM: Double?, val recordedAt: Long)

data class SosAlert(val id: String, val createdAt: Long, val location: GeoPoint?)

data class ChildStatus(
    val id: String,
    val name: String,
    val paired: Boolean,
    val pairedAt: Long?,
    val lastSeenAt: Long?,
    val locationSharing: Boolean,
    val usageAccess: Boolean,
    val notificationAccess: Boolean,
    val location: GeoPoint?,
    val openSos: List<SosAlert>,
)

data class PairingCode(val code: String, val expiresAt: Long)

data class PairedDevice(val token: String, val childName: String, val parentPhone: String?)

/** One app on one day. [notifications] is a count; notification text is never part of this. */
data class AppActivity(val packageName: String, val label: String, val minutes: Int, val notifications: Int)

data class Session(val accessToken: String, val refreshToken: String, val expiresAt: Long, val email: String)

internal fun JsonObject.primitive(key: String): JsonPrimitive? = this[key] as? JsonPrimitive
internal fun JsonObject.string(key: String): String? = primitive(key)?.contentOrNull
internal fun JsonObject.long(key: String): Long? = primitive(key)?.longOrNull
internal fun JsonObject.flag(key: String): Boolean = primitive(key)?.booleanOrNull ?: false
internal fun JsonObject.required(key: String): String =
    string(key) ?: throw ApiException("unexpected_response", 200)

internal fun JsonElement.objects(): List<JsonObject> =
    (this as? JsonArray ?: throw ApiException("unexpected_response", 200)).filterIsInstance<JsonObject>()

internal fun JsonElement.asObject(): JsonObject =
    this as? JsonObject ?: throw ApiException("unexpected_response", 200)

private fun JsonObject.geoPoint(key: String): GeoPoint? {
    val point = this[key] as? JsonObject ?: return null
    return GeoPoint(
        latitude = point.primitive("latitude")?.doubleOrNull ?: return null,
        longitude = point.primitive("longitude")?.doubleOrNull ?: return null,
        accuracyM = point.primitive("accuracy_m")?.doubleOrNull,
        recordedAt = point.long("recorded_at") ?: return null,
    )
}

internal fun JsonObject.toChildStatus() = ChildStatus(
    id = required("id"),
    name = required("name"),
    paired = flag("paired"),
    pairedAt = long("paired_at"),
    lastSeenAt = long("last_seen_at"),
    locationSharing = flag("location_sharing"),
    usageAccess = flag("usage_access"),
    notificationAccess = flag("notification_access"),
    location = geoPoint("location"),
    openSos = this["open_sos"]?.objects().orEmpty().map {
        SosAlert(it.required("id"), it.long("created_at") ?: 0L, it.geoPoint("location"))
    },
)

internal fun JsonObject.toAppActivity() = AppActivity(
    packageName = required("package"),
    label = required("label"),
    minutes = primitive("minutes")?.intOrNull ?: 0,
    notifications = primitive("notifications")?.intOrNull ?: 0,
)
