package io.github.mangi.eta.agent.question

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject

/** 模型只定义问题与候选消息；提交端只传选项 ID，最终消息始终在 Runtime 生成。 */
@Serializable
internal data class UserQuestion(
    val id: String,
    val question: String,
    val options: List<UserQuestionOption>,
    @SerialName("multi_select") val multiSelect: Boolean = false,
    @SerialName("allow_custom_answer") val allowCustomAnswer: Boolean = true,
) {
    fun validate() {
        require(OPTION_ID.matches(id)) { "question id must contain 1..64 letters, digits, underscores or hyphens" }
        require(question.isNotBlank() && question.length <= 1_000) { "question must contain 1..1000 characters" }
        require(options.size in 2..8) { "options must contain 2..8 entries" }
        require(options.map { it.id }.distinct().size == options.size) { "option ids must be unique" }
        options.forEach { option ->
            require(OPTION_ID.matches(option.id)) { "option id must contain 1..64 letters, digits, underscores or hyphens" }
            require(option.label.isNotBlank() && option.label.length <= 160) { "option label must contain 1..160 characters" }
            require(option.description.length <= 1_000) { "option description must be at most 1000 characters" }
            require(option.message.isNotBlank() && option.message.length <= 4_000) { "option message must contain 1..4000 characters" }
        }
    }

    fun toggle(selected: List<String>, optionId: String): List<String> {
        require(options.any { it.id == optionId }) { "Unknown option id" }
        if (!multiSelect) return listOf(optionId)
        val next = if (optionId in selected) selected - optionId else selected + optionId
        return options.map { it.id }.filter { it in next }
    }

    fun answer(selectedOptionIds: List<String>, customText: String): UserQuestionReply {
        require(customText.length <= MAX_CUSTOM_CHARS) { "custom answer must be at most $MAX_CUSTOM_CHARS characters" }
        val custom = customText.trim()
        require(allowCustomAnswer || custom.isEmpty()) { "custom answers are not enabled" }
        require(selectedOptionIds.size <= options.size) { "Too many selected options" }
        require(selectedOptionIds.distinct().size == selectedOptionIds.size) { "selected option ids must be unique" }
        require(selectedOptionIds.all { id -> options.any { it.id == id } }) { "Unknown option id" }
        require(multiSelect || selectedOptionIds.size <= 1) { "This question accepts a single option" }
        require(selectedOptionIds.isNotEmpty() || custom.isNotBlank()) { "Select an option or enter an answer" }
        // 固定为模型给出的顺序，不让点击顺序改变多选消息和重试的幂等身份。
        val selected = options.filter { it.id in selectedOptionIds }
        return UserQuestionReply(id, selected.map { it.id }, custom)
    }

    fun answerMessage(answer: UserQuestionReply): String =
        (listOf(question) + options.filter { it.id in answer.selectedOptionIds }.map { option ->
            if (option.label == option.message) option.message else "${option.label}\n${option.message}"
        } + listOfNotNull(answer.customText.takeIf { it.isNotEmpty() })).joinToString("\n\n")

    companion object {
        const val TOOL_NAME = "ask_user"
        const val MAX_CUSTOM_CHARS = 4_000
        private val OPTION_ID = Regex("[A-Za-z0-9_-]{1,64}")
        internal val json = Json { ignoreUnknownKeys = true }

        fun answerMessageId(runId: String, toolCallId: String): String = "user-$runId-question-$toolCallId"

        fun isAnswerMessageId(id: String): Boolean = id.startsWith("user-") && "-question-" in id
    }
}

/** 一次调用包含一组问题，全部有效作答后才生成唯一的确认消息。 */
@Serializable
internal data class UserQuestionnaire(val questions: List<UserQuestion>) {
    fun validate() {
        require(questions.size in 1..MAX_QUESTIONS) { "questions must contain 1..$MAX_QUESTIONS entries" }
        require(questions.map { it.id }.distinct().size == questions.size) { "question ids must be unique" }
        questions.forEach { it.validate() }
        require(UserQuestion.json.encodeToString(this).length <= MAX_ARGUMENT_CHARS) { "Question arguments exceed $MAX_ARGUMENT_CHARS characters" }
    }

    fun answer(replies: List<UserQuestionReply>): UserQuestionAnswer {
        require(replies.size == questions.size) { "Answer every question before confirming" }
        require(replies.map { it.questionId }.distinct().size == replies.size) { "question answers must be unique" }
        require(replies.sumOf { it.customText.length } <= MAX_TOTAL_CUSTOM_CHARS) { "custom answers exceed $MAX_TOTAL_CUSTOM_CHARS characters in total" }
        val byId = replies.associateBy { it.questionId }
        val answers = questions.map { question ->
            val reply = requireNotNull(byId[question.id]) { "Missing question answer" }
            question.answer(reply.selectedOptionIds, reply.customText)
        }
        val message = questions.zip(answers).joinToString("\n\n") { (question, reply) -> question.answerMessage(reply) }
        return UserQuestionAnswer(answers, message)
    }

    companion object {
        const val MAX_QUESTIONS = 8
        const val MAX_TOTAL_CUSTOM_CHARS = 8_000
        const val MAX_ARGUMENT_CHARS = 48_000

        fun fromArguments(raw: String): UserQuestionnaire {
            require(raw.length <= MAX_ARGUMENT_CHARS) { "Question arguments exceed $MAX_ARGUMENT_CHARS characters" }
            return UserQuestion.json.decodeFromString<UserQuestionnaire>(raw).also { it.validate() }
        }
    }
}

@Serializable
internal data class UserQuestionOption(
    val id: String,
    val label: String,
    val message: String,
    val description: String = "",
    val recommended: Boolean = false,
)

@Serializable
internal data class UserQuestionReply(
    @SerialName("question_id") val questionId: String,
    @SerialName("selected_option_ids") val selectedOptionIds: List<String>,
    @SerialName("custom_text") val customText: String,
)

@Serializable
internal data class UserQuestionAnswer(
    val answers: List<UserQuestionReply>,
    val message: String,
)

/** 复用工具活动的 command 快照字段及现有事件重放、数据库、导出链路。 */
@Serializable
internal data class UserQuestionSnapshot(
    val request: UserQuestionnaire,
    val answer: UserQuestionAnswer? = null,
    val answeredAtMillis: Long = 0L,
) {
    fun encode(): String = UserQuestion.json.encodeToString(this)

    fun resultJson(): String {
        val confirmed = requireNotNull(answer)
        return JSONObject().put("ok", true).put("answers", JSONArray().also { answers ->
            request.questions.zip(confirmed.answers).forEach { (question, reply) ->
                answers.put(JSONObject().put("question_id", question.id).put("question", question.question)
                    .put("selected_options", JSONArray().also { selected ->
                        question.options.filter { it.id in reply.selectedOptionIds }.forEach { option ->
                            selected.put(JSONObject().put("id", option.id).put("label", option.label).put("message", option.message))
                        }
                    }).put("custom_text", reply.customText))
            }
        }).put("message", confirmed.message).toString()
    }

    companion object {
        fun initial(raw: String): UserQuestionSnapshot? = runCatching {
            UserQuestionSnapshot(UserQuestionnaire.fromArguments(raw))
        }.getOrNull()

        fun decode(raw: String?): UserQuestionSnapshot? = raw?.let {
            runCatching {
                // request + message + custom_text 会重复编码；控制字符转义可扩大到六倍。
                require(it.length <= 224_000)
                UserQuestion.json.decodeFromString<UserQuestionSnapshot>(it).also { snapshot ->
                    snapshot.request.validate()
                    snapshot.answer?.let { answer ->
                        require(snapshot.request.answer(answer.answers) == answer)
                    }
                }
            }.getOrNull()
        }
    }
}

internal enum class QuestionAnswerStatus { Accepted, InvalidAnswer, NotPending, AlreadyAnswered, Unavailable }

internal data class QuestionAnswerReceipt(
    val status: QuestionAnswerStatus,
    val snapshot: UserQuestionSnapshot? = null,
)
