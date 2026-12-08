package io.github.mangi.eta.agent.phone.skills

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneSkillFormatTest {
    private val sample = PhoneSkill(
        name = "phone-send-daily-report",
        title = "Send the daily report",
        description = "Sends the daily report to a chat",
        trigger = "When asked to send the daily report",
        packages = listOf("com.example.chat"),
        entry = "Open the chat app on its home screen.",
        steps = listOf("Open the conversation with {{recipient}}", "Type {{message}}", "Tap Send"),
        pitfalls = "The input field may be hidden behind the keyboard.",
        doneWhen = "The message appears in the conversation.",
        handBackWhen = "Sign-in or verification is required.",
    )

    @Test
    fun renderThenParseRoundTrips() {
        val parsed = PhoneSkillFormat.parse(PhoneSkillFormat.render(sample))
        assertEquals(PhoneSkillFormat.Parsed.Ok(sample), parsed)
    }

    @Test
    fun acceptsLeadingByteOrderMark() {
        val parsed = PhoneSkillFormat.parse("\uFEFF" + PhoneSkillFormat.render(sample))
        assertEquals(PhoneSkillFormat.Parsed.Ok(sample), parsed)
    }

    @Test
    fun rejectsBadNameAndMissingSections() {
        val badName = PhoneSkillFormat.render(sample.copy(name = "Send-Report"))
        assertEquals(PhoneSkillFormat.Parsed.Invalid(PhoneSkillFormat.Problem.BAD_NAME), PhoneSkillFormat.parse(badName))
        val noPitfalls = PhoneSkillFormat.render(sample).replace("## Pitfalls", "## Notes")
        assertEquals(PhoneSkillFormat.Parsed.Invalid(PhoneSkillFormat.Problem.MISSING_PITFALLS), PhoneSkillFormat.parse(noPitfalls))
        assertEquals(PhoneSkillFormat.Parsed.Invalid(PhoneSkillFormat.Problem.NO_FRONTMATTER), PhoneSkillFormat.parse("# hello"))
    }

    @Test
    fun acceptsChineseHeadings() {
        val text = PhoneSkillFormat.render(sample)
            .replace("## Entry", "## 入口").replace("## Steps", "## 步骤").replace("## Pitfalls", "## 易错点")
            .replace("## Done when", "## 完成条件").replace("## Hand back when", "## 交还条件")
        assertTrue(PhoneSkillFormat.parse(text) is PhoneSkillFormat.Parsed.Ok)
    }

    @Test
    fun masksNumbersButKeepsPlaceholders() {
        assertEquals("Transfer {{number}} to {{recipient}}", PhoneSkillFormat.maskNumbers("Transfer 1,250.00 to {{recipient}}"))
    }

    @Test
    fun lifecyclePromotesAndDisables() {
        var record = PhoneSkillRecord()
        record = PhoneSkillLifecycle.record(record, PhoneSkillUse.SUCCESS)
        assertEquals(PhoneSkillStage.REGULAR, record.stage)
        record = PhoneSkillLifecycle.record(record, PhoneSkillUse.NOT_EVALUABLE)
        assertEquals(1, record.recent.size)
        repeat(2) { record = PhoneSkillLifecycle.record(record, PhoneSkillUse.FAILURE) }
        assertEquals(PhoneSkillStage.REGULAR, record.stage)
        record = PhoneSkillLifecycle.record(record, PhoneSkillUse.FAILURE)
        assertEquals(PhoneSkillStage.AUTO_DISABLED, record.stage)
    }

    @Test
    fun draftsKeepNewestTwentyWithinThirtyDays() {
        val now = 100L * 24 * 60 * 60 * 1000
        val drafts = (0 until 25).map { PhoneSkillDraft("d$it", now - it * 1000L, null, "", "", "") } +
            PhoneSkillDraft("old", now - PhoneSkillDrafts.EXPIRY_MS - 1, null, "", "", "")
        val kept = PhoneSkillDrafts.keepNewest(drafts, now)
        assertEquals(20, kept.size)
        assertEquals("d0", kept.first().id)
        assertTrue(kept.none { it.id == "old" })
    }
}
