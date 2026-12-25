package com.famliy.child

import com.famliy.child.UsageEvent.Kind.PAUSED
import com.famliy.child.UsageEvent.Kind.RESUMED
import com.famliy.child.UsageEvent.Kind.SCREEN_OFF
import org.junit.Assert.assertEquals
import org.junit.Test

class ChildLogicTest {
    private fun total(vararg events: UsageEvent) = foregroundMillis(events.toList(), start = 1000, end = 2000)

    @Test fun `separate visits add up`() = assertEquals(
        mapOf("game" to 150L),
        total(
            UsageEvent("game", "a", RESUMED, 1100), UsageEvent("game", "a", PAUSED, 1200),
            UsageEvent("game", "a", RESUMED, 1300), UsageEvent("game", "a", PAUSED, 1350),
        ),
    )

    @Test fun `moving between screens of one app is one visit`() = assertEquals(
        mapOf("chat" to 300L),
        total(
            UsageEvent("chat", "list", RESUMED, 1100), UsageEvent("chat", "room", RESUMED, 1200),
            UsageEvent("chat", "list", PAUSED, 1210), UsageEvent("chat", "room", PAUSED, 1400),
        ),
    )

    @Test fun `an app open since before the day counts from its start`() = assertEquals(
        mapOf("video" to 250L), total(UsageEvent("video", "a", PAUSED, 1250)),
    )

    @Test fun `an app still open counts until now`() = assertEquals(
        mapOf("video" to 400L), total(UsageEvent("video", "a", RESUMED, 1600)),
    )

    @Test fun `screen off ends the visit and a late pause is not counted again`() = assertEquals(
        mapOf("video" to 200L),
        total(
            UsageEvent("video", "a", RESUMED, 1100), UsageEvent("", "", SCREEN_OFF, 1300),
            UsageEvent("video", "a", PAUSED, 1900),
        ),
    )

    @Test fun `two apps side by side are both counted`() = assertEquals(
        mapOf("a" to 100L, "b" to 150L),
        total(
            UsageEvent("a", "x", RESUMED, 1100), UsageEvent("b", "x", RESUMED, 1150),
            UsageEvent("a", "x", PAUSED, 1200), UsageEvent("b", "x", PAUSED, 1300),
        ),
    )

    @Test fun `notification counts survive storage and keep two days`() {
        var counts = DailyCounts()
        listOf("2026-12-23", "2026-12-24", "2026-12-24", "2026-12-25").forEach {
            counts = DailyCounts.fromJson(counts.plusOne(it, "com.whatsapp").toJson())
        }
        assertEquals(emptyMap<String, Int>(), counts.on("2026-12-23"))
        assertEquals(mapOf("com.whatsapp" to 2), counts.on("2026-12-24"))
        assertEquals(mapOf("com.whatsapp" to 1), counts.on("2026-12-25"))
    }

    @Test fun `damaged stored counts restart from zero`() {
        listOf(null, "", "not json", "[1]", "{\"2026-12-25\":5}").forEach {
            assertEquals(emptyMap<String, Int>(), DailyCounts.fromJson(it).on("2026-12-25"))
        }
    }
}
