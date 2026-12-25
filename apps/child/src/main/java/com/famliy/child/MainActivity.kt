package com.famliy.child

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices

class MainActivity : ComponentActivity() {
    private val locationPermission = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val allowed = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (allowed) readCurrentLocation()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ChildHome(onEnableLocation = ::requestLocation, onSos = ::sendSos) }
    }

    private fun requestLocation() {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (fine || coarse) readCurrentLocation()
        else locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    private fun readCurrentLocation() {
        LocationServices.getFusedLocationProviderClient(this).lastLocation
            .addOnSuccessListener { loc ->
                // TODO: Send coordinates to the authenticated Famliy API over HTTPS.
                // Location is requested only after the child/guardian-visible permission flow.
            }
    }

    private fun sendSos() {
        // TODO: Create an authenticated SOS event and share location only after permission.
    }
}

@Composable
private fun ChildHome(onEnableLocation: () -> Unit, onSos: () -> Unit) {
    MaterialTheme {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Famliy", style = MaterialTheme.typography.headlineLarge)
            Text("تطبيق الطفل — مشاركة واضحة وبموافقة")
            Text("يظهر التطبيق عند تشغيله، ويشرح البيانات التي يشاركها مع ولي الأمر.")
            Button(onClick = onEnableLocation, modifier = Modifier.fillMaxWidth()) { Text("السماح بمشاركة موقعي") }
            Button(onClick = onSos, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text("طلب مساعدة SOS") }
            Text("الموقع لا يُرسل في الخلفية في هذا الإصدار الأولي.")
        }
    }
}
