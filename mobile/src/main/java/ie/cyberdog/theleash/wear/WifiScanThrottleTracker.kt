package ie.cyberdog.theleash.wear

import kotlin.math.ceil

data class WifiScanBudgetStatus(
    val remainingScans: Int,
    val maxScansPerWindow: Int,
    val secondsUntilNextSlot: Long,
) {
    val isThrottled: Boolean get() = remainingScans <= 0

    fun summaryLabel(): String {
        return if (isThrottled) {
            "Throttled (next fresh scan in ${secondsUntilNextSlot}s)"
        } else {
            "$remainingScans/$maxScansPerWindow fresh scans left (2m window)"
        }
    }
}

class WifiScanThrottleTracker(
    private val maxScans: Int = 4,
    private val windowMs: Long = 120_000L,
) {
    private val timestamps = ArrayDeque<Long>()

    @Synchronized
    fun canTriggerFreshScan(nowElapsedMs: Long): Boolean {
        prune(nowElapsedMs)
        return timestamps.size < maxScans
    }

    @Synchronized
    fun recordAttempt(nowElapsedMs: Long): WifiScanBudgetStatus {
        prune(nowElapsedMs)
        if (timestamps.size < maxScans) {
            timestamps.addLast(nowElapsedMs)
        }
        return buildStatus(nowElapsedMs)
    }

    @Synchronized
    fun status(nowElapsedMs: Long): WifiScanBudgetStatus {
        prune(nowElapsedMs)
        return buildStatus(nowElapsedMs)
    }

    @Synchronized
    fun reset() {
        timestamps.clear()
    }

    private fun prune(nowElapsedMs: Long) {
        while (timestamps.isNotEmpty() && nowElapsedMs - timestamps.first() >= windowMs) {
            timestamps.removeFirst()
        }
    }

    private fun buildStatus(nowElapsedMs: Long): WifiScanBudgetStatus {
        val remaining = (maxScans - timestamps.size).coerceAtLeast(0)
        val secondsUntilNext = if (remaining > 0 || timestamps.isEmpty()) {
            0L
        } else {
            val oldestExpiry = timestamps.first() + windowMs
            val waitMs = (oldestExpiry - nowElapsedMs).coerceAtLeast(1_000L)
            ceil(waitMs / 1000.0).toLong()
        }
        return WifiScanBudgetStatus(
            remainingScans = remaining,
            maxScansPerWindow = maxScans,
            secondsUntilNextSlot = secondsUntilNext,
        )
    }
}
