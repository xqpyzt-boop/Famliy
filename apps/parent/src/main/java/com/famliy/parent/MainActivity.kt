package com.famliy.parent

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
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
                    Text("بانتظار ربط جهاز الطفل بحساب ولي الأمر")
                }
            }
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("إشعارات واتساب وإنستغرام وتلغرام")
                    Text("ستظهر معاينات الإشعارات التي أتاحها Android بعد تنفيذ الاقتران والمزامنة المشفرة.")
                }
            }
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("بقية التطبيقات")
                    Text("بيانات وصفية فقط: التطبيق ووقت الإشعار وعدده.")
                }
            }
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("الموقع و SOS ووقت الاستخدام")
                    Text("تظهر التقارير بعد ربط الجهازين بخادم Famliy.")
                }
            }
            Text("هذه نسخة واجهة أولية؛ لا تعرض بيانات حقيقية قبل إعداد الخادم وربط الجهازين.")
        }
    }
}
