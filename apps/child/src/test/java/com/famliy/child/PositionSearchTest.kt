package com.famliy.child

import com.famliy.shared.GeoPoint
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PositionSearchTest {
    private fun point(accuracy: Double?, at: Long = 0) = GeoPoint(33.0, 44.0, accuracy, at)
    private val rough = point(1500.0)
    private val precise = point(12.0)

    private fun seconds(work: () -> Unit): Double {
        val start = System.nanoTime()
        work()
        return (System.nanoTime() - start) / 1e9
    }

    @Test fun `without permission the search ends at once`() {
        val search = PositionSearch(sourcesLeft = 0)
        assertTrue(seconds { assertNull(search.first(5)); assertNull(search.best(5)) } < 1)
    }

    @Test fun `a rough position is available first and a precise one replaces it`() {
        val search = PositionSearch(sourcesLeft = 3)
        search.answer(rough)
        assertEquals(rough, search.first(5))
        thread { Thread.sleep(200); search.answer(precise) }
        assertEquals(precise, search.best(5))
    }

    @Test fun `a later rough answer does not replace a precise one`() {
        val search = PositionSearch(sourcesLeft = 2)
        search.answer(precise)
        search.answer(rough)
        assertEquals(precise, search.best(5))
    }

    @Test fun `when every source has answered nobody waits for the time to pass`() {
        val search = PositionSearch(sourcesLeft = 2)
        search.answer(null)
        thread { Thread.sleep(200); search.answer(rough) }
        assertTrue(seconds { assertEquals(rough, search.best(30)) } < 5)
    }

    @Test fun `silent sources delay the answer only until the time is up`() {
        val search = PositionSearch(sourcesLeft = 2)
        search.answer(rough)
        val waited = seconds { assertEquals(rough, search.best(1)) }
        assertTrue("$waited", waited in 0.9..4.0)
    }

    @Test fun `an earlier position helps until a new one comes`() {
        val search = PositionSearch(sourcesLeft = 2)
        search.remember(point(5.0, at = 100))
        search.remember(point(5.0, at = 50))
        assertEquals(100L, search.first(5)?.recordedAt)
        search.answer(rough)
        search.answer(null)
        assertEquals(rough, search.best(5))
    }

    @Test fun `a source that does not state its accuracy is better than none`() {
        val search = PositionSearch(sourcesLeft = 2)
        search.answer(point(null))
        search.answer(null)
        assertEquals(point(null), search.best(5))
    }
}
