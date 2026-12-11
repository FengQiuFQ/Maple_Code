package io.github.mangi.eta.agent.model

import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentSituationPromptTest {
    private fun facts(fullAccess: Boolean = false) = AgentSituationPrompt.Facts(
        appVersion = "1.2.3",
        device = "Example Phone",
        androidRelease = "16",
        sdkInt = 36,
        now = ZonedDateTime.of(2026, 12, 8, 21, 30, 0, 0, ZoneId.of("Asia/Shanghai")),
        locale = Locale.SIMPLIFIED_CHINESE,
        fullAccess = fullAccess,
    )

    @Test
    fun describesDeviceDateLanguageAndAccess() {
        val prompt = AgentSituationPrompt.build(facts(), fileTools = true, roleplay = false)
        assertTrue(prompt.contains("Example Phone，Android 16（API 36）"))
        assertTrue(prompt.contains("2026-12-08"))
        assertTrue(prompt.contains("UTC+08:00"))
        assertTrue(prompt.contains("zh-CN"))
        assertTrue(prompt.contains("访问权限：默认"))
        assertTrue(prompt.contains("file:///"))
        assertTrue(prompt.contains("linux:///"))
        // 只到天：同一天内多次运行得到相同的前缀，不破坏缓存。
        assertFalse(prompt.contains("21:30"))
    }

    @Test
    fun fullAccessAndRoleplayChangeOnlyTheirLines() {
        val prompt = AgentSituationPrompt.build(facts(fullAccess = true), fileTools = false, roleplay = true)
        assertTrue(prompt.contains("访问权限：完全访问"))
        assertFalse(prompt.contains("用户界面语言"))
        assertFalse(prompt.contains("## 文件"))
    }

    @Test
    fun accessGuidanceDelegatesToTheCurrentRuntimeRulesAndKeepsCancellationHandling() {
        val standard = AgentSituationPrompt.build(facts(), fileTools = false, roleplay = false)
        val fullAccess = AgentSituationPrompt.build(facts(fullAccess = true), fileTools = false, roleplay = false)

        assertTrue(standard.contains("Runtime 按当前确认设置和本轮已有同意"))
        assertTrue(standard.contains("决定直接执行、显示确认或交还用户"))
        assertTrue(standard.contains("已确认的步骤直接继续，不额外请求相同授权"))
        assertTrue(fullAccess.contains("不再逐项请求用户确认"))
        assertTrue(fullAccess.contains("当前仍保留的保护项与应用规则由 Runtime 处理"))
        assertFalse(fullAccess.contains("受保护操作仍会交还用户处理"))
        for (prompt in listOf(standard, fullAccess)) {
            assertTrue(prompt.contains("工具返回用户拒绝或取消时，不换一种方式重放同一操作"))
            assertTrue(prompt.contains("工具在这台设备上真实执行"))
        }
    }

    @Test
    fun sameDayAndSettingsKeepTheSituationPrefixByteStable() {
        val early = facts()
        val late = early.copy(now = early.now.plusHours(2))

        assertEquals(
            AgentSituationPrompt.build(early, fileTools = true, roleplay = false),
            AgentSituationPrompt.build(late, fileTools = true, roleplay = false),
        )
    }
}
