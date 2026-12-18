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
    id = "platform",
    question = "你希望采用哪种技术路线？",
    options = listOf(
        UserQuestionOption("web", "网页应用 / PWA", "选择 PWA，先实现本地记账。", "支持手机与电脑", recommended = true),
        UserQuestionOption("native", "原生应用", "选择原生应用，优先实现 Android。", "集成系统能力"),
    ),
    multiSelect = multiSelect, allowCustomAnswer = allowCustom,
)

internal fun questionnaireFixture(multiSelect: Boolean = false, allowCustom: Boolean = true) =
    UserQuestionnaire(listOf(questionFixture(multiSelect, allowCustom)))

internal fun multipleQuestionsFixture() = UserQuestionnaire(listOf(
    questionFixture(),
    UserQuestion("features", "第一版需要哪些功能？", listOf(
        UserQuestionOption("offline", "离线使用", "支持离线记账。", recommended = true),
        UserQuestionOption("sync", "跨设备同步", "支持跨设备同步。"),
    ), multiSelect = true, allowCustomAnswer = false),
))

class UserQuestionTest {
    @Test
    fun argumentsKeepUnicodeDescriptionsAndPresetMessages() {
        val request = questionnaireFixture()
        assertEquals(request, UserQuestionnaire.fromArguments(UserQuestion.json.encodeToString(request)))
        assertTrue(request.questions.first().options.first().recommended)
        assertTrue(UserQuestionDraftUi().answers.isEmpty())
    }

    @Test
    fun singleSelectionReplacesThePreviousOptionWithoutSubmitting() {
        val question = questionFixture()
        var selected = question.toggle(emptyList(), "web")
        assertEquals(listOf("web"), selected)
        selected = question.toggle(selected, "native")
        assertEquals(listOf("native"), selected)
        assertEquals(listOf("native"), question.toggle(selected, "native"))
        assertNull(UserQuestionSnapshot(UserQuestionnaire(listOf(question))).answer)
    }

    @Test
    fun multipleSelectionTogglesAndUsesOriginalOptionOrder() {
        val question = questionFixture(multiSelect = true)
        var selected = question.toggle(emptyList(), "native")
        selected = question.toggle(selected, "web")
        val answer = question.answer(selected, "  数据放在本机 🍁  ")
        assertEquals(listOf("web", "native"), answer.selectedOptionIds)
        val message = question.answerMessage(answer)
        assertTrue(message.indexOf("选择 PWA") < message.indexOf("选择原生应用"))
        assertTrue(message.endsWith("数据放在本机 🍁"))
        assertEquals(listOf("native"), question.toggle(selected, "web"))
    }

    @Test
    fun unselectedPresetMessagesAreNotSent() {
        val question = questionFixture()
        val request = UserQuestionnaire(listOf(question))
        val snapshot = UserQuestionSnapshot(request, request.answer(listOf(question.answer(listOf("web"), ""))))
        val result = JSONObject(snapshot.resultJson())
        assertEquals("web", result.getJSONArray("answers").getJSONObject(0).getJSONArray("selected_options").getJSONObject(0).getString("id"))
        assertTrue(result.getString("message").contains(question.options.first().message))
        assertFalse(result.getString("message").contains(question.options.last().message))
        assertEquals(snapshot, UserQuestionSnapshot.decode(snapshot.encode()))
    }

    @Test
    fun customAnswerCanReplaceOptionsWhenEnabled() {
        val question = questionFixture()
        val answer = question.answer(emptyList(), "请使用 Kotlin Multiplatform")
        assertEquals(emptyList<String>(), answer.selectedOptionIds)
        assertEquals("${question.question}\n\n请使用 Kotlin Multiplatform", question.answerMessage(answer))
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
            valid.copy(id = "invalid id"), valid.copy(question = " "), valid.copy(options = valid.options.take(1)),
            valid.copy(options = valid.options + valid.options.first()),
            valid.copy(options = valid.options.map { it.copy(id = "invalid id") }),
            valid.copy(options = valid.options.map { it.copy(message = "") }),
            valid.copy(options = valid.options.map { it.copy(description = "x".repeat(1_001)) }),
        ).forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) {
                UserQuestionnaire.fromArguments(UserQuestion.json.encodeToString(UserQuestionnaire(listOf(invalid))))
            }
        }
        assertNull(UserQuestionSnapshot.initial("{malformed}"))
        assertNull(UserQuestionSnapshot.decode("{}"))
    }

    @Test
    fun modifiedPersistedAnswerIsNotTrusted() {
        val request = questionnaireFixture()
        val snapshot = UserQuestionSnapshot(request, request.answer(listOf(request.questions.first().answer(listOf("web"), ""))))
        val modified = JSONObject(snapshot.encode()).apply { getJSONObject("answer").put("message", "changed message") }
        assertNull(UserQuestionSnapshot.decode(modified.toString()))
    }

    @Test
    fun maximumCustomAnswerWithEscapedCharactersStillRoundTrips() {
        val question = questionFixture(multiSelect = true).copy(options = (1..8).map { index ->
            UserQuestionOption("option-$index", "Option $index", "m".repeat(4_000), "d".repeat(1_000))
        })
        val parsed = UserQuestionnaire.fromArguments(UserQuestion.json.encodeToString(UserQuestionnaire(listOf(question))))
        val custom = "Start" + "\u0001".repeat(3_990) + "End"
        val snapshot = UserQuestionSnapshot(parsed, parsed.answer(listOf(question.answer(question.options.map { it.id }, custom))))
        assertTrue(snapshot.encode().length > 96_000)
        assertEquals(snapshot, UserQuestionSnapshot.decode(snapshot.encode()))
    }

    @Test
    fun multipleQuestionsUseTheirOwnSelectionRulesAndCanonicalQuestionOrder() {
        val request = multipleQuestionsFixture()
        val first = request.questions[0].answer(listOf("web"), "本机保存")
        val second = request.questions[1].answer(listOf("sync", "offline"), "")
        val answer = request.answer(listOf(second, first))
        assertEquals(listOf("platform", "features"), answer.answers.map { it.questionId })
        assertEquals(listOf("offline", "sync"), answer.answers[1].selectedOptionIds)
        assertTrue(answer.message.indexOf("技术路线") < answer.message.indexOf("第一版需要"))
        assertFalse(answer.message.contains("选择原生应用"))
        val snapshot = UserQuestionSnapshot(request, answer)
        assertEquals(snapshot, UserQuestionSnapshot.decode(snapshot.encode()))
        val results = JSONObject(snapshot.resultJson()).getJSONArray("answers")
        assertEquals("platform", results.getJSONObject(0).getString("question_id"))
        assertEquals(2, results.getJSONObject(1).getJSONArray("selected_options").length())
    }

    @Test
    fun partialDuplicateUnknownOrInvalidQuestionAnswersNeverProduceAGroupMessage() {
        val request = multipleQuestionsFixture()
        val first = request.questions[0].answer(listOf("web"), "")
        val second = request.questions[1].answer(listOf("offline"), "")
        listOf(
            emptyList(), listOf(first), listOf(first, first), listOf(first, second, second),
            listOf(first, second.copy(questionId = "unknown")),
            listOf(first, second.copy(customText = "not enabled")),
            listOf(first, second.copy(selectedOptionIds = emptyList())),
            listOf(first.copy(selectedOptionIds = listOf("web", "native")), second),
        ).forEach { answers ->
            assertThrows(IllegalArgumentException::class.java) { request.answer(answers) }
        }
    }

    @Test
    fun questionCountIdentifiersAndWholePayloadHaveExplicitLimits() {
        val question = questionFixture()
        listOf(
            UserQuestionnaire(emptyList()), UserQuestionnaire(listOf(question, question)),
            UserQuestionnaire((1..9).map { question.copy(id = "q$it") }),
            UserQuestionnaire((1..8).map { question.copy(id = "q$it", options = question.options.map { option ->
                option.copy(message = "m".repeat(4_000))
            }) }),
        ).forEach { request ->
            assertThrows(IllegalArgumentException::class.java) { request.validate() }
        }
        assertThrows(IllegalArgumentException::class.java) { UserQuestionnaire.fromArguments(" ".repeat(48_001)) }
        val request = UserQuestionnaire((1..8).map { question.copy(id = "q$it") })
        request.validate()
        val replies = request.questions.map { it.answer(listOf("web"), "c".repeat(1_001)) }
        assertThrows(IllegalArgumentException::class.java) { request.answer(replies) }
    }

    @Test
    fun navigationPreservesEveryDraftAndNeverConfirmsOrSelectsRecommendedOptions() {
        val request = multipleQuestionsFixture()
        var draft = UserQuestionDraftUi()
        assertTrue(draft.answers.isEmpty())
        draft = draft.toggleOption(request, "platform", "web").withCustomText(request, "platform", "末字符🍁")
        val firstDraft = draft.forQuestion("platform")
        draft = draft.navigate(request, "features").toggleOption(request, "features", "sync")
            .toggleOption(request, "features", "offline")
        assertEquals("features", draft.activeQuestionId)
        assertEquals(firstDraft, draft.forQuestion("platform"))
        draft = draft.navigate(request, "platform").toggleOption(request, "platform", "native")
        assertEquals("末字符🍁", draft.forQuestion("platform").customText)
        assertEquals(listOf("native"), draft.forQuestion("platform").selectedOptionIds)
        assertEquals(listOf("offline", "sync"), draft.forQuestion("features").selectedOptionIds)
        assertFalse(draft.submitting)
        assertEquals(draft, draft.navigate(request, "missing"))
        assertEquals(draft, draft.withCustomText(request, "features", "ignored"))
        val locked = draft.copy(submitting = true)
        assertEquals(locked, locked.navigate(request, "features"))
        assertEquals(locked, locked.toggleOption(request, "features", "sync"))
        assertEquals(locked, locked.withCustomText(request, "platform", "changed"))
        assertEquals("末字符🍁", request.answer(draft.replies(request)).answers[0].customText)
    }

}
