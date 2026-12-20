package io.nekohasekai.sagernet.ui

import io.nekohasekai.sagernet.bg.LiveSeries

internal object HomeRates {
    fun summary(series: LiveSeries, field: Int, now: Long): Pair<Double, Double>? {
        var sum = 0.0
        var peak = 0.0
        var count = 0
        for (i in series.lowerBound(now - 60_000) until series.size) {
            val value = series.value(field, i).toDouble()
            if (!value.isFinite() || value < 0) continue
            sum += value
            peak = maxOf(peak, value)
            count++
        }
        return if (count == 0) null else sum / count to peak
    }
}
