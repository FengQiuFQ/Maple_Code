package io.github.mangi.eta.ui.screens.prompts

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.maple.MapleActionRow
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard

/** 详情和编辑共用正文折叠；展开后只滚动正文，操作行留在正文外。 */
@Composable
internal fun PromptBodySection(
    body: String,
    stateKey: Any?,
    maxHeight: Dp,
    content: @Composable () -> Unit,
) {
    val collapsible = body.length > 1_000
    var expanded by remember(stateKey) { mutableStateOf(!collapsible) }

    SettingsGroupCard {
        if (collapsible) {
            MapleActionRow(
                text = stringResource(
                    if (expanded) R.string.maple_prompts_collapse_body else R.string.maple_prompts_expand_body,
                ),
                icon = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                onClick = { expanded = !expanded },
            )
        }
        MapleExpand(visible = !collapsible || expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxHeight)
                    .verticalScroll(rememberScrollState()),
            ) {
                content()
            }
        }
    }
}
