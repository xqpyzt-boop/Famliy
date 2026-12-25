package com.famliy.child

data class UsageEvent(val packageName: String, val activity: String, val kind: Kind, val time: Long) {
    enum class Kind { RESUMED, PAUSED, SCREEN_OFF }
}

/**
 * Time each app spent on screen between [start] and [end], from Android's own usage events.
 *
 * Android's ready-made daily totals do not begin at local midnight, so they can include part of
 * the day before. [events] must be in time order.
 */
fun foregroundMillis(events: List<UsageEvent>, start: Long, end: Long): Map<String, Long> {
    val totals = mutableMapOf<String, Long>()
    val openedAt = mutableMapOf<String, Long>()
    val openActivities = mutableMapOf<String, MutableSet<String>>()

    fun close(packageName: String, time: Long) {
        openActivities.remove(packageName)
        val since = openedAt.remove(packageName) ?: return
        totals[packageName] = (totals[packageName] ?: 0L) + (time - since).coerceAtLeast(0L)
    }

    for (event in events) {
        val open = openActivities[event.packageName]
        when (event.kind) {
            UsageEvent.Kind.RESUMED -> {
                if (open == null) openedAt[event.packageName] = event.time
                openActivities.getOrPut(event.packageName) { mutableSetOf() } += event.activity
            }
            UsageEvent.Kind.PAUSED -> when {
                // Moving between two screens of one app resumes the next before or after this pause.
                open != null -> {
                    open -= event.activity
                    if (open.isEmpty()) close(event.packageName, event.time)
                }
                // First sign of this app: it was already on screen when the day began.
                event.packageName !in totals ->
                    totals[event.packageName] = (event.time - start).coerceAtLeast(0L)
            }
            UsageEvent.Kind.SCREEN_OFF -> openedAt.keys.toList().forEach { close(it, event.time) }
        }
    }
    openedAt.keys.toList().forEach { close(it, end) }
    return totals
}
