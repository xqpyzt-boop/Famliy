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
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.famliy.shared.AppActivity
import com.famliy.shared.GeoPoint
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import java.time.LocalDate
import java.time.ZoneId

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

    /** Whether Android lets the app's jobs run on time although the app is seldom opened. */
    val runsInBackground: Boolean
        get() = (context.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(context.packageName)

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
     * Starts looking for the position at once, without waiting for it. For SOS the search has to
     * begin while the app is on screen, and its result is still the right one if the alert can
     * only be sent much later. Without permission the search ends immediately with nothing.
     */
    @SuppressLint("MissingPermission")
    fun startLocating(): PositionSearch {
        if (!hasLocation) return PositionSearch(sourcesLeft = 0)
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        val search = PositionSearch(sourcesLeft = providers.size + 1)

        val google = LocationServices.getFusedLocationProviderClient(context)
        val request = CurrentLocationRequest.Builder()
            .setPriority(Priority.PRIORITY_HIGH_ACCURACY)
            .setDurationMillis(SEARCH_SECONDS * 1000)
            .build()
        google.lastLocation.addOnSuccessListener { rememberRecent(search, it) }
        // Fails at once on a phone without Google Play services.
        google.getCurrentLocation(request, null).addOnCompleteListener {
            search.answer(if (it.isSuccessful) it.result?.toGeoPoint() else null)
        }
        for (provider in providers) {
            try {
                rememberRecent(search, manager.getLastKnownLocation(provider))
                LocationManagerCompat.getCurrentLocation(
                    manager, provider, null as CancellationSignal?, ContextCompat.getMainExecutor(context),
                ) { search.answer(it?.toGeoPoint()) }
            } catch (_: SecurityException) {
                search.answer(null) // Satellites need the precise permission.
            } catch (_: IllegalArgumentException) {
                search.answer(null) // This phone has no such source.
            }
        }
        return search
    }

    /** An older position is used only if it is recent enough not to mislead. */
    private fun rememberRecent(search: PositionSearch, location: Location?) {
        if (location != null && System.currentTimeMillis() - location.time < MAX_AGE_MS) search.remember(location.toGeoPoint())
    }

    private fun Location.toGeoPoint() =
        GeoPoint(latitude, longitude, if (hasAccuracy()) accuracy.toDouble() else null, recordedAt = time)

    companion object {
        /** A first satellite fix can take this long outdoors; indoors a longer wait rarely helps. */
        const val SEARCH_SECONDS = 45L
        private const val MAX_AGE_MS = 5 * 60_000L

        // UsageEvents.Event constants; the last two were given names only in API 28 and 29.
        private const val EVENT_RESUMED = 1
        private const val EVENT_PAUSED = 2
        private const val EVENT_SCREEN_OFF = 16
        private const val EVENT_SHUTDOWN = 26
    }
}
