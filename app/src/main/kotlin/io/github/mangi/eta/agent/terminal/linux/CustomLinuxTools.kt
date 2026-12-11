package io.github.mangi.eta.agent.terminal.linux

import android.content.SharedPreferences
import io.github.mangi.eta.agent.terminal.shellQuote
import io.github.mangi.eta.config.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** 自定义 Linux 工具的一个参数；模型调用时以字符串传入，替换进命令模板前一律做 Shell 引用。 */
internal data class CustomLinuxToolParameter(
    val name: String,
    val description: String = "",
    val required: Boolean = true,
)

/**
 * 用户定义的 Linux 工具：模型看到的是名为 `linux_tool_<name>` 的函数，
 * 调用时把参数代入 [commandTemplate]，经现有 `terminal` 执行路径在 Linux 环境里运行。
 */
internal data class CustomLinuxTool(
    val id: String,
    val name: String,
    val description: String,
    val commandTemplate: String,
    val parameters: List<CustomLinuxToolParameter> = emptyList(),
    val timeoutSeconds: Int = CustomLinuxTools.DEFAULT_TIMEOUT_SECONDS,
    val enabled: Boolean = true,
) {
    val modelName: String get() = CustomLinuxTools.MODEL_NAME_PREFIX + name
}

/**
 * 自定义 Linux 工具的持久化、校验、Schema 生成与参数代入。
 *
 * - 存于 localAgent SharedPreferences（JSON），运行时每次组装工具目录时同步读取，改动从下一轮生效。
 * - 模板里用 `{{参数名}}` 引用参数：传了值就替换为单引号引用后的值（含空字符串）；
 *   可选参数没传时替换为空，便于写 `ls {{path}}` 这类可省略的位置参数。
 * - 模板本身是用户写的 Shell 片段，原样执行；只有模型传入的值被引用，无法借参数注入命令。
 */
internal object CustomLinuxTools {
    const val PREFS_KEY = "linux_custom_tools"
    const val MODEL_NAME_PREFIX = "linux_tool_"
    const val MAX_TOOLS = 32
    const val MAX_PARAMETERS = 16
    const val MAX_NAME_LENGTH = 40
    const val MAX_DESCRIPTION_LENGTH = 1_000
    const val MAX_TEMPLATE_LENGTH = 4_000
    const val MAX_ARGUMENT_LENGTH = 16_000
    const val DEFAULT_TIMEOUT_SECONDS = 60
    const val MAX_TIMEOUT_SECONDS = 180

    private val NAME_PATTERN = Regex("[a-z][a-z0-9_]{0,${MAX_NAME_LENGTH - 1}}")
    private val PARAMETER_PATTERN = Regex("[a-z][a-z0-9_]{0,31}")
    private val PLACEHOLDER = Regex("""\{\{\s*([A-Za-z0-9_]+)\s*\}\}""")

    enum class Problem {
        NAME_INVALID,
        NAME_DUPLICATE,
        DESCRIPTION_MISSING,
        DESCRIPTION_TOO_LONG,
        TEMPLATE_MISSING,
        TEMPLATE_TOO_LONG,
        TOO_MANY_PARAMETERS,
        PARAMETER_NAME_INVALID,
        PARAMETER_DUPLICATE,
        PARAMETER_UNUSED,
        PLACEHOLDER_UNDECLARED,
        TIMEOUT_OUT_OF_RANGE,
        TOO_MANY_TOOLS,
    }

    /** 一条校验问题；[subject] 是出问题的参数名或占位符，界面拼进提示里。 */
    data class ValidationIssue(val problem: Problem, val subject: String? = null)

    private val _tools = MutableStateFlow<List<CustomLinuxTool>?>(null)

    /** 界面订阅用；首次 [current] 读取后才有值。 */
    val tools: StateFlow<List<CustomLinuxTool>?> = _tools.asStateFlow()

    fun current(preferences: SharedPreferences? = Prefs.localAgentPreferences()): List<CustomLinuxTool> {
        val json = runCatching { preferences?.getString(PREFS_KEY, null) }.getOrNull()
        return decode(json.orEmpty()).also { _tools.value = it }
    }

    fun save(
        tools: List<CustomLinuxTool>,
        preferences: SharedPreferences? = Prefs.localAgentPreferences(),
    ): Boolean {
        val prefs = preferences ?: return false
        val saved = runCatching { prefs.edit().putString(PREFS_KEY, encode(tools)).commit() }.getOrDefault(false)
        if (saved) _tools.value = tools
        return saved
    }

    fun find(modelName: String, preferences: SharedPreferences? = Prefs.localAgentPreferences()): CustomLinuxTool? {
        if (!modelName.startsWith(MODEL_NAME_PREFIX)) return null
        return current(preferences).firstOrNull { it.enabled && it.modelName == modelName }
    }

    /** 模板中出现的占位符名，按首次出现排序。 */
    fun placeholders(template: String): List<String> =
        PLACEHOLDER.findAll(template).map { it.groupValues[1] }.distinct().toList()

    fun validate(tool: CustomLinuxTool, others: List<CustomLinuxTool>): List<ValidationIssue> {
        val issues = mutableListOf<ValidationIssue>()
        val name = tool.name.trim()
        if (!NAME_PATTERN.matches(name)) issues += ValidationIssue(Problem.NAME_INVALID)
        if (others.any { it.id != tool.id && it.name == name }) issues += ValidationIssue(Problem.NAME_DUPLICATE)
        when {
            tool.description.isBlank() -> issues += ValidationIssue(Problem.DESCRIPTION_MISSING)
            tool.description.length > MAX_DESCRIPTION_LENGTH -> issues += ValidationIssue(Problem.DESCRIPTION_TOO_LONG)
        }
        when {
            tool.commandTemplate.isBlank() -> issues += ValidationIssue(Problem.TEMPLATE_MISSING)
            tool.commandTemplate.length > MAX_TEMPLATE_LENGTH -> issues += ValidationIssue(Problem.TEMPLATE_TOO_LONG)
        }
        if (tool.parameters.size > MAX_PARAMETERS) issues += ValidationIssue(Problem.TOO_MANY_PARAMETERS)
        val seen = mutableSetOf<String>()
        tool.parameters.forEach { parameter ->
            val parameterName = parameter.name.trim()
            if (!PARAMETER_PATTERN.matches(parameterName)) {
                issues += ValidationIssue(Problem.PARAMETER_NAME_INVALID, parameterName)
            } else if (!seen.add(parameterName)) {
                issues += ValidationIssue(Problem.PARAMETER_DUPLICATE, parameterName)
            }
        }
        val used = placeholders(tool.commandTemplate).toSet()
        tool.parameters.map { it.name.trim() }.filter { it in seen && it !in used }.distinct().forEach {
            issues += ValidationIssue(Problem.PARAMETER_UNUSED, it)
        }
        used.filterNot { it in seen }.forEach { issues += ValidationIssue(Problem.PLACEHOLDER_UNDECLARED, it) }
        if (tool.timeoutSeconds !in 1..MAX_TIMEOUT_SECONDS) issues += ValidationIssue(Problem.TIMEOUT_OUT_OF_RANGE)
        if (others.none { it.id == tool.id } && others.size >= MAX_TOOLS) issues += ValidationIssue(Problem.TOO_MANY_TOOLS)
        return issues
    }

    /** 模型可见的函数定义；参数一律是字符串，必填参数进入 required。 */
    fun schema(tool: CustomLinuxTool): JSONObject {
        val properties = JSONObject()
        val required = JSONArray()
        tool.parameters.forEach { parameter ->
            properties.put(
                parameter.name,
                JSONObject()
                    .put("type", "string")
                    .put("description", parameter.description.ifBlank { parameter.name }),
            )
            if (parameter.required) required.put(parameter.name)
        }
        return JSONObject()
            .put("type", "function")
            .put(
                "function",
                JSONObject()
                    .put("name", tool.modelName)
                    .put(
                        "description",
                        tool.description.trim() +
                            "\n（用户定义的 Linux 命令，在 Linux 环境中执行，返回 stdout、stderr 与退出码；超时 ${tool.timeoutSeconds} 秒。）",
                    )
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "object")
                            .put("properties", properties)
                            .put("required", required)
                            .put("additionalProperties", false),
                    ),
            )
    }

    /** 把启用且合法的工具追加到 [destination]；[isEnabled] 对应工具列表里的开关。 */
    fun appendModelTools(
        destination: JSONArray,
        tools: List<CustomLinuxTool> = current(),
        isEnabled: (String) -> Boolean = { true },
    ) {
        tools.filter { tool ->
            tool.enabled && validate(tool, tools).isEmpty() && isEnabled(tool.modelName)
        }.forEach { destination.put(schema(it)) }
    }

    sealed interface Rendered {
        data class Command(val command: String) : Rendered
        data class Invalid(val message: String) : Rendered
    }

    /**
     * 代入参数：模型传入的每个值都经 [shellQuote] 引用；未声明的参数、缺失的必填参数、
     * 非字符串标量以外的值都拒绝执行，返回给模型的错误说明具体哪个参数有问题。
     */
    fun render(tool: CustomLinuxTool, arguments: JSONObject): Rendered {
        val declared = tool.parameters.associateBy { it.name }
        arguments.keys().forEach { key ->
            if (key !in declared) return Rendered.Invalid("未声明的参数：$key")
        }
        val values = mutableMapOf<String, String?>()
        tool.parameters.forEach { parameter ->
            val raw = if (arguments.has(parameter.name) && !arguments.isNull(parameter.name)) {
                arguments.get(parameter.name)
            } else {
                null
            }
            val value = when (raw) {
                null -> null
                is String -> raw
                is Number, is Boolean -> raw.toString()
                else -> return Rendered.Invalid("参数 ${parameter.name} 必须是字符串")
            }
            if (value == null && parameter.required) return Rendered.Invalid("缺少必填参数：${parameter.name}")
            if (value != null && value.length > MAX_ARGUMENT_LENGTH) {
                return Rendered.Invalid("参数 ${parameter.name} 超过 $MAX_ARGUMENT_LENGTH 个字符")
            }
            if (value != null && '\u0000' in value) return Rendered.Invalid("参数 ${parameter.name} 含有 NUL 字符")
            values[parameter.name] = value
        }
        val command = PLACEHOLDER.replace(tool.commandTemplate) { match ->
            val name = match.groupValues[1]
            val value = values[name]
            if (value == null) "" else shellQuote(value)
        }
        return Rendered.Command(command)
    }

    /** 交给 `terminal` 工具的参数：固定在 Linux 环境执行，超时取工具自己的设置。 */
    fun terminalArguments(tool: CustomLinuxTool, command: String): JSONObject = JSONObject()
        .put("command", command)
        .put("environment", "linux")
        .put("timeout_ms", tool.timeoutSeconds.coerceIn(1, MAX_TIMEOUT_SECONDS) * 1_000)

    fun encode(tools: List<CustomLinuxTool>): String {
        val array = JSONArray()
        tools.forEach { tool ->
            array.put(
                JSONObject()
                    .put("id", tool.id)
                    .put("name", tool.name)
                    .put("description", tool.description)
                    .put("command", tool.commandTemplate)
                    .put("timeout_seconds", tool.timeoutSeconds)
                    .put("enabled", tool.enabled)
                    .put(
                        "parameters",
                        JSONArray().also { parameters ->
                            tool.parameters.forEach { parameter ->
                                parameters.put(
                                    JSONObject()
                                        .put("name", parameter.name)
                                        .put("description", parameter.description)
                                        .put("required", parameter.required),
                                )
                            }
                        },
                    ),
            )
        }
        return array.toString()
    }

    /** 解码失败或条目不完整时跳过该条目；整体损坏返回空列表。校验在使用时进行，不在这里丢弃。 */
    fun decode(json: String): List<CustomLinuxTool> {
        if (json.isBlank()) return emptyList()
        val array = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        val tools = mutableListOf<CustomLinuxTool>()
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val id = item.optString("id").takeIf { it.isNotBlank() } ?: continue
            val name = item.optString("name").trim().takeIf { it.isNotBlank() } ?: continue
            if (tools.any { it.id == id }) continue
            val parameters = mutableListOf<CustomLinuxToolParameter>()
            val rawParameters = item.optJSONArray("parameters") ?: JSONArray()
            for (parameterIndex in 0 until rawParameters.length()) {
                val parameter = rawParameters.optJSONObject(parameterIndex) ?: continue
                parameters += CustomLinuxToolParameter(
                    name = parameter.optString("name").trim(),
                    description = parameter.optString("description"),
                    required = parameter.optBoolean("required", true),
                )
            }
            tools += CustomLinuxTool(
                id = id,
                name = name,
                description = item.optString("description"),
                commandTemplate = item.optString("command"),
                parameters = parameters,
                timeoutSeconds = item.optInt("timeout_seconds", DEFAULT_TIMEOUT_SECONDS),
                enabled = item.optBoolean("enabled", true),
            )
        }
        return tools.take(MAX_TOOLS)
    }
}
