package com.famliy.child

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.famliy.shared.arabicAgo
import com.famliy.shared.arabicDuration

class ChildActions(
    val pair: (String) -> Unit,
    val sync: () -> Unit,
    val sos: () -> Unit,
    val callParent: () -> Unit,
    val setSharing: (Boolean) -> Unit,
    val allowSosLocation: () -> Unit,
    val allowBackgroundLocation: () -> Unit,
    val allowBackgroundWork: () -> Unit,
    val notificationSettings: () -> Unit,
    val usageSettings: () -> Unit,
)

private val colors = lightColorScheme(
    primary = Color(0xFF12615A),
    onPrimary = Color.White,
    background = Color(0xFFF4F8F7),
    surface = Color(0xFFF4F8F7),
    surfaceContainerHighest = Color.White,
    error = Color(0xFFB3261E),
)

@Composable
fun ChildApp(ui: ChildUi, busy: Boolean, message: String?, actions: ChildActions) {
    MaterialTheme(colorScheme = colors) {
        // The interface is Arabic whatever language the phone is set to.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            Surface(Modifier.fillMaxSize()) {
                Column(
                    // Insets outside the scroll: the keyboard then shrinks the view instead of covering a field.
                    Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    if (ui.paired) Home(ui, busy, message, actions) else Pairing(busy, message, actions)
                }
            }
        }
    }
}

@Composable
private fun Pairing(busy: Boolean, message: String?, actions: ChildActions) {
    var code by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    Text("ربط هذا الهاتف بولي أمرك", style = MaterialTheme.typography.headlineSmall)
    Text("اطلب من ولي أمرك إنشاء رمز في تطبيق Famliy Parent، ثم اكتبه هنا.")
    WhatIsShared()
    OutlinedTextField(
        value = code,
        onValueChange = { code = it.take(12) },
        label = { Text("رمز الاقتران") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
        modifier = Modifier.fillMaxWidth(),
    )
    ErrorText(message)
    Button(
        onClick = {
            focus.clearFocus() // Closes the keyboard, which would hide the answer.
            actions.pair(code)
        },
        enabled = !busy && code.isNotBlank(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(if (busy) "جارٍ الربط…" else "ربط الهاتف")
    }
}

@Composable
private fun ColumnScope.Home(ui: ChildUi, busy: Boolean, message: String?, actions: ChildActions) {
    Text("مرحباً ${ui.name}", style = MaterialTheme.typography.headlineSmall)

    Button(
        onClick = actions.sos,
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
        modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp),
    ) { Text("طلب مساعدة SOS", style = MaterialTheme.typography.titleLarge) }
    Text(sosText(ui), style = MaterialTheme.typography.bodyMedium)
    if (!ui.location) {
        Text("إذن الموقع غير مفعّل، لذلك لن يصل موقعك مع طلب المساعدة.", style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = actions.allowSosLocation) { Text("السماح بإرسال موقعي مع SOS") }
    }
    if (ui.parentPhone != null) {
        OutlinedButton(onClick = actions.callParent, modifier = Modifier.fillMaxWidth()) { Text("اتصل بولي الأمر") }
    }

    if (!ui.runsInBackground) {
        Section("العمل في الخلفية") {
            Text("من دون هذا الإذن قد يؤخر Android الإرسال ساعات عندما يكون التطبيق مغلقاً.")
            Button(onClick = actions.allowBackgroundWork) { Text("السماح بالعمل في الخلفية") }
        }
    }

    Section("مشاركة موقعي") {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text(if (ui.sharing) "ولي أمرك يرى موقعك" else "موقعك غير مُشارك", Modifier.weight(1f))
            Switch(checked = ui.sharing, onCheckedChange = actions.setSharing)
        }
        if (ui.sharing && !ui.location) Text("إذن الموقع مُلغى من إعدادات Android، لذلك لا يُرسل موقعك.")
        if (ui.sharing && ui.location && !ui.backgroundLocation) {
            Text("يُرسل الموقع الآن فقط عندما يكون التطبيق مفتوحاً.")
            TextButton(onClick = actions.allowBackgroundLocation) { Text("السماح طوال الوقت") }
        }
    }

    Section("وقت استخدام التطبيقات") {
        if (!ui.usageAccess) {
            Text("يحتاج إذن الوصول إلى بيانات الاستخدام.")
            Button(onClick = actions.usageSettings) { Text("فتح الإعدادات") }
            RestrictedHint()
        } else {
            val used = ui.activity.filter { it.minutes > 0 }
            if (used.isEmpty()) Text("لا يوجد استخدام يُذكر اليوم.")
            used.take(8).forEach {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                    Text(it.label, Modifier.weight(1f))
                    Text(arabicDuration(it.minutes))
                }
            }
        }
    }

    Section("عدد الإشعارات") {
        if (ui.notificationAccess) {
            Text("الإذن مفعّل.")
        } else {
            Text("يحتاج إذن الوصول إلى الإشعارات.")
            Button(onClick = actions.notificationSettings) { Text("فتح الإعدادات") }
            RestrictedHint()
        }
    }

    WhatIsShared()
    ErrorText(message)
    Text(
        if (ui.lastSyncAt == 0L) "لم تُرسل بيانات بعد." else "آخر إرسال: ${arabicAgo(ui.lastSyncAt, ui.now)}",
        style = MaterialTheme.typography.bodyMedium,
    )
    OutlinedButton(onClick = actions.sync, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
        Text(if (busy) "جارٍ الإرسال…" else "إرسال الآن")
    }
}

@Composable
private fun WhatIsShared() = Section("ماذا يرى ولي أمرك؟") {
    Text("• أسماء التطبيقات ومدة استخدامها كل يوم")
    Text("• عدد إشعارات كل تطبيق، دون نصها")
    Text("• موقعك، فقط ما دمت تشغّل مشاركته")
    Text("• طلب المساعدة SOS مع موقعك عند إرساله، إن كان إذن الموقع مفعّلاً")
    Text("نص إشعارات واتساب وإنستغرام وتلغرام يُحفظ على هذا الهاتف فقط ولا يُرسل إلى أحد.")
}

private fun sosText(ui: ChildUi): String {
    val sent = arabicAgo(ui.sosAt, ui.now)
    // An answered alert is old news after an hour.
    val state = if (ui.sos == SosState.SEEN && ui.now - ui.sosAt > 3_600_000) SosState.NONE else ui.sos
    return when (state) {
        SosState.NONE ->
            if (ui.parentPhone != null) "يرسل تنبيهاً إلى ولي أمرك ويفتح الاتصال به." else "يرسل تنبيهاً إلى ولي أمرك."
        SosState.SENDING -> "جارٍ إرسال التنبيه… إن انقطع الإنترنت فسيُرسل فور عودته. اتصل هاتفياً إن كان الأمر عاجلاً."
        SosState.WAITING_FOR_NETWORK -> "لم يصل التنبيه بعد وتُعاد المحاولة تلقائياً. اتصل هاتفياً الآن."
        SosState.SENT -> "أُرسل التنبيه $sent، ولم يشاهده ولي أمرك بعد. اتصل هاتفياً إن كان الأمر عاجلاً."
        SosState.SEEN -> "شاهد ولي أمرك التنبيه الذي أُرسل $sent."
    }
}

/** Android blocks these two permissions for apps installed outside a store until this is done. */
@Composable
private fun RestrictedHint() = Text(
    "إن منعك Android من التفعيل: الإعدادات، ثم التطبيقات، ثم Famliy Child، ثم النقاط الثلاث، ثم السماح بالإعدادات المقيّدة.",
    style = MaterialTheme.typography.bodySmall,
)

@Composable
private fun ErrorText(message: String?) {
    if (message != null) Text(message, color = MaterialTheme.colorScheme.error)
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
