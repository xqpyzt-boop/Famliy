package com.famliy.child

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/** How many notifications each app posted per day. Keeps today and the day before. */
data class DailyCounts(private val days: Map<String, Map<String, Int>> = emptyMap()) {

    fun on(day: String): Map<String, Int> = days[day].orEmpty()

    fun plusOne(day: String, packageName: String): DailyCounts {
        val today = on(day) + (packageName to (on(day)[packageName] ?: 0) + 1)
        val kept = (days + (day to today)).toSortedMap().entries.toList().takeLast(2)
        return DailyCounts(kept.associate { it.key to it.value })
    }

    fun toJson(): String = JsonObject(
        days.mapValues { (_, counts) -> JsonObject(counts.mapValues { JsonPrimitive(it.value) }) },
    ).toString()

    companion object {
        /** Unreadable data restarts the count instead of crashing the listener. */
        fun fromJson(text: String?): DailyCounts = try {
            val root = Json.parseToJsonElement(text ?: "{}") as? JsonObject
            DailyCounts(root.orEmpty().mapValues { (_, counts) ->
                (counts as? JsonObject).orEmpty().mapValues { (it.value as? JsonPrimitive)?.intOrNull ?: 0 }
            })
        } catch (_: IllegalArgumentException) {
            DailyCounts()
        }
    }
}
