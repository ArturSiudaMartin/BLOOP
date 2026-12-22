// The heart-rate chart, zone colours, and average/max/min calculations for activities and sleep.
package dev.whoop4.bloop.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dev.whoop4.bloop.analytics.HrPoint
import dev.whoop4.bloop.analytics.Strain
import dev.whoop4.bloop.analytics.Zones
import dev.whoop4.bloop.ui.theme.BloopColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.ceil
import kotlinx.coroutines.flow.first

private const val GAP_MS = 60_000L   // a longer gap in the data breaks the chart line
private const val MAX_DT_MS = 5_000L // a sample counts for the time until the next one, at most this
internal val ZONE_COLORS = listOf(BloopColors.Muted, BloopColors.Sleep, BloopColors.Recovery, BloopColors.Caution, BloopColors.Strain)

data class SessionStats(val avg: Double, val max: Int, val min: Int, val minutesWithData: Double, val zoneMinutes: List<Double>?)

/** Simple stats over the samples (≈1 per second). Zones only when bpm bounds or a max HR are known. */
internal fun sessionStats(hr: List<HrPoint>, zoneOf: ((Int) -> Int)?): SessionStats? {
    if (hr.isEmpty()) return null
    val zones = DoubleArray(6)
    var covered = 0L
    for (i in hr.indices) {
        val next = if (i + 1 < hr.size) hr[i + 1].tsMs else hr[i].tsMs + 1000
        val dt = (next - hr[i].tsMs).coerceIn(0, MAX_DT_MS)
        covered += dt
        zoneOf?.let { zones[it(hr[i].hr)] += dt / 60_000.0 }
    }
    return SessionStats(hr.map { it.hr }.average(), hr.maxOf { it.hr }, hr.minOf { it.hr }, covered / 60_000.0, zoneOf?.let { zones.toList() })
}

/**
 * Heart rate over the session, averaged into time buckets; gaps over a minute break the line. Touch and hold (or tap)
 * shows the nearest sample's time and bpm. With [selectedZone], the parts in that zone are coloured and shaded.
 * [shade] ranges (e.g. awake periods of a night) are drawn as light bands behind the line.
 */
@Composable
internal fun HrChart(hr: List<HrPoint>, from: Long, to: Long, avg: Double, zoneOf: ((Int) -> Int)?, selectedZone: Int?,
                     shade: List<Pair<Long, Long>> = emptyList(), shadeColor: Color = BloopColors.Caution) {
    val tm = rememberTextMeasurer()
    val label = MaterialTheme.typography.labelSmall.copy(color = BloopColors.Muted)
    val tipStyle = MaterialTheme.typography.labelSmall.copy(color = BloopColors.OnSurface)
    val n = 300
    val span = (to - from).coerceAtLeast(1)
    val buckets = remember(hr, from, to) {
        val sum = DoubleArray(n); val cnt = IntArray(n)
        for (p in hr) {
            val i = (((p.tsMs - from).toDouble() / span) * n).toInt().coerceIn(0, n - 1)
            sum[i] += p.hr; cnt[i]++
        }
        List(n) { if (cnt[it] > 0) (sum[it] / cnt[it]).toFloat() else null }
    }
    val times = remember(hr) { LongArray(hr.size) { hr[it].tsMs } }
    var touchX by remember { mutableStateOf<Float?>(null) }
    val lo = (hr.minOf { it.hr } - 5).coerceAtLeast(0).toFloat()
    val hi = (hr.maxOf { it.hr } + 5).toFloat()
    val tipFmt = remember { DateTimeFormatter.ofPattern("HH:mm:ss") }

    val shield = dev.whoop4.bloop.ui.LocalSwipeShield.current
    Canvas(
        Modifier.fillMaxWidth().height(220.dp)
            // A touch that starts on the chart belongs to the chart until the finger lifts: no swipe-back, no tab change.
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false); shield.touched = true } }
            // Sliding sideways along it scrubs the readout straight away (and keeps the drag from the tab pager);
            // up-and-down still scrolls the page.
            .pointerInput(hr) {
                detectHorizontalDragGestures(
                    onDragStart = { touchX = it.x },
                    onDragEnd = { touchX = null },
                    onDragCancel = { touchX = null },
                ) { change, _ -> touchX = change.position.x; change.consume() }
            }
            .pointerInput(hr) { detectTapGestures(onTap = { touchX = if (touchX == null) it.x else null }) },
    ) {
        val left = 30.dp.toPx(); val top = 26.dp.toPx(); val bottom = 18.dp.toPx()
        val w = size.width - left; val h = size.height - top - bottom
        fun y(v: Float) = top + h - (v - lo) / (hi - lo) * h
        fun x(t: Long) = left + (t - from).toFloat() / span * w
        fun bx(i: Int) = left + (i + 0.5f) / n * w
        val bucketMs = span.toDouble() / n
        val inZone = { v: Float -> selectedZone != null && zoneOf != null && zoneOf(v.toInt()) == selectedZone }

        // horizontal grid with bpm labels
        val step = listOf(5f, 10f, 20f, 25f, 50f).first { (hi - lo) / it <= 5 }
        var g = ceil(lo / step) * step
        while (g <= hi) {
            drawLine(BloopColors.Outline, Offset(left, y(g)), Offset(size.width, y(g)), 1f)
            drawText(tm, "%.0f".format(g), Offset(0f, y(g) - 7.dp.toPx()), label)
            g += step
        }
        // time labels: start, middle, end
        for ((t, anchor) in listOf(from to 0f, (from + span / 2) to 0.5f, to to 1f)) {
            val m = tm.measure(clock(t), label)
            drawText(m, topLeft = Offset((x(t) - m.size.width * anchor).coerceIn(left, size.width - m.size.width), size.height - m.size.height))
        }

        for ((a, b) in shade) {
            val xa = x(a.coerceIn(from, to)); val xb = x(b.coerceIn(from, to))
            if (xb > xa) drawRect(shadeColor.copy(alpha = 0.16f), Offset(xa, top), Size(xb - xa, h))
        }
        val zoneColor = selectedZone?.let { ZONE_COLORS[it - 1] }
        // shade the time spent in the selected zone
        if (zoneColor != null) buckets.forEachIndexed { i, v ->
            if (v != null && inZone(v)) drawRect(zoneColor.copy(alpha = 0.14f), Offset(left + i.toFloat() / n * w, top), Size(w / n + 0.5f, h))
        }
        // the heart-rate line (dimmed while a zone is selected), then the selected zone's parts on top
        fun line(keep: (Float) -> Boolean, color: Color, width: Float) {
            val path = Path()
            var last = -1
            buckets.forEachIndexed { i, v ->
                if (v == null || !keep(v)) { if (v != null) last = -1; return@forEachIndexed }
                val start = last < 0 || (i - last) * bucketMs > GAP_MS
                if (start) { path.moveTo(bx(i), y(v)); drawCircle(color, width / 2, Offset(bx(i), y(v))) } else path.lineTo(bx(i), y(v))
                last = i
            }
            drawPath(path, color, style = Stroke(width, join = StrokeJoin.Round, cap = StrokeCap.Round))
        }
        line({ true }, if (zoneColor != null) BloopColors.Live.copy(alpha = 0.3f) else BloopColors.Live, 2.dp.toPx())
        if (zoneColor != null) line(inZone, zoneColor, 3.dp.toPx())
        // average
        drawLine(BloopColors.OnSurface.copy(alpha = 0.6f), Offset(left, y(avg.toFloat())), Offset(size.width, y(avg.toFloat())), 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))

        // touch read-out: the nearest real sample to the finger
        val tx = touchX
        if (tx != null && times.isNotEmpty()) {
            val t = from + ((tx - left) / w * span).toLong()
            var i = java.util.Arrays.binarySearch(times, t).let { if (it >= 0) it else (-it - 1) }
            if (i >= times.size || (i > 0 && abs(times[i - 1] - t) < abs(times[i] - t))) i = (i - 1).coerceAtLeast(0)
            val p = hr[i]
            val near = abs(p.tsMs - t) <= maxOf(GAP_MS / 2, (bucketMs * 2).toLong())
            val px = if (near) x(p.tsMs) else tx.coerceIn(left, size.width)
            drawLine(BloopColors.OnSurface.copy(alpha = 0.7f), Offset(px, top), Offset(px, top + h), 1.dp.toPx())
            val text = Instant.ofEpochMilli(if (near) p.tsMs else t).atZone(ZoneId.systemDefault()).format(tipFmt) +
                if (near) "   ${p.hr} bpm" + (zoneOf?.let { z -> z(p.hr).takeIf { it > 0 }?.let { "  · zone $it" } } ?: "") else "   no data"
            if (near) {
                drawCircle(BloopColors.Background, 5.dp.toPx(), Offset(px, y(p.hr.toFloat())))
                drawCircle(zoneOf?.let { z -> ZONE_COLORS.getOrNull(z(p.hr) - 1) } ?: BloopColors.Live, 3.5.dp.toPx(), Offset(px, y(p.hr.toFloat())))
            }
            val m = tm.measure(text, tipStyle)
            val pad = 6.dp.toPx()
            val bw = m.size.width + 2 * pad; val bh = m.size.height + pad
            val bxl = (px - bw / 2).coerceIn(0f, size.width - bw)
            drawRoundRect(BloopColors.SurfaceHigh, Offset(bxl, 0f), Size(bw, bh), CornerRadius(6.dp.toPx()))
            drawText(m, topLeft = Offset(bxl + pad, pad / 2))
        }
    }
}
