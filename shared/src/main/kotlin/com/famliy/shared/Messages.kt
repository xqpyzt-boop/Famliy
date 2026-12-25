package com.famliy.shared

import java.io.IOException

/** Arabic display text for anything the API can throw. */
fun arabicMessage(error: Throwable): String = when {
    error is ApiException -> when (error.code) {
        "server_not_configured" -> "لم يُربط التطبيق بالخادم بعد."
        "not_signed_in" -> "انتهت الجلسة. سجّل الدخول من جديد."
        "invalid_credentials" -> "البريد أو كلمة المرور غير صحيحة."
        "email_not_confirmed" -> "افتح رسالة التأكيد في بريدك أولاً، ثم سجّل الدخول."
        "user_already_exists", "email_exists" -> "يوجد حساب بهذا البريد. سجّل الدخول بدلاً من ذلك."
        "weak_password" -> "كلمة المرور ضعيفة. اختر كلمة أطول."
        "validation_failed", "email_address_invalid" -> "تحقق من كتابة البريد الإلكتروني."
        "over_request_rate_limit", "over_email_send_rate_limit" -> "محاولات كثيرة. انتظر قليلاً ثم أعد المحاولة."
        "email_address_not_authorized" -> "لا يستطيع الخادم مراسلة هذا البريد. سجّل ببريد حسابك في Supabase."
        "signup_disabled" -> "إنشاء حسابات جديدة متوقف على هذا الخادم."
        "invalid_pairing_code" -> "الرمز غير صحيح أو انتهت صلاحيته. اطلب رمزاً جديداً."
        "device_not_paired" -> "أُلغي ربط هذا الجهاز. اطلب رمز اقتران جديداً."
        "child_not_found" -> "لم يعد هذا الطفل موجوداً في حسابك."
        "too_many_children" -> "وصلت إلى الحد الأقصى لعدد الأطفال."
        else -> "تعذّر تنفيذ الطلب على الخادم. أعد المحاولة بعد قليل."
    }
    error is IOException -> "لا يوجد اتصال بالخادم. تحقق من الإنترنت."
    else -> "حدث خطأ غير متوقع."
}
