package com.nexus.os

/** Display-only helpers. Never create candles or fill missing timestamps. */
internal object ChartViewport {
    fun fit(total: Int, slots: List<Int>): Int {
        require(total > 0)
        val earliest = slots.filter { it in 0 until total }.minOrNull() ?: return total
        return (total - earliest + 2).coerceIn(minOf(10, total), total)
    }

    fun left(total: Int, count: Int, offset: Int): Int =
        (total - count - offset).coerceIn(0, total - count)

    fun zoom(count: Int, total: Int, factor: Float): Int {
        if (!factor.isFinite() || factor <= 0f) return count
        return (count / factor).coerceIn(minOf(10, total).toFloat(), total.toFloat()).toInt()
    }

    /** EMA is restarted after every missing bucket, with a full new warm-up. */
    fun ema(points: List<Pair<Long, Double>>, step: Long, period: Int = 9): Map<Long, Double> {
        require(step > 0 && period > 0)
        val result = linkedMapOf<Long, Double>()
        var previous: Long? = null
        var count = 0
        var sum = 0.0
        var ema = 0.0
        val alpha = 2.0 / (period + 1)
        for ((time, value) in points.sortedBy { it.first }) {
            if (!value.isFinite() || value <= 0.0) continue
            if (previous == null || time - previous != step) {
                count = 0
                sum = 0.0
            }
            count++
            if (count <= period) {
                sum += value
                if (count == period) ema = sum / period
            } else {
                ema += alpha * (value - ema)
            }
            if (count >= period) result[time] = ema
            previous = time
        }
        return result
    }
}
