package io.github.mangi.eta.agent.model

import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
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
}
