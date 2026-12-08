package io.github.mangi.eta.ui.app

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class InterfaceScaledDensityTest {
    @Test
    fun layoutAndTextScaleTogetherWithoutDoubleScalingText() {
        val base = Density(density = 2f, fontScale = 1.15f)
        val scaled = InterfaceScaledDensity(base, 1.2f)

        assertEquals(2.4f, scaled.density, 0.0001f)
        assertEquals(1.15f, scaled.fontScale, 0.0001f)
        with(scaled) {
            assertEquals(24f, 10.dp.toPx(), 0.001f)
            // sp 先按系统字号换成 dp，再按放大后的密度换成像素：只乘一次界面缩放。
            val expectedTextPx = with(base) { 10.sp.toPx() } * 1.2f
            assertEquals(expectedTextPx, 10.sp.toPx(), 0.01f)
        }
    }

    @Test
    fun equalInputsCompareEqual() {
        val base = Density(density = 3f, fontScale = 1f)
        assertEquals(InterfaceScaledDensity(base, 0.9f), InterfaceScaledDensity(base, 0.9f))
        assertEquals(InterfaceScaledDensity(base, 0.9f).hashCode(), InterfaceScaledDensity(base, 0.9f).hashCode())
    }
}
