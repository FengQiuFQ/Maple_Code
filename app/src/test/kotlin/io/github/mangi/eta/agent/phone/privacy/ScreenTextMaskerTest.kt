package io.github.mangi.eta.agent.phone.privacy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenTextMaskerTest {
    private val dot = ScreenTextMasker.MASK

    @Test
    fun masksLuhnValidCardKeepingLastFour() {
        val masked = ScreenTextMasker.mask("卡号 4111 1111 1111 1111")
        assertEquals("卡号 " + "$dot$dot$dot$dot $dot$dot$dot$dot $dot$dot$dot$dot 1111", masked)
    }

    @Test
    fun keepsNumbersThatFailLuhn() {
        assertEquals("订单 4111111111111112", ScreenTextMasker.mask("订单 4111111111111112"))
    }

    @Test
    fun masksValidMainlandIdOnly() {
        // 11010519491231002X 是公开的校验样例。
        val masked = ScreenTextMasker.mask("身份证 11010519491231002X")
        assertEquals("身份证 1" + dot.toString().repeat(16) + "X", masked)
        assertEquals("号码 110105194912310021", ScreenTextMasker.mask("号码 110105194912310021"))
        assertTrue(ScreenTextMasker.mainlandIdValid("11010519491231002X"))
        assertFalse(ScreenTextMasker.mainlandIdValid("110105194913310021"))
    }

    @Test
    fun masksCodesOnlyNearCodeWords() {
        assertEquals("验证码 $dot$dot$dot$dot$dot$dot，5 分钟内有效", ScreenTextMasker.mask("验证码 482913，5 分钟内有效"))
        assertEquals("共 482913 人", ScreenTextMasker.mask("共 482913 人"))
        assertEquals(dot.toString().repeat(6), ScreenTextMasker.mask("482913", context = "sms_code verification"))
    }

    @Test
    fun passwordFieldsAreNeverRead() {
        val (text, _, _) = ScreenTextMasker.maskNode("hunter2", "", "", "", password = true)
        assertEquals("", text)
    }

    @Test
    fun luhn() {
        assertTrue(ScreenTextMasker.luhnValid("79927398713"))
        assertFalse(ScreenTextMasker.luhnValid("79927398710"))
    }
}
