package com.famliy.parent

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.famliy.shared.AppActivity
import com.famliy.shared.ChildStatus
import com.famliy.shared.GeoPoint
import com.famliy.shared.arabicAgo
import com.famliy.shared.arabicDuration
import com.famliy.shared.normalizedPhone
import java.util.Locale

class ParentActions(
    val signIn: (String, String) -> Unit,
    val signUp: (String, String) -> Unit,
    val signOut: () -> Unit,
    val addChild: (String, String) -> Unit,
    val select: (String?) -> Unit,
    val createCode: (String) -> Unit,
    val acknowledge: (String) -> Unit,
    val removeChild: (String) -> Unit,
    val openMap: (GeoPoint) -> Unit,
    val allowNotifications: () -> Unit,
    val allowBackgroundWork: () -> Unit,
)

private const val MIN_PASSWORD = 8

private val colors = lightColorScheme(
    primary = Color(0xFF12615A),
    onPrimary = Color.White,
    background = Color(0xFFF4F8F7),
    surface = Color(0xFFF4F8F7),
    surfaceContainerHighest = Color.White,
    error = Color(0xFFB3261E),
)

@Composable
fun ParentApp(ui: ParentUi, canNotify: Boolean, runsInBackground: Boolean, actions: ParentActions) {
    MaterialTheme(colorScheme = colors) {
        // The interface is Arabic whatever language the phone is set to.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Surface(Modifier.fillMaxSize()) {
                Column(
                    // Insets outside the scroll: the keyboard then shrinks the view instead of covering a field.
                    Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    val selected = ui.selected
                    when {
                        !ui.signedIn -> SignIn(ui, actions)
                        selected != null -> ChildDetails(ui, selected, actions)
                        else -> Children(ui, canNotify, runsInBackground, actions)
                    }
                }
            }
        }
    }
}

@Composable
private fun SignIn(ui: ParentUi, actions: ParentActions) {
    var email by rememberSaveable { mutableStateOf("") }
    // Not saveable: a password must not be written into the saved screen state.
    var password by remember { mutableStateOf("") }
    val focus = LocalFocusManager.current
    Text("Famliy", style = MaterialTheme.typography.headlineLarge)
    Text("لوحة ولي الأمر", style = MaterialTheme.typography.titleLarge)
    if (!ui.configured) Text("لم تُربط هذه النسخة بالخادم بعد، لذلك لا يعمل تسجيل الدخول.", color = MaterialTheme.colorScheme.error)
    OutlinedTextField(
        value = email, onValueChange = { email = it }, label = { Text("البريد الإلكتروني") }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = password, onValueChange = { password = it }, label = { Text("كلمة المرور") }, singleLine = true,
        supportingText = { Text("$MIN_PASSWORD أحرف على الأقل للحساب الجديد") },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth(),
    )
    Message(ui.message)
    val ready = !ui.busy && ui.configured && email.isNotBlank()
    // Clearing the focus closes the keyboard, which would hide the answer.
    Button(
        onClick = { focus.clearFocus(); actions.signIn(email, password) },
        enabled = ready && password.isNotEmpty(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(if (ui.busy) "لحظة…" else "تسجيل الدخول")
    }
    OutlinedButton(
        onClick = { focus.clearFocus(); actions.signUp(email, password) },
        enabled = ready && password.length >= MIN_PASSWORD,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text("إنشاء حساب جديد")
    }
}

@Composable
private fun Children(ui: ParentUi, canNotify: Boolean, runsInBackground: Boolean, actions: ParentActions) {
    var adding by rememberSaveable { mutableStateOf(false) }
    val children = ui.children
    Text("أطفالي", style = MaterialTheme.typography.headlineSmall)
    Message(ui.refreshError)
    if (!canNotify) {
        Section("تنبيهات SOS متوقفة") {
            Text("اسمح بالإشعارات لتصلك طلبات المساعدة.")
            Button(onClick = actions.allowNotifications) { Text("السماح بالإشعارات") }
        }
    }
    if (!runsInBackground) {
        Section("قد تتأخر تنبيهات SOS ساعات") {
            Text("اسمح لـ Famliy بالعمل في الخلفية كي يفحص طلبات المساعدة والتطبيق مغلق.")
            Button(onClick = actions.allowBackgroundWork) { Text("السماح بالعمل في الخلفية") }
        }
    }
    when {
        children == null -> Text(if (ui.refreshError == null) "جارٍ التحميل…" else "لم تُحمّل البيانات بعد.")
        children.isEmpty() -> Text("لم تضف طفلاً بعد. أضف طفلاً للحصول على رمز ربط هاتفه.")
        else -> children.forEach { child ->
            SosCards(child, ui, actions)
            Section(child.name) {
                Text(status(child, ui.now))
                Button(onClick = { actions.select(child.id) }) { Text("عرض التفاصيل") }
            }
        }
    }
    Message(ui.message)
    if (adding) {
        AddChild(ui.busy, onCancel = { adding = false }, onAdd = actions.addChild)
    } else {
        OutlinedButton(onClick = { adding = true }, enabled = children != null, modifier = Modifier.fillMaxWidth()) { Text("إضافة طفل") }
    }
    Text(
        "يرنّ تنبيه SOS كالمنبّه حتى والهاتف صامت. وعند إغلاق التطبيق قد يتأخر 15 دقيقة أو أكثر، فالاتصال الهاتفي هو الأسرع دائماً.",
        style = MaterialTheme.typography.bodyMedium,
    )
    TextButton(onClick = actions.signOut) { Text("تسجيل الخروج (${ui.email})") }
}

@Composable
private fun AddChild(busy: Boolean, onCancel: () -> Unit, onAdd: (String, String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var phone by rememberSaveable { mutableStateOf("") }
    val phoneOk = phone.isBlank() || normalizedPhone(phone) != null
    val focus = LocalFocusManager.current
    Section("إضافة طفل") {
        OutlinedTextField(
            value = name, onValueChange = { name = it.take(60) }, label = { Text("اسم الطفل") },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = phone, onValueChange = { phone = it.take(24) }, label = { Text("رقم هاتفك أنت") }, singleLine = true,
            isError = !phoneOk,
            supportingText = { Text(if (phoneOk) "يتصل به طفلك عند الضغط على SOS" else "اكتب الرقم كاملاً، مثل +9647700000000") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { focus.clearFocus(); onAdd(name, normalizedPhone(phone).orEmpty()) },
                enabled = !busy && name.isNotBlank() && phoneOk,
            ) { Text("إضافة وإنشاء رمز") }
            TextButton(onClick = onCancel) { Text("إلغاء") }
        }
    }
}

@Composable
private fun ChildDetails(ui: ParentUi, child: ChildStatus, actions: ParentActions) {
    var confirmRemoval by rememberSaveable { mutableStateOf(false) }
    BackHandler { actions.select(null) }
    TextButton(onClick = { actions.select(null) }) { Text("رجوع إلى القائمة") }
    Text(child.name, style = MaterialTheme.typography.headlineSmall)
    Text(status(child, ui.now))
    Message(ui.refreshError)
    Message(ui.message)
    SosCards(child, ui, actions)

    val code = ui.code
    if (code != null) {
        Section("رمز الاقتران") {
            Text(
                "${code.code.take(4)}-${code.code.drop(4)}",
                style = MaterialTheme.typography.headlineLarge.copy(textDirection = TextDirection.Ltr),
            )
            Text("اكتبه في تطبيق Famliy Child على هاتف ${child.name}. يعمل مرة واحدة خلال 15 دقيقة.")
        }
    }

    if (child.paired) {
        Section("الموقع") {
            val point = child.location
            when {
                !child.locationSharing -> Text("مشاركة الموقع متوقفة في هاتف ${child.name}.")
                point == null -> Text("المشاركة مفعّلة، ولم يصل موقع بعد.")
                else -> Position(point, ui.now, actions)
            }
        }
        val activity = ui.activity
        Section("وقت الاستخدام اليوم") {
            when {
                !child.usageAccess -> Text("لم يُمنح إذن بيانات الاستخدام في هاتف ${child.name}.")
                activity == null -> Text("جارٍ التحميل…")
                else -> Usage(activity)
            }
        }
        Section("عدد الإشعارات اليوم") {
            when {
                !child.notificationAccess -> Text("لم يُمنح إذن الإشعارات في هاتف ${child.name}.")
                activity == null -> Text("جارٍ التحميل…")
                else -> Notifications(activity)
            }
        }
    }

    OutlinedButton(onClick = { actions.createCode(child.id) }, enabled = !ui.busy, modifier = Modifier.fillMaxWidth()) {
        Text(if (child.paired) "ربط هاتف آخر بدلاً من الحالي" else "إنشاء رمز جديد")
    }
    TextButton(onClick = { confirmRemoval = true }, enabled = !ui.busy) {
        Text("حذف ${child.name} وكل بياناته", color = MaterialTheme.colorScheme.error)
    }
    if (confirmRemoval) {
        AlertDialog(
            onDismissRequest = { confirmRemoval = false },
            title = { Text("حذف ${child.name}؟") },
            text = { Text("تُحذف كل البيانات من الخادم ويُلغى ربط الهاتف. لا يمكن التراجع عن ذلك.") },
            confirmButton = {
                TextButton(onClick = { confirmRemoval = false; actions.removeChild(child.id) }) {
                    Text("حذف", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmRemoval = false }) { Text("إلغاء") } },
        )
    }
}

@Composable
private fun SosCards(child: ChildStatus, ui: ParentUi, actions: ParentActions) = child.openSos.forEach { sos ->
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.error, contentColor = Color.White),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("${child.name} يطلب المساعدة", style = MaterialTheme.typography.titleLarge)
            Text("أُرسل ${arabicAgo(sos.createdAt, ui.now)}")
            val point = sos.location
            val button = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = MaterialTheme.colorScheme.error)
            if (point == null) Text("لم يصل موقع مع الطلب.")
            else Button(onClick = { actions.openMap(point) }, colors = button) { Text("فتح موقعه على الخريطة") }
            Button(onClick = { actions.acknowledge(sos.id) }, enabled = !ui.busy, colors = button) { Text("شاهدت الطلب") }
        }
    }
}

@Composable
private fun Position(point: GeoPoint, now: Long, actions: ParentActions) {
    val accuracy = point.accuracyM?.let { "، بدقة ${it.toInt()} م تقريباً" }.orEmpty()
    Text("آخر موقع ${arabicAgo(point.recordedAt, now)}$accuracy")
    Text(
        String.format(Locale.ROOT, "%.5f, %.5f", point.latitude, point.longitude),
        style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr),
    )
    Button(onClick = { actions.openMap(point) }) { Text("فتح على الخريطة") }
}

@Composable
private fun Usage(activity: List<AppActivity>) {
    val used = activity.filter { it.minutes > 0 }.sortedByDescending { it.minutes }
    if (used.isEmpty()) {
        Text("لا يوجد استخدام يُذكر اليوم.")
        return
    }
    Text("المجموع: ${arabicDuration(used.sumOf { it.minutes })}")
    used.take(15).forEach { Line(it.label, arabicDuration(it.minutes)) }
}

@Composable
private fun Notifications(activity: List<AppActivity>) {
    val apps = activity.filter { it.notifications > 0 }.sortedByDescending { it.notifications }
    if (apps.isEmpty()) Text("لا توجد إشعارات اليوم.")
    apps.take(15).forEach { Line(it.label, it.notifications.toString()) }
}

@Composable
private fun Line(label: String, value: String) = Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
    Text(label, Modifier.weight(1f))
    Text(value)
}

@Composable
private fun Message(notice: Notice?) {
    if (notice == null) return
    Text(notice.text, color = if (notice.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

private fun status(child: ChildStatus, now: Long): String {
    val seen = child.lastSeenAt
    return when {
        !child.paired -> "بانتظار ربط الهاتف"
        seen == null -> "الهاتف مربوط"
        else -> "آخر اتصال: ${arabicAgo(seen, now)}"
    }
}
