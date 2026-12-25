package com.famliy.child
import android.Manifest
import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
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
import java.util.Calendar

class MainActivity : ComponentActivity() {
 private val locationPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
  if (grants[Manifest.permission.ACCESS_FINE_LOCATION] == true || grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true) readCurrentLocation()
 }
 override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); setContent {
  var usage by remember { mutableStateOf(emptyList<Pair<String,Long>>()) }
  var notif by remember { mutableStateOf(false) }; var usageAllowed by remember { mutableStateOf(false) }
  fun refresh() { notif=isNotificationAccessEnabled(); usageAllowed=hasUsageAccess(); usage=if(usageAllowed) todayUsage() else emptyList() }
  LaunchedEffect(Unit) { refresh() }
  ChildHome(::requestLocation, ::sendSos, notif, usageAllowed, usage,
   { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
   { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }, { refresh() })
 } }
 private fun isNotificationAccessEnabled(): Boolean {
  val enabled=Settings.Secure.getString(contentResolver,"enabled_notification_listeners") ?: return false
  return enabled.split(":").any { it.equals(componentName.flattenToString(),true) }
 }
 private fun hasUsageAccess(): Boolean {
  val ops=getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
  @Suppress("DEPRECATION")
  return ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,android.os.Process.myUid(),packageName)==AppOpsManager.MODE_ALLOWED
 }
 private fun todayUsage(): List<Pair<String,Long>> {
  val start=Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY,0); set(Calendar.MINUTE,0); set(Calendar.SECOND,0); set(Calendar.MILLISECOND,0) }.timeInMillis
  val manager=getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
  return manager.queryUsageStats(UsageStatsManager.INTERVAL_DAILY,start,System.currentTimeMillis())
   .filter { it.totalTimeInForeground>0 }.sortedByDescending { it.totalTimeInForeground }.take(15)
   .map { Pair(it.packageName,it.totalTimeInForeground) }
 }
 private fun requestLocation() {
  val fine=ContextCompat.checkSelfPermission(this,Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED
  val coarse=ContextCompat.checkSelfPermission(this,Manifest.permission.ACCESS_COARSE_LOCATION)==PackageManager.PERMISSION_GRANTED
  if(fine||coarse) readCurrentLocation() else locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION))
 }
 private fun readCurrentLocation() { LocationServices.getFusedLocationProviderClient(this).lastLocation.addOnSuccessListener { /* TODO: authenticated API sync */ } }
 private fun sendSos() { /* TODO: authenticated SOS API */ }
}
@Composable
private fun ChildHome(onLocation:()->Unit,onSos:()->Unit,notif:Boolean,usageAllowed:Boolean,usage:List<Pair<String,Long>>,onNotifSettings:()->Unit,onUsageSettings:()->Unit,onRefresh:()->Unit) {
 MaterialTheme { Column(Modifier.fillMaxSize().padding(24.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
  Text("Famliy",style=MaterialTheme.typography.headlineLarge)
  Text("تطبيق الطفل — مشاركة واضحة وبموافقة")
  Button(onClick=onLocation,modifier=Modifier.fillMaxWidth()){Text("السماح بمشاركة موقعي")}
  Button(onClick=onSos,modifier=Modifier.fillMaxWidth(),colors=ButtonDefaults.buttonColors(containerColor=MaterialTheme.colorScheme.error)){Text("طلب مساعدة SOS")}
  HorizontalDivider()
  Text("الإشعارات",style=MaterialTheme.typography.titleMedium)
  Text(if(notif) "الإذن مفعّل: يحفظ نص الإشعارات الظاهر لواتساب وإنستغرام وتلغرام، وبيانات وصفية لبقية التطبيقات." else "فعّل إذن الوصول إلى الإشعارات من إعدادات Android.")
  Button(onClick=onNotifSettings,modifier=Modifier.fillMaxWidth()){Text("إعداد إذن الإشعارات")}
  HorizontalDivider()
  Text("مدة استخدام التطبيقات اليوم",style=MaterialTheme.typography.titleMedium)
  Text(if(usageAllowed) "إذن إحصاءات الاستخدام مفعّل." else "اسمح بالوصول إلى بيانات الاستخدام من إعدادات Android.")
  Button(onClick=onUsageSettings,modifier=Modifier.fillMaxWidth()){Text("إعداد إذن وقت الاستخدام")}
  Button(onClick=onRefresh,modifier=Modifier.fillMaxWidth()){Text("تحديث التقرير")}
  usage.forEach { item -> Text(item.first+" — "+(item.second/60000)+" دقيقة") }
  Text("محتوى الإشعارات المحددة يُحفظ محلياً حالياً. لا يمكن استعادة النص المخفي أو غير المتاح في إشعار Android. لم تُربط المزامنة مع ولي الأمر بعد.")
 } }
}