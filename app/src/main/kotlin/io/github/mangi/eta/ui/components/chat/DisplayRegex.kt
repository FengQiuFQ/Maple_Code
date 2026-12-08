package io.github.mangi.eta.ui.components.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.agent.lore.RegexRuleEngine
import io.github.mangi.eta.data.lore.ContextExtensionsRepository
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * 只改显示的正则规则。消息列表顶层收集一次规则并编译，条目通过这个 Local 读取，
 * 不在每个条目里各自订阅；没有提供时等同于没有规则。
 */
internal val LocalDisplayRegex = compositionLocalOf { RegexRuleEngine.EMPTY }

/** 消息列表顶层调用：规则变化时重新编译一次，其余变化（世界书、快捷消息）不触发重组。 */
@Composable
internal fun rememberDisplayRegexEngine(): RegexRuleEngine {
    val rules by remember {
        ContextExtensionsRepository.state.map { data -> data.regexRules.filter { it.enabled && it.applyToDisplay } }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(
        initialValue = ContextExtensionsRepository.snapshot().regexRules.filter { it.enabled && it.applyToDisplay },
    )
    return remember(rules) { if (rules.isEmpty()) RegexRuleEngine.EMPTY else RegexRuleEngine.compile(rules) }
}

/**
 * 消息显示用的文字：有适用规则时替换，否则原样返回同一个字符串。
 * 流式输出中的回复不替换，避免半截内容被规则改写后又在下一帧跳回。
 */
@Composable
internal fun rememberDisplayText(text: String, assistant: Boolean, streaming: Boolean = false): String {
    val engine = LocalDisplayRegex.current
    return remember(text, assistant, streaming, engine) {
        if (streaming || text.isEmpty() || !engine.hasRules(RegexRuleEngine.Target.DISPLAY, assistant)) {
            text
        } else {
            engine.apply(text, assistant = assistant, target = RegexRuleEngine.Target.DISPLAY)
        }
    }
}
