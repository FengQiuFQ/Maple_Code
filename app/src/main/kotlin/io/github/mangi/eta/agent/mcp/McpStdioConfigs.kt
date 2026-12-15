package io.github.mangi.eta.agent.mcp

import io.github.mangi.eta.agent.terminal.TerminalRuntime
import io.github.mangi.eta.agent.terminal.shellQuote
import io.github.mangi.eta.core.DownloadSources
import io.github.mangi.eta.data.model.McpStdioConfig

/** stdio 服务器启动配置的校验、文本编辑格式与启动命令。 */
internal object McpStdioConfigs {
    const val MAX_COMMAND_LENGTH = 512
    const val MAX_ARGS = 64
    const val MAX_ARG_LENGTH = 4_096
    const val MAX_ENV = 64
    const val MAX_ENV_VALUE_LENGTH = 8_192
    private val ENV_KEY = Regex("[A-Za-z_][A-Za-z0-9_]{0,127}")

    enum class Problem {
        COMMAND_MISSING,
        COMMAND_INVALID,
        TOO_MANY_ARGS,
        ARG_INVALID,
        ENV_LINE_INVALID,
        ENV_KEY_INVALID,
        TOO_MANY_ENV,
        WORKING_DIRECTORY_INVALID,
    }

    data class Issue(val problem: Problem, val subject: String? = null)

    fun validate(config: McpStdioConfig): List<Issue> {
        val issues = mutableListOf<Issue>()
        val command = config.command.trim()
        when {
            command.isEmpty() -> issues += Issue(Problem.COMMAND_MISSING)
            command.length > MAX_COMMAND_LENGTH || command.startsWith("-") || command.any { it == '\u0000' || it == '\n' || it == '\r' } ->
                issues += Issue(Problem.COMMAND_INVALID)
        }
        if (config.args.size > MAX_ARGS) issues += Issue(Problem.TOO_MANY_ARGS)
        config.args.firstOrNull { it.length > MAX_ARG_LENGTH || '\u0000' in it }?.let {
            issues += Issue(Problem.ARG_INVALID, it.take(40))
        }
        if (config.env.size > MAX_ENV) issues += Issue(Problem.TOO_MANY_ENV)
        config.env.forEach { (key, value) ->
            if (!ENV_KEY.matches(key) || value.length > MAX_ENV_VALUE_LENGTH || '\u0000' in value) {
                issues += Issue(Problem.ENV_KEY_INVALID, key.take(40))
            }
        }
        val directory = config.workingDirectory.trim()
        if (directory.isNotEmpty() && (!directory.startsWith("/") || directory.any { it == '\u0000' || it == '\n' || it == '\r' })) {
            issues += Issue(Problem.WORKING_DIRECTORY_INVALID)
        }
        return issues
    }

    /** 参数每行一个；空行忽略，行内空格原样保留。 */
    fun parseArgs(text: String): List<String> =
        text.lines().map { it.removeSuffix("\r") }.filter { it.isNotEmpty() }

    fun formatArgs(args: List<String>): String = args.joinToString("\n")

    /** 环境变量每行 `KEY=VALUE`；返回解析结果与无法解析的行。 */
    fun parseEnv(text: String): Pair<Map<String, String>, List<String>> {
        val values = linkedMapOf<String, String>()
        val invalid = mutableListOf<String>()
        text.lines().map { it.removeSuffix("\r") }.filter { it.isNotBlank() }.forEach { line ->
            val separator = line.indexOf('=')
            val key = if (separator > 0) line.substring(0, separator).trim() else ""
            if (separator <= 0 || !ENV_KEY.matches(key)) {
                invalid += line
            } else {
                values[key] = line.substring(separator + 1)
            }
        }
        return values to invalid
    }

    fun formatEnv(env: Map<String, String>): String = env.entries.joinToString("\n") { (key, value) -> "$key=$value" }

    /**
     * Linux 环境里执行的启动脚本：进入工作目录（默认 /workspace），用 `exec env K=V 命令 参数…`
     * 替换掉外层 Shell，让服务器进程直接接管标准输入输出。所有值都经过 Shell 引用。
     */
    fun launchScript(config: McpStdioConfig, mainland: Boolean = DownloadSources.isMainlandRegion()): String {
        val directory = config.workingDirectory.trim().ifEmpty { TerminalRuntime.LINUX_WORKSPACE_PATH }
        val words = buildList {
            add("exec")
            add("env")
            if (mainland) packageMirror(config)?.let { add(shellQuote(it)) }
            config.env.forEach { (key, value) -> add(shellQuote("$key=$value")) }
            add(shellQuote(config.command.trim()))
            config.args.forEach { add(shellQuote(it)) }
        }
        return "cd ${shellQuote(directory)} || exit 126\n" + words.joinToString(" ")
    }

    /** 只给本次包管理器进程补默认源，不写全局配置，也不替换用户指定的索引。 */
    private fun packageMirror(config: McpStdioConfig): String? {
        val env = config.env.keys.map { it.uppercase() }
        val flags = config.args.map { it.substringBefore('=') }
        return when (config.command.trim().substringAfterLast('/')) {
            "npx", "npm" -> if ("NPM_CONFIG_REGISTRY" in env || "NPM_CONFIG_USERCONFIG" in env ||
                "--registry" in flags || "--userconfig" in flags) null else "npm_config_registry=${DownloadSources.NPM}"
            "uvx", "uv" -> if (env.any { it.startsWith("UV_") && "INDEX" in it } ||
                flags.any { it in setOf("--index", "--default-index", "--index-url", "--extra-index-url", "--no-index", "-i") }
            ) null else "UV_DEFAULT_INDEX=${DownloadSources.PYPI}"
            else -> null
        }
    }

    /** 写进日志的启动摘要：命令与参数，不含环境变量的值。 */
    fun describeForLog(config: McpStdioConfig): String = buildString {
        append(config.command.trim())
        config.args.forEach { append(' ').append(shellQuote(it)) }
        if (config.env.isNotEmpty()) append("  [env: ").append(config.env.keys.joinToString(", ")).append(']')
    }

    /** 配置变更判断：命令、参数、环境、目录任一不同都要换新进程。 */
    fun fingerprint(config: McpStdioConfig, distribution: String): String =
        listOf(distribution, config.command.trim(), config.workingDirectory.trim())
            .plus(config.args)
            .plus(config.env.entries.sortedBy { it.key }.map { "${it.key}=${it.value}" })
            .joinToString("\u0000")
}
