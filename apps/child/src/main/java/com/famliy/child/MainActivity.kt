package com.famliy.child

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val model: ChildViewModel by viewModels()

    private val sharingPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val allowed = DeviceReader(this).hasLocation
        if (allowed) model.setSharing(true)
        afterAnswer(Manifest.permission.ACCESS_FINE_LOCATION, allowed)
    }
    private val sosPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        afterAnswer(Manifest.permission.ACCESS_FINE_LOCATION, DeviceReader(this).hasLocation)
    }
    private val backgroundPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        afterAnswer(Manifest.permission.ACCESS_BACKGROUND_LOCATION, allowed)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Dark icons in dark mode too, because the screens are always light.
        val bars = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        setContent {
            ChildApp(
                ui = model.ui,
                busy = model.busy,
                message = model.message,
                actions = ChildActions(
                    pair = { model.pair(it) },
                    sync = { model.sync() },
                    sos = ::sendSos,
                    callParent = ::callParent,
                    setSharing = ::setSharing,
                    allowSosLocation = { sosPermission.launch(locationPermissions) },
                    allowBackgroundLocation = ::allowBackgroundLocation,
                    allowBackgroundWork = ::allowBackgroundWork,
                    notificationSettings = { openSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) },
                    usageSettings = { openSettings(Settings.ACTION_USAGE_ACCESS_SETTINGS) },
                ),
            )
        }
        lifecycleScope.launch {
            // Runs on every return to the screen, for example from Android's settings.
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                model.refresh()
                if (model.ui.paired) {
                    ChildSync.schedule(applicationContext)
                    model.sync()
                }
                while (true) {
                    delay(3_000)
                    model.refresh()
                    model.checkSos()
                }
            }
        }
    }

    /** The phone call is the part that works at once, so the dialer opens without waiting for the server. */
    private fun sendSos() {
        model.sendSos()
        callParent()
    }

    private fun callParent() {
        val phone = model.ui.parentPhone ?: return
        try {
            startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", phone, null)))
        } catch (_: ActivityNotFoundException) {
            // A tablet without a dialer. The alert itself is sent regardless.
        }
    }

    private fun setSharing(on: Boolean) {
        when {
            !on || (DeviceReader(this).hasLocation && Build.VERSION.SDK_INT < 33) -> model.setSharing(on)
            // The third permission is for the standing notice that sharing is on.
            Build.VERSION.SDK_INT >= 33 ->
                sharingPermission.launch(locationPermissions + Manifest.permission.POST_NOTIFICATIONS)
            else -> sharingPermission.launch(locationPermissions)
        }
    }

    private fun afterAnswer(permission: String, allowed: Boolean) {
        model.refresh()
        // After repeated refusals Android stops asking, and only its settings screen can help.
        if (!allowed && !shouldShowRequestPermissionRationale(permission)) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }
    }

    private fun allowBackgroundLocation() {
        if (Build.VERSION.SDK_INT >= 29) backgroundPermission.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
    }

    private fun allowBackgroundWork() {
        try {
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.fromParts("package", packageName, null)),
            )
        } catch (_: ActivityNotFoundException) {
            openSettings(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        }
    }

    private fun openSettings(action: String) {
        try {
            startActivity(Intent(action))
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private companion object {
        val locationPermissions =
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    }
}
