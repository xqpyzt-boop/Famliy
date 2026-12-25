package com.famliy.child

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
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

    private val locationPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (DeviceReader(this).hasLocation) model.setSharing(true) else model.refresh()
    }
    private val backgroundPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { model.refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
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
                    allowBackgroundLocation = ::allowBackgroundLocation,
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
            else -> locationPermission.launch(
                buildList {
                    add(Manifest.permission.ACCESS_FINE_LOCATION)
                    add(Manifest.permission.ACCESS_COARSE_LOCATION)
                    // For the standing notice that sharing is on.
                    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
                }.toTypedArray(),
            )
        }
    }

    private fun allowBackgroundLocation() {
        if (Build.VERSION.SDK_INT >= 29) backgroundPermission.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
    }

    private fun openSettings(action: String) {
        try {
            startActivity(Intent(action))
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }
}
