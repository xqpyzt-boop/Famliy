package com.famliy.shared

/** "قبل ٣ دقائق" style text with correct Arabic number agreement. */
fun arabicAgo(time: Long, now: Long): String {
    val minutes = (now - time).coerceAtLeast(0L) / 60_000
    return when {
        minutes < 1 -> "الآن"
        minutes < 60 -> "قبل " + counted(minutes, "دقيقة", "دقيقتين", "دقائق")
        minutes < 24 * 60 -> "قبل " + counted(minutes / 60, "ساعة", "ساعتين", "ساعات")
        else -> "قبل " + counted(minutes / (24 * 60), "يوم", "يومين", "أيام")
    }
}

/** Total time such as "ساعتان و5 دقائق". */
fun arabicDuration(minutes: Int): String {
    val hours = (minutes / 60).toLong()
    val rest = (minutes % 60).toLong()
    val hoursText = counted(hours, "ساعة", "ساعتان", "ساعات")
    val restText = counted(rest, "دقيقة", "دقيقتان", "دقائق")
    return when {
        hours == 0L -> restText
        rest == 0L -> hoursText
        else -> "$hoursText و$restText"
    }
}

private fun counted(count: Long, one: String, two: String, few: String): String = when {
    count == 1L -> one
    count == 2L -> two
    count % 100 in 3..10 -> "$count $few"
    else -> "$count $one"
}
