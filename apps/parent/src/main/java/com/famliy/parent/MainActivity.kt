package com.famliy.parent

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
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
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { canNotify = it }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ParentApp(
                ui = model.ui,
                canNotify = canNotify,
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
                    },
                ),
            )
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                canNotify = SosNotifier.canNotify(applicationContext)
                while (true) {
                    model.refresh()
                    delay(15_000)
                }
            }
        }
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
