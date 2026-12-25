package io.github.mangi.eta.ui.components.plugin

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.NumberFormat
import java.util.Locale

class PluginFigureDataTest {
    @Test
    fun usageChartKeepsMissingDaysAndDoesNotConvertThemToZero() {
        val chart = pluginFigureChart("bar", JSONArray("[\"Mon\",\"Tue\",\"Wed\",\"Thu\"]"), JSONArray("[{\"name\":\"tokens\",\"values\":[1200,null,\"2,345\"]}]"))
        assertEquals(listOf(1200.0, null, 2345.0, null), chart.series.single().values)
        assertEquals(0.0 to 3000.0, chart.domain)
    }

    @Test
    fun chartsNormalizeSdkAliasesAndHonorCategoryAndSeriesLimits() {
        val categories = JSONArray((1..65).toList())
        val series = JSONArray((1..8).map { JSONObject().put("values", JSONArray((1..70).toList())) })
        val chart = pluginFigureChart("horizontalBar", categories, series)
        assertEquals("hbar", chart.kind)
        assertEquals(60, chart.categories.size)
        assertEquals(6, chart.series.size)
        assertEquals(60, chart.series.first().values.size)
        assertEquals(1, pluginFigureChart("pie", categories, series).series.size)
    }

    @Test
    fun flatSeriesAndSingleSeriesObjectsUseTheSameValues() {
        val categories = JSONArray("[\"a\",\"b\"]")
        val points = JSONArray("[-2,3]")
        val flat = pluginFigureChart("line", categories, points)
        val single = pluginFigureChart("spline", categories, JSONObject().put("values", points))
        assertEquals(flat, single)
        assertEquals(-4.0 to 4.0, flat.domain)
    }

    @Test
    fun numbersMatchSdkDecimalParsingAndRejectNonFiniteOrOtherTypes() {
        assertEquals(1200.5, pluginFigureNumber(" 1_200.5% ")!!, 0.0)
        assertEquals(-0.0012, pluginFigureNumber("-1.2e-3")!!, 0.0)
        listOf("Infinity", "NaN", "0x1p3", "2tokens", true, JSONObject.NULL, Double.NaN, Double.POSITIVE_INFINITY).forEach { assertNull(pluginFigureNumber(it)) }
        assertFalse(pluginFigureChart("bar", JSONArray("[\"a\"]"), JSONArray("[null]")).hasValues)
    }

    @Test
    fun figurePositionsStayFiniteAcrossExtremeAndConstantRanges() {
        assertEquals(0.5f, pluginFigureFraction(0.0, -Double.MAX_VALUE, Double.MAX_VALUE), 0.0001f)
        assertEquals(1f, pluginFigureFraction(Double.MAX_VALUE, -Double.MAX_VALUE, Double.MAX_VALUE), 0.0001f)
        assertEquals(0.5f, pluginFigureFraction(4.0, 4.0, 4.0), 0.0001f)
    }

    @Test
    fun valueAxesUseReadableTicksAndPreserveTheZeroBaseline() {
        assertEquals(listOf(0.0, 0.25, 0.5, 0.75, 1.0), pluginFigureValueAxis(listOf(0.0, 0.0), zero = true))
        assertEquals(listOf(0.0, 0.25, 0.5, 0.75, 1.0), pluginFigureValueAxis(emptyList(), zero = true))
        assertEquals(listOf(-4.0, -2.0, 0.0, 2.0, 4.0), pluginFigureValueAxis(listOf(-2.0, 3.0), zero = false))
        assertEquals(listOf(8.0, 9.0, 10.0, 11.0, 12.0), pluginFigureValueAxis(listOf(9.0, 11.0), zero = false))
        assertEquals(listOf(-10.0, -7.5, -5.0, -2.5, 0.0), pluginFigureValueAxis(listOf(-9.0, -2.0), zero = true))
        assertTrue(pluginFigureValueAxis(listOf(0.1, 0.3), zero = true).contains(0.3))
    }

    @Test
    fun axisExtremesKeepFiniteIncreasingBoundsAndTheirMagnitude() {
        for (values in listOf(listOf(-Double.MAX_VALUE, Double.MAX_VALUE), listOf(Double.MAX_VALUE), listOf(Double.MIN_VALUE))) {
            for (zero in listOf(true, false)) {
                val ticks = pluginFigureValueAxis(values, zero)
                assertTrue(ticks.all { it.isFinite() })
                assertTrue(ticks.zipWithNext().all { (a, b) -> a < b })
                assertTrue(ticks.first() <= values.minOrNull()!!)
                assertTrue(ticks.last() >= values.maxOrNull()!!)
            }
        }
    }

    @Test
    fun extremeNumbersRetainMagnitudeInLabelsInsteadOfRoundingToZero() {
        val formatter = NumberFormat.getNumberInstance(Locale.US).apply { maximumFractionDigits = 6 }
        assertTrue(pluginFigureFormatted(1e-12, formatter).contains("E-12"))
        assertTrue(pluginFigureFormatted(Double.MAX_VALUE, formatter).contains("E308"))
        assertEquals("1,234.5", pluginFigureFormatted(1234.5, formatter))
    }

    @Test
    fun albumTrendPreservesGapsAndRequiresTwoFiniteNumbers() {
        assertEquals(listOf(1.0, 2.0, null, 4.0), pluginFigureTrend(JSONArray("[1,2,null,4]")))
        assertTrue(pluginFigureTrend(JSONArray("[1,null]")).isEmpty())
        assertTrue(pluginFigureTrend(JSONArray("[1,\"2\"]")).isEmpty())
        assertTrue(pluginFigureTrend(JSONArray((1..31).toList())).isEmpty())
    }

    @Test
    fun compareSupportsPairsObjectsAndMapRows() {
        assertEquals(listOf("Model" to "A", "Cost" to "3"), pluginFigurePairs(JSONObject("{\"Model\":\"A\",\"Cost\":3}")))
        assertEquals(listOf("Name" to "Maple", "Count" to "2"), pluginFigurePairs(JSONArray("[[\"Name\",\"Maple\"],{\"label\":\"Count\",\"value\":2}]")))
    }
}
