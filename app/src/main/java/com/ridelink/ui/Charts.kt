package com.ridelink.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.ceil
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow

/** Chart tokens: dark-surface steps of the dataviz reference palette. One hue per chart. */
object ChartColors {
    val surface = Color(0xFF1A1A19)
    val series = Color(0xFF3987E5)
    val seriesFill = Color(0x333987E5)
    val textPrimary = Color(0xFFF0EFEC)
    val textSecondary = Color(0xFFC3C2B7)
    val grid = Color(0xFF34342F)
}

/** Card with a title (names the single series, so no legend box) and a one-line takeaway. */
@Composable
fun ChartCard(title: String, summary: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = ChartColors.surface)) {
        Column(Modifier.padding(14.dp)) {
            Text(title, color = ChartColors.textPrimary, fontWeight = FontWeight.SemiBold)
            Text(summary, color = ChartColors.textSecondary, fontSize = 12.sp)
            content()
        }
    }
}

/** Rounds the axis max up to 1/2/5 × 10^n so gridlines land on readable values. */
private fun niceMax(v: Float): Float {
    if (v <= 0f) return 1f
    val mag = 10.0.pow(kotlin.math.floor(log10(v.toDouble()))).toFloat()
    val n = v / mag
    return mag * when { n <= 1f -> 1f; n <= 2f -> 2f; n <= 5f -> 5f; else -> 10f }
}

private val axisStyle = TextStyle(color = ChartColors.textSecondary, fontSize = 10.sp)
private val tipStyle = TextStyle(color = ChartColors.textPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)

private fun DrawScope.yGrid(tm: TextMeasurer, left: Float, top: Float, bottom: Float, yMax: Float, yFmt: (Float) -> String) {
    for (i in 0..2) {
        val v = yMax * i / 2f
        val y = bottom - (bottom - top) * i / 2f
        drawLine(ChartColors.grid, Offset(left, y), Offset(size.width, y), 1f)
        val l = tm.measure(yFmt(v), axisStyle)
        drawText(l, topLeft = Offset(left - l.size.width - 6f, y - l.size.height / 2f))
    }
}

private fun DrawScope.tooltip(tm: TextMeasurer, text: String, anchorX: Float, top: Float) {
    val l = tm.measure(text, tipStyle)
    val pad = 8f
    val w = l.size.width + pad * 2
    val x = (anchorX - w / 2f).coerceIn(0f, size.width - w)
    drawRoundRect(Color(0xFF2B2B29), Offset(x, top), Size(w, l.size.height + pad), CornerRadius(8f))
    drawText(l, topLeft = Offset(x + pad, top + pad / 2))
}

/**
 * Single-series line/area chart with a drag crosshair. [step] draws a staircase (for
 * discrete readings like fuel bars). [reference] draws a dashed labelled line (e.g. average).
 */
@Composable
fun LineChart(
    xs: List<Float>,
    ys: List<Float>,
    xFmt: (Float) -> String,
    yFmt: (Float) -> String,
    tipFmt: (Float, Float) -> String,
    reference: Float? = null,
    referenceLabel: String = "",
    yMaxHint: Float? = null,
    step: Boolean = false,
    showDots: Boolean = false,
) {
    val tm = rememberTextMeasurer()
    var touchX by remember { mutableStateOf<Float?>(null) }
    if (xs.size < 2) {
        Text("Not enough data yet", color = ChartColors.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(vertical = 24.dp))
        return
    }
    val yMax = niceMax(yMaxHint ?: max(ys.max(), reference ?: 0f))
    val xMin = xs.first()
    val xMax = xs.last().let { if (it == xMin) xMin + 1 else it }
    Canvas(
        Modifier.fillMaxWidth().height(180.dp).padding(top = 10.dp)
            .pointerInput(xs) {
                detectDragGestures(onDragEnd = { touchX = null }, onDragCancel = { touchX = null }) { c, _ -> touchX = c.position.x }
            }
            .pointerInput(xs) { detectTapGestures { touchX = if (touchX == null) it.x else null } }
    ) {
        val left = 40.dp.toPx()
        val top = 28.dp.toPx()
        val bottom = size.height - 18.dp.toPx()
        fun px(x: Float) = left + (x - xMin) / (xMax - xMin) * (size.width - left)
        fun py(y: Float) = bottom - (y / yMax).coerceIn(0f, 1f) * (bottom - top)

        yGrid(tm, left, top, bottom, yMax, yFmt)
        listOf(xMin, (xMin + xMax) / 2, xMax).forEachIndexed { i, x ->
            val l = tm.measure(xFmt(x), axisStyle)
            val lx = when (i) { 0 -> px(x); 2 -> px(x) - l.size.width; else -> px(x) - l.size.width / 2 }
            drawText(l, topLeft = Offset(lx, bottom + 4f))
        }

        val line = Path()
        xs.indices.forEach { i ->
            val x = px(xs[i]); val y = py(ys[i])
            when {
                i == 0 -> line.moveTo(x, y)
                step -> { line.lineTo(x, py(ys[i - 1])); line.lineTo(x, y) }
                else -> line.lineTo(x, y)
            }
        }
        val area = Path().apply {
            addPath(line)
            lineTo(px(xs.last()), bottom); lineTo(px(xs.first()), bottom); close()
        }
        if (!showDots) drawPath(area, ChartColors.seriesFill)
        drawPath(line, ChartColors.series, style = Stroke(2.dp.toPx()))
        if (showDots) xs.indices.forEach { i ->
            drawCircle(ChartColors.surface, 5.dp.toPx(), Offset(px(xs[i]), py(ys[i])))
            drawCircle(ChartColors.series, 4.dp.toPx(), Offset(px(xs[i]), py(ys[i])))
        }

        reference?.let { r ->
            val y = py(r)
            drawLine(ChartColors.textSecondary, Offset(left, y), Offset(size.width, y), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
            val l = tm.measure(referenceLabel, axisStyle)
            val lx = size.width - l.size.width - 6f
            val ly = (y - l.size.height - 4f).coerceAtLeast(top - l.size.height)
            drawRoundRect(ChartColors.surface, Offset(lx - 4f, ly - 1f), Size(l.size.width + 8f, l.size.height + 2f), CornerRadius(4f))
            drawText(l, topLeft = Offset(lx, ly))
        }

        touchX?.let { tx ->
            val i = xs.indices.minBy { kotlin.math.abs(px(xs[it]) - tx) }
            val x = px(xs[i]); val y = py(ys[i])
            drawLine(ChartColors.textSecondary, Offset(x, top), Offset(x, bottom), 1.dp.toPx())
            drawCircle(ChartColors.surface, 6.dp.toPx(), Offset(x, y))
            drawCircle(ChartColors.series, 4.dp.toPx(), Offset(x, y))
            tooltip(tm, tipFmt(xs[i], ys[i]), x, 0f)
        }
    }
}

/** Single-series bar chart; tap a bar for its value. Bars are rounded only at the data end. */
@Composable
fun BarChart(labels: List<String>, values: List<Float>, yFmt: (Float) -> String, tipFmt: (Int) -> String) {
    val tm = rememberTextMeasurer()
    var selected by remember { mutableStateOf<Int?>(null) }
    if (values.isEmpty() || values.all { it == 0f }) {
        Text("Not enough data yet", color = ChartColors.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(vertical = 24.dp))
        return
    }
    val yMax = niceMax(values.max())
    Canvas(
        Modifier.fillMaxWidth().height(170.dp).padding(top = 10.dp)
            .pointerInput(values) {
                detectTapGestures { p ->
                    val left = 40.dp.toPx()
                    val slot = (size.width - left) / values.size
                    val i = ((p.x - left) / slot).toInt()
                    selected = if (i in values.indices && i != selected) i else null
                }
            }
    ) {
        val left = 40.dp.toPx()
        val top = 28.dp.toPx()
        val bottom = size.height - 18.dp.toPx()
        yGrid(tm, left, top, bottom, yMax, yFmt)
        val slot = (size.width - left) / values.size
        val gap = max(2.dp.toPx(), slot * 0.25f)
        val r = 4.dp.toPx()
        val labelEvery = ceil(values.size / 7f).toInt().coerceAtLeast(1)
        values.forEachIndexed { i, v ->
            val x = left + i * slot + gap / 2
            val w = slot - gap
            val h = (v / yMax) * (bottom - top)
            if (h > 0f) {
                val path = Path().apply {
                    addRoundRect(
                        RoundRect(
                            left = x, top = bottom - h, right = x + w, bottom = bottom,
                            topLeftCornerRadius = CornerRadius(minOf(r, h)), topRightCornerRadius = CornerRadius(minOf(r, h)),
                            bottomLeftCornerRadius = CornerRadius.Zero, bottomRightCornerRadius = CornerRadius.Zero,
                        )
                    )
                }
                drawPath(path, if (selected == null || selected == i) ChartColors.series else ChartColors.series.copy(alpha = 0.45f))
            }
            if (i % labelEvery == 0 || (i == values.lastIndex && i % labelEvery > labelEvery / 2)) {
                val l = tm.measure(labels[i], axisStyle)
                drawText(l, topLeft = Offset(x + w / 2 - l.size.width / 2, bottom + 4f))
            }
        }
        selected?.let { i -> tooltip(tm, tipFmt(i), left + i * slot + slot / 2, 0f) }
    }
}

/** Shape used by chips in the Stats screen. */
val ChipShape = RoundedCornerShape(16.dp)
