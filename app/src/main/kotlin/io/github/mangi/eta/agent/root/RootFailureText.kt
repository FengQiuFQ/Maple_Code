package io.github.mangi.eta.agent.root

import android.content.Context
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.device.BoundedRootCommandExecutor

/**
 * 把 Root 命令的结果换成界面文案：执行器的内部代码一律映射成本地说明，
 * 命令自身失败时给出退出码和输出里最后一行有意义的内容。
 */
internal fun describeRootFailure(context: Context, result: BoundedRootCommandExecutor.Result): String {
    val output = result.stderr.ifBlank { result.stdout }.trim()
    val line = SystemizerModule.lastMeaningfulLine(output)
    val executorReason = when (result.errorCode) {
        "" -> null
        "ROOT_REQUIRED" -> context.getString(R.string.maple_system_reason_root_denied)
        "ROOT_UNAVAILABLE" -> context.getString(R.string.maple_system_reason_su_unavailable)
        "ROOT_INPUT_FAILED" -> context.getString(R.string.maple_system_reason_input_failed)
        "ROOT_OUTPUT_FAILED" -> context.getString(R.string.maple_system_reason_output_failed)
        "ROOT_EXECUTOR_CLOSED" -> context.getString(R.string.maple_system_reason_executor_closed)
        else -> context.getString(R.string.maple_system_reason_executor_other)
    }
    return when {
        result.timedOut -> context.getString(R.string.maple_system_reason_timeout)
        executorReason != null && line != null && result.errorCode !in SILENT_OUTPUT_CODES ->
            context.getString(R.string.maple_system_reason_with_output, executorReason, line)
        executorReason != null -> executorReason
        line == null -> context.getString(R.string.maple_system_systemizer_reason_exit_no_output, result.exitCode)
        else -> context.getString(R.string.maple_system_systemizer_reason_exit, result.exitCode, line)
    }
}

/** 这些情况下命令没有真正执行，输出里不会有对用户有意义的内容。 */
private val SILENT_OUTPUT_CODES = setOf("ROOT_REQUIRED", "ROOT_UNAVAILABLE", "ROOT_EXECUTOR_CLOSED")
