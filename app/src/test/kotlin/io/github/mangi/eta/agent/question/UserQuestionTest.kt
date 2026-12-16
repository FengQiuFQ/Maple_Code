package io.github.mangi.eta.agent.question

import kotlinx.serialization.encodeToString
import io.github.mangi.eta.ui.model.UserQuestionDraftUi
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun questionFixture(multiSelect: Boolean = false, allowCustom: Boolean = true) = UserQuestion(
    question = "你希望采用哪种技术路线？",
    options = listOf(
        UserQuestionOption("web", "网页应用 / PWA", "选择 PWA，先实现本地记账。", "支持手机与电脑", recommended = true),
        UserQuestionOption("native", "原生应用", "选择原生应用，优先实现 Android。", "集成系统能力"),
    ),
    multiSelect = multiSelect, allowCustomAnswer = allowCustom,
)

class UserQuestionTest {
    @Test
    fun argumentsKeepUnicodeDescriptionsAndPresetMessages() {
        val question = questionFixture()
        assertEquals(question, UserQuestion.fromArguments(UserQuestion.json.encodeToString(question)))
        assertTrue(question.options.first().recommended)
        assertEquals(emptyList<String>(), UserQuestionDraftUi().selectedOptionIds)
    }

    @Test
    fun singleSelectionReplacesThePreviousOptionWithoutSubmitting() {
        val question = questionFixture()
        var selected = question.toggle(emptyList(), "web")
        assertEquals(listOf("web"), selected)
        selected = question.toggle(selected, "native")
        assertEquals(listOf("native"), selected)
        assertEquals(listOf("native"), question.toggle(selected, "native"))
        assertNull(UserQuestionSnapshot(question).answer)
    }

    @Test
    fun multipleSelectionTogglesAndUsesOriginalOptionOrder() {
        val question = questionFixture(multiSelect = true)
        var selected = question.toggle(emptyList(), "native")
        selected = question.toggle(selected, "web")
        val answer = question.answer(selected, "  数据放在本机 🍁  ")
        assertEquals(listOf("web", "native"), answer.selectedOptionIds)
        assertTrue(answer.message.indexOf("选择 PWA") < answer.message.indexOf("选择原生应用"))
        assertTrue(answer.message.endsWith("数据放在本机 🍁"))
        assertEquals(listOf("native"), question.toggle(selected, "web"))
    }

    @Test
    fun unselectedPresetMessagesAreNotSent() {
        val question = questionFixture()
        val snapshot = UserQuestionSnapshot(question, question.answer(listOf("web"), ""))
        val result = JSONObject(snapshot.resultJson())
        assertEquals("web", result.getJSONArray("selected_options").getJSONObject(0).getString("id"))
        assertTrue(result.getString("message").contains(question.options.first().message))
        assertFalse(result.getString("message").contains(question.options.last().message))
        assertEquals(snapshot, UserQuestionSnapshot.decode(snapshot.encode()))
    }

    @Test
    fun customAnswerCanReplaceOptionsWhenEnabled() {
        val question = questionFixture()
        val answer = question.answer(emptyList(), "请使用 Kotlin Multiplatform")
        assertEquals(emptyList<String>(), answer.selectedOptionIds)
        assertEquals("${question.question}\n\n请使用 Kotlin Multiplatform", answer.message)
        assertThrows(IllegalArgumentException::class.java) { questionFixture(allowCustom = false).answer(emptyList(), "自己的回答") }
    }

    @Test
    fun invalidAnswersNeverProduceAMessage() {
        val question = questionFixture()
        listOf(emptyList(), listOf("unknown"), listOf("web", "native"), listOf("web", "web")).forEach { selected ->
            assertThrows(IllegalArgumentException::class.java) { question.answer(selected, "") }
        }
        assertThrows(IllegalArgumentException::class.java) { question.answer(listOf("web"), "x".repeat(4_001)) }
    }

    @Test
    fun invalidQuestionsAreRejectedBeforeWaiting() {
        val valid = questionFixture()
        listOf(
            valid.copy(question = " "), valid.copy(options = valid.options.take(1)),
            valid.copy(options = valid.options + valid.options.first()),
            valid.copy(options = valid.options.map { it.copy(id = "invalid id") }),
            valid.copy(options = valid.options.map { it.copy(message = "") }),
            valid.copy(options = valid.options.map { it.copy(description = "x".repeat(1_001)) }),
        ).forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) { UserQuestion.fromArguments(UserQuestion.json.encodeToString(invalid)) }
        }
        assertNull(UserQuestionSnapshot.initial("{malformed}"))
        assertNull(UserQuestionSnapshot.decode("{}"))
    }

    @Test
    fun modifiedPersistedAnswerIsNotTrusted() {
        val question = questionFixture()
        val snapshot = UserQuestionSnapshot(question, question.answer(listOf("web"), ""))
        val modified = JSONObject(snapshot.encode()).apply { getJSONObject("answer").put("message", "changed message") }
        assertNull(UserQuestionSnapshot.decode(modified.toString()))
    }

}
