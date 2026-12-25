package io.github.mangi.eta.ui.components.plugin

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.MathContext
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

internal data class PluginChartSeries(val name: String, val values: List<Double?>)

internal data class PluginChartData(
    val kind: String,
    val categories: List<String>,
    val series: List<PluginChartSeries>,
) {
    val hasValues: Boolean get() = series.any { line -> line.values.any { it != null } }
    val ticks: List<Double> get() = pluginFigureValueAxis(series.flatMap { it.values }.filterNotNull(), zero = kind != "line")
    val domain: Pair<Double, Double>
        get() = ticks.let { it.first() to it.last() }
}

/** Match the chart's roughly four readable intervals, with room around a line. */
internal fun pluginFigureValueAxis(values: List<Double>, zero: Boolean): List<Double> {
    val finite = values.filter { it.isFinite() }
    if (finite.isEmpty()) return pluginFigureNiceTicks(0.0, 1.0)
    val low = finite.minOrNull()!!
    val high = finite.maxOrNull()!!
    if (zero) return pluginFigureNiceTicks(min(0.0, low), max(0.0, high))
    var pad = (high - low) * 0.1
    if (pad == 0.0 || !pad.isFinite()) pad = abs(high) * 0.1
    if (pad == 0.0 || !pad.isFinite()) pad = 1.0
    val paddedLow = (low - pad).takeIf { it.isFinite() } ?: low
    val paddedHigh = (high + pad).takeIf { it.isFinite() } ?: high
    return pluginFigureNiceTicks(if (low >= 0.0) max(0.0, paddedLow) else paddedLow, if (high <= 0.0) min(0.0, paddedHigh) else paddedHigh)
}

internal fun pluginFigureNiceTicks(low: Double, high: Double): List<Double> {
    if (!low.isFinite() || !high.isFinite()) return listOf(0.0, 1.0)
    var lo = min(low, high)
    var hi = max(low, high)
    if (lo == hi) {
        lo = min(0.0, lo)
        hi = if (hi == 0.0) 1.0 else max(0.0, hi)
    }
    val raw = (hi - lo) / 4.0
    if (!raw.isFinite() || raw <= 0.0) return listOf(lo, hi)
    val magnitude = 10.0.pow(floor(log10(raw)))
    if (!magnitude.isFinite() || magnitude <= 0.0) return listOf(lo, hi)
    val step = listOf(1.0, 2.0, 2.5, 5.0, 10.0).first { it * magnitude >= raw * (1.0 - 1e-12) } * magnitude
    val start = floor(lo / step + 1e-9) * step
    val end = ceil(hi / step - 1e-9) * step
    if (!start.isFinite() || !end.isFinite()) return listOf(lo, hi)
    val ticks = buildList {
        for (index in 0 until 24) {
            val value = start + step * index
            if (!value.isFinite() || value > end + step / 2.0) break
            val tidy = BigDecimal.valueOf(value).round(MathContext(12)).toDouble()
            add(if (abs(tidy - value) <= step * 1e-6) tidy else value)
        }
    }
    return ticks.takeIf { it.size >= 2 } ?: listOf(lo, hi)
}

/** The SDK accepts decimal strings with grouping separators and a trailing percent sign. */
internal fun pluginFigureNumber(value: Any?): Double? {
    val number = when (value) {
        is Number -> value.toDouble()
        is String -> {
            val decimal = value.trim().replace(",", "").replace("_", "")
                .removeSuffix("%").trim()
            if (!decimal.matches(Regex("[+-]?(?:[0-9]+\\.?[0-9]*|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?"))) return null
            decimal.toDoubleOrNull()
        }
        else -> null
    }
    return number?.takeIf { it.isFinite() }
}

internal fun pluginFigureText(value: Any?): String = when (value) {
    null, JSONObject.NULL -> ""
    is String, is Number, is Boolean -> value.toString()
    else -> ""
}

internal fun pluginFigureFormatted(value: Double, formatter: NumberFormat): String =
    if (value != 0.0 && (abs(value) < 0.000001 || abs(value) >= 1.0e15)) {
        DecimalFormat("0.######E0", DecimalFormatSymbols.getInstance()).format(value)
    } else formatter.format(value)

internal fun pluginFigureArray(value: Any?): List<Any?> = when (value) {
    is JSONArray -> List(value.length()) { value.opt(it).takeUnless { it == JSONObject.NULL } }
    is List<*> -> value
    else -> emptyList()
}

internal fun pluginFigureChart(kind: String, categories: Any?, rawSeries: Any?, values: Any? = null): PluginChartData {
    val labels = pluginFigureArray(categories).take(60).map(::pluginFigureText)
    val canonicalKind = when (kind) {
        "hbar", "barh", "horizontal", "horizontalBar" -> "hbar"
        "line", "area", "spline" -> "line"
        "donut", "pie", "doughnut", "ring" -> "donut"
        else -> "bar"
    }
    val supplied = when (rawSeries) {
        is JSONObject -> listOf(rawSeries)
        null, JSONObject.NULL -> listOfNotNull(values)
        else -> pluginFigureArray(rawSeries).let { items ->
            if (items.isNotEmpty() && items.all { it == null || it is Number || it is String }) listOf(rawSeries) else items
        }
    }
    val series = supplied.mapNotNull { item ->
        val entries = if (item is JSONObject) item.opt("values") else item
        if (entries !is JSONArray && entries !is List<*>) return@mapNotNull null
        val points = pluginFigureArray(entries)
        PluginChartSeries(
            name = if (item is JSONObject) pluginFigureText(item.opt("name")) else "",
            values = labels.indices.map { pluginFigureNumber(points.getOrNull(it)) },
        )
    }.take(if (canonicalKind == "donut") 1 else 6)
    return PluginChartData(canonicalKind, labels, series)
}

/** Scale first so a chart spanning -Double.MAX_VALUE to Double.MAX_VALUE still draws accurately. */
internal fun pluginFigureFraction(value: Double, low: Double, high: Double): Float {
    if (low == high) return 0.5f
    val scale = max(abs(low), abs(high)).takeIf { it > 0.0 } ?: 1.0
    return ((value / scale - low / scale) / (high / scale - low / scale)).toFloat().coerceIn(0f, 1f)
}

internal fun pluginFigureTrend(value: Any?): List<Double?> {
    val points = pluginFigureArray(value)
    if (points.size !in 2..30 || points.any { it != null && (it !is Number || !it.toDouble().isFinite()) }) return emptyList()
    return points.map { (it as? Number)?.toDouble() }.takeIf { it.count { point -> point != null } >= 2 }.orEmpty()
}

internal fun pluginFigurePairs(value: Any?): List<Pair<String, String>> = when (value) {
    is JSONObject -> value.keys().asSequence().take(8).map { it to pluginFigureText(value.opt(it)) }.toList()
    else -> pluginFigureArray(value).take(8).mapNotNull { row ->
        when (row) {
            is JSONObject -> pluginFigureText(row.opt("label") ?: row.opt("name")) to pluginFigureText(row.opt("value"))
            else -> pluginFigureArray(row).let { cells ->
                if (cells.isEmpty()) null else pluginFigureText(cells[0]) to pluginFigureText(cells.getOrNull(1))
            }
        }
    }
}
