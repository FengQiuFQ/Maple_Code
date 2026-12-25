package io.github.mangi.eta.ui.screens.account

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FormatQuote
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import io.github.mangi.eta.R
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.mapleDialogFadeIn
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun MapleAccountLegalDialog(
    show: Boolean,
    onOpenLink: (String) -> Unit,
    linkError: String?,
    onAgree: () -> Unit,
) {
    var checked by remember(show) { mutableStateOf(false) }
    GlassDialog(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        modifier = Modifier.mapleDialogFadeIn(show),
        largeScreen = true,
        title = stringResource(R.string.maple_account_legal_title),
        onDismissRequest = {},
    ) {
        val haptics = rememberMapleHaptics()
        Column(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing),
            ) {
                PolicyLinks(onOpenLink)
                MapleInlineError(message = linkError)
                UnsupportedRegionsQuote()
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = MapleDimens.IconEndPadding)
                    .heightIn(min = MapleDimens.ButtonHeight)
                    .toggleable(value = checked, role = Role.Checkbox) {
                        haptics.tick()
                        checked = it
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    state = ToggleableState(checked),
                    onClick = null,
                    modifier = Modifier.clearAndSetSemantics {},
                )
                Text(
                    text = stringResource(R.string.maple_account_legal_agree),
                    style = MiuixTheme.textStyles.body2,
                    modifier = Modifier.padding(start = MapleDimens.IconEndPadding),
                )
            }
            DialogActions(
                confirmText = stringResource(R.string.maple_account_legal_continue),
                onCancel = null,
                onConfirm = { if (checked) onAgree() },
                confirmEnabled = checked,
                modifier = Modifier.padding(top = MapleDimens.IconEndPadding),
            )
        }
    }
}

@Composable
private fun PolicyLinks(onOpenLink: (String) -> Unit) {
    val terms = stringResource(R.string.maple_account_legal_terms)
    val policy = stringResource(R.string.maple_account_legal_aup)
    val summary = stringResource(
        R.string.maple_account_legal_summary, stringResource(R.string.maple_brand_service_name), terms, policy,
    )
    val styles = TextLinkStyles(style = SpanStyle(color = MiuixTheme.colorScheme.primary, fontWeight = FontWeight.Medium))
    Text(
        text = buildAnnotatedString {
            append(summary)
            fun link(label: String, url: String) {
                val start = summary.indexOf(label)
                addLink(LinkAnnotation.Clickable(url, styles) { onOpenLink(url) }, start, start + label.length)
            }
            link(terms, MapleBrand.TERMS_URL)
            link(policy, MapleBrand.ACCEPTABLE_USE_URL)
        },
        style = MiuixTheme.textStyles.body2,
        color = MiuixTheme.colorScheme.onSurface,
    )
}

// 官网 /legal/supported-regions，2026-12-18 版第 2 节，保留原有四组。
@Composable
private fun UnsupportedRegionsQuote() {
    val accent = MiuixTheme.colorScheme.primary
    val rail = MapleDimens.IconEndPadding / 2
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(rail, MapleDimens.GroupSpacing, MapleDimens.GroupSpacing, rail))
            .background(accent.copy(alpha = 0.09f))
            .drawBehind { drawRect(accent, size = Size(rail.toPx(), size.height)) }
            .padding(horizontal = MapleDimens.CardContentPadding, vertical = MapleDimens.GroupSpacing),
        verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.maple_account_legal_regions_heading),
                style = MiuixTheme.textStyles.body2,
                fontWeight = FontWeight.SemiBold,
                color = accent,
                modifier = Modifier.weight(1f),
            )
            Icon(Icons.Rounded.FormatQuote, contentDescription = null, tint = accent, modifier = Modifier.size(MapleDimens.ButtonIconSize))
        }
        Text(
            text = stringResource(R.string.maple_account_legal_regions_quote),
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurface,
        )
    }
}
