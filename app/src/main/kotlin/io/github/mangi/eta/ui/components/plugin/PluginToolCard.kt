package io.github.mangi.eta.ui.components.plugin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.plugin.PluginStore
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.model.PluginToolCardUi
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 工具结果只显示已保存的数据；建议由宿主填入空草稿，不调用插件或恢复资源订阅。 */
@Composable
internal fun PluginToolCard(
    id: String,
    card: PluginToolCardUi,
    modifier: Modifier = Modifier,
) {
    val sessionId = LocalPluginSession.current
    val activeComposerSession = LocalPluginActiveComposerSession.current
    val canFillDraft = LocalPluginComposerAvailable.current && sessionId.isNotBlank() && activeComposerSession() == sessionId
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
    ) {
        Text(
            text = stringResource(R.string.maple_plugin_toolcard_saved_result, card.entry.title),
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        key(id, card.entry.name, card.entry.version, card.entry.generation) {
            if (card.suggestions.isNotEmpty()) {
                SelectionContainer {
                    Column(
                        modifier = Modifier.fillMaxWidth()
                            .squircleSurface(color = MiuixTheme.colorScheme.surface, cornerRadius = MapleDimens.ButtonCorner)
                            .padding(MapleDimens.CardContentPadding),
                        verticalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing),
                    ) {
                        card.suggestions.forEach { suggestion ->
                            Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding)) {
                                Text(suggestion.label, style = MiuixTheme.textStyles.body2,
                                    fontWeight = FontWeight.Medium, color = MiuixTheme.colorScheme.onSurface)
                                suggestion.prompt?.let { prompt ->
                                    Text(prompt, style = MiuixTheme.textStyles.body2,
                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                                }
                                MapleExpand(visible = canFillDraft) {
                                    PluginViewButton(
                                        label = stringResource(R.string.maple_plugin_toolcard_fill_draft),
                                        onClick = { PluginStore.insert(sessionId, suggestion.composerText, requireEmptyDraft = true) },
                                        fillWidth = false,
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                PluginView(
                    entry = card.entry,
                    view = card.view,
                    data = card.data,
                    profile = PluginViewProfile.ToolCard,
                    editable = false,
                )
            }
        }
    }
}
