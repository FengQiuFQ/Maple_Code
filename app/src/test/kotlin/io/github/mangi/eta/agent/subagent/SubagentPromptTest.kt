package io.github.mangi.eta.agent.subagent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubagentPromptTest {
    @Test
    fun readOnlyDelegationKeepsPresetInstructionsBeforeTheAssignment() {
        val assignment = "只检查缓存失效的触发条件。"
        for (preset in listOf(SubagentProfile.EXPLORE, SubagentProfile.PLAN)) {
            val profile = SubagentProfile.resolve(
                name = preset.name,
                catalog = SubagentProfile.BUILTIN_PROFILES,
                customRole = assignment,
                customTools = listOf("read_file", "edit_file"),
            )
            val prompt = profile.buildSystemPrompt()
            assertTrue(prompt.startsWith(preset.buildSystemPrompt()))
            assertTrue(prompt.contains("只读"))
            assertTrue(prompt.endsWith(assignment))
            assertTrue(profile.isToolAllowed("read_file"))
            assertFalse(profile.isToolAllowed("edit_file"))
        }
    }

    @Test
    fun ephemeralRoleKeepsItsFormatWithoutInheritingPresetInstructions() {
        val assignment = "翻译给出的文本。\n只交付译文。"
        val profile = SubagentProfile.resolve(
            name = "translator",
            catalog = SubagentProfile.BUILTIN_PROFILES,
            customRole = assignment,
        )
        val prompt = profile.buildSystemPrompt()
        assertTrue(prompt.endsWith(assignment))
        assertFalse(SubagentProfile.BUILTIN_PROFILES.any { it.roleInstruction in prompt })
    }
}
