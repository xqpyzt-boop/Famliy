package com.famliy.parent

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ParentHome() }
    }
}

@Composable
private fun ParentHome() {
    MaterialTheme {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Famliy", style = MaterialTheme.typography.headlineLarge)
            Text("لوحة ولي الأمر", style = MaterialTheme.typography.titleLarge)
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("حالة جهاز الطفل")
                    Text("بانتظار ربط جهاز الطفل بالخادم")
                }
            }
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("الموقع و SOS")
                    Text("ستظهر آخر مشاركة موقع وطلبات المساعدة هنا بعد ربط الحسابين.")
                }
            }
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("التقارير وأوقات الاستخدام")
                    Text("تقارير نشاط التطبيقات وإعداد الجداول ستُفعّل بعد بناء واجهة API.")
                }
            }
        }
    }
}
