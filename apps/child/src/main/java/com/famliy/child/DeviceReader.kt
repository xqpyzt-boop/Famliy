package com.famliy.child

import android.Manifest
import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.famliy.shared.AppActivity
import com.famliy.shared.GeoPoint
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/** Reads permissions, app usage and position from Android. */
class DeviceReader(context: Context) {
    private val context = context.applicationContext

    private fun granted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    val hasLocation: Boolean
        get() = granted(Manifest.permission.ACCESS_FINE_LOCATION) || granted(Manifest.permission.ACCESS_COARSE_LOCATION)

    val hasBackgroundLocation: Boolean
        get() = hasLocation &&
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION))

    val hasNotificationAccess: Boolean
        get() {
            val listener = ComponentName(context, NotificationMetadataListener::class.java)
            return Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
                .split(":").any { ComponentName.unflattenFromString(it) == listener }
        }

    val hasUsageAccess: Boolean
        get() {
            val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            @Suppress("DEPRECATION")
            val mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), context.packageName)
            return mode == AppOpsManager.MODE_ALLOWED
        }

    /** Minutes on screen and notification count for every app used on [day]. */
    fun activity(day: LocalDate): List<AppActivity> {
        val minutes = if (hasUsageAccess) minutesOnScreen(day) else emptyMap()
        val counts = if (hasNotificationAccess) NotificationCounts.on(context, day) else emptyMap()
        return (minutes.keys + counts.keys)
            .map { AppActivity(it, label(it), minutes[it] ?: 0, counts[it] ?: 0) }
            .filter { it.minutes > 0 || it.notifications > 0 }
            .sortedByDescending { it.minutes }
    }

    private fun minutesOnScreen(day: LocalDate): Map<String, Int> {
        val zone = ZoneId.systemDefault()
        val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = minOf(day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(), System.currentTimeMillis())
        if (end <= start) return emptyMap()

        val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val source = manager.queryEvents(start, end) ?: return emptyMap()
        val events = mutableListOf<UsageEvent>()
        val event = UsageEvents.Event()
        while (source.hasNextEvent()) {
            source.getNextEvent(event)
            val kind = when (event.eventType) {
                EVENT_RESUMED -> UsageEvent.Kind.RESUMED
                EVENT_PAUSED -> UsageEvent.Kind.PAUSED
                EVENT_SCREEN_OFF, EVENT_SHUTDOWN -> UsageEvent.Kind.SCREEN_OFF
                else -> continue
            }
            events += UsageEvent(event.packageName.orEmpty(), event.className.orEmpty(), kind, event.timeStamp)
        }
        val home = context.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY,
        )?.activityInfo?.packageName
        return foregroundMillis(events, start, end)
            .filterKeys { it != home && it != context.packageName && context.packageManager.getLaunchIntentForPackage(it) != null }
            .mapValues { (it.value / 60_000).toInt() }
    }

    private fun label(packageName: String): String = try {
        val packages = context.packageManager
        packages.getApplicationLabel(packages.getApplicationInfo(packageName, 0)).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        packageName
    }

    /**
     * Starts looking for the position now and returns a function that waits for the result. The
     * function blocks for up to the given number of seconds, so call it from a background thread.
     * It returns null when there is no permission or no fix.
     *
     * The two parts are separate for SOS: the search has to begin while the app is on screen, and
     * its result is still the right one if the alert can only be sent much later.
     */
    @SuppressLint("MissingPermission")
    fun startLocating(): (timeoutSeconds: Long) -> GeoPoint? {
        if (!hasLocation) return { null }
        val client = LocationServices.getFusedLocationProviderClient(context)
        val request = CurrentLocationRequest.Builder()
            .setPriority(Priority.PRIORITY_HIGH_ACCURACY)
            .setMaxUpdateAgeMillis(30_000)
            .setDurationMillis(SEARCH_SECONDS * 1000)
            .build()
        // Google Play services reports a missing service, a revoked permission and a timeout
        // through several exception types. All of them mean the same here: no position.
        val lastKnown = runCatching { client.lastLocation }.getOrNull()
        val fresh = runCatching { client.getCurrentLocation(request, null) }.getOrNull()
        return { timeoutSeconds ->
            // An older fix is used only if it is recent enough not to mislead.
            val location = fresh?.let { waitFor(it, timeoutSeconds) }
                ?: lastKnown?.let { waitFor(it, 3) }?.takeIf { System.currentTimeMillis() - it.time < MAX_FIX_AGE_MS }
            location?.let {
                GeoPoint(
                    latitude = it.latitude,
                    longitude = it.longitude,
                    accuracyM = if (it.hasAccuracy()) it.accuracy.toDouble() else null,
                    recordedAt = it.time,
                )
            }
        }
    }

    private fun waitFor(search: Task<Location>, seconds: Long): Location? =
        runCatching { Tasks.await(search, seconds, TimeUnit.SECONDS) }.getOrNull()

    companion object {
        /** A first satellite fix can take this long outdoors; indoors a longer wait rarely helps. */
        const val SEARCH_SECONDS = 45L
        private const val MAX_FIX_AGE_MS = 5 * 60_000L

        // UsageEvents.Event constants; the last two were given names only in API 28 and 29.
        private const val EVENT_RESUMED = 1
        private const val EVENT_PAUSED = 2
        private const val EVENT_SCREEN_OFF = 16
        private const val EVENT_SHUTDOWN = 26
    }
}
