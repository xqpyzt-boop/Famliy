package com.famliy.parent

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.famliy.shared.GeoPoint
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val model: ParentViewModel by viewModels()
    private var canNotify by mutableStateOf(true)
    private var runsInBackground by mutableStateOf(true)
    private val batteryQuestion = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { readPermissions() }
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        readPermissions()
        // After repeated refusals Android stops asking, and only its settings screen can help.
        if (!canNotify && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) openNotificationSettings()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Dark icons in dark mode too, because the screens are always light.
        val bars = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        setContent {
            ParentApp(
                ui = model.ui,
                canNotify = canNotify,
                runsInBackground = runsInBackground,
                actions = ParentActions(
                    signIn = { email, password -> model.signIn(email, password) },
                    signUp = { email, password -> model.signUp(email, password) },
                    signOut = { model.signOut() },
                    addChild = { name, phone -> model.addChild(name, phone) },
                    select = { model.select(it) },
                    createCode = { model.createCode(it) },
                    acknowledge = { model.acknowledge(it) },
                    removeChild = { model.removeChild(it) },
                    openMap = ::openMap,
                    allowNotifications = {
                        if (Build.VERSION.SDK_INT >= 33) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        else openNotificationSettings()
                    },
                    allowBackgroundWork = ::allowBackgroundWork,
                ),
            )
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    readPermissions()
                    model.refresh()
                    delay(15_000)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        SosNotifier.seen(this)
    }

    /** Called for every touch. */
    override fun onUserInteraction() {
        super.onUserInteraction()
        SosNotifier.seen(this)
    }

    private fun readPermissions() {
        canNotify = SosNotifier.canNotify(this)
        runsInBackground = (getSystemService(POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)
    }

    private fun allowBackgroundWork() {
        try {
            batteryQuestion.launch(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.fromParts("package", packageName, null)),
            )
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private fun openNotificationSettings() {
        startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
        )
    }

    private fun openMap(point: GeoPoint) {
        val url = "https://www.google.com/maps/search/?api=1&query=${point.latitude},${point.longitude}"
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            // No map app and no browser: the coordinates stay readable on the screen.
        }
    }
}
