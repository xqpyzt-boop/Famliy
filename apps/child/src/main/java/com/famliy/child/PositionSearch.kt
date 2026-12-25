package com.famliy.child

import com.famliy.shared.GeoPoint
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * One search for the position in which several sources take part: Google Play services, satellites
 * and the network. Some phones have no Google services, satellites fail indoors, and the network is
 * imprecise, so no single source is enough for an SOS.
 *
 * The sources answer from any thread; [first] and [best] block and belong on a background thread.
 */
class PositionSearch(private var sourcesLeft: Int) {
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private var found: GeoPoint? = null
    private var earlier: GeoPoint? = null

    /** A position from shortly before this search. Better than nothing, but any new one replaces it. */
    fun remember(point: GeoPoint) = lock.withLock {
        if (earlier.let { it == null || it.recordedAt < point.recordedAt }) earlier = point
        changed.signalAll()
    }

    /** The one answer of a source; null when it found nothing. */
    fun answer(point: GeoPoint?) = lock.withLock {
        if (point != null && radius(point) < radius(found)) found = point
        sourcesLeft--
        changed.signalAll()
    }

    /** Whatever is known first, however rough, or null when nothing is known in time. */
    fun first(seconds: Long): GeoPoint? = waitUntil(seconds) { found != null || earlier != null }

    /** The first precise position. When none comes in time, the best of the others. */
    fun best(seconds: Long): GeoPoint? = waitUntil(seconds) { radius(found) <= PRECISE_M }

    private fun waitUntil(seconds: Long, satisfied: () -> Boolean): GeoPoint? = lock.withLock {
        var left = TimeUnit.SECONDS.toNanos(seconds)
        while (!satisfied() && sourcesLeft > 0 && left > 0) left = changed.awaitNanos(left)
        found ?: earlier
    }

    private fun radius(point: GeoPoint?): Double = when {
        point == null -> Double.POSITIVE_INFINITY
        else -> point.accuracyM ?: UNKNOWN_M
    }

    private companion object {
        const val PRECISE_M = 100.0

        /** For a source that does not say how precise it is: worse than any that does. */
        const val UNKNOWN_M = 1_000_000.0
    }
}
