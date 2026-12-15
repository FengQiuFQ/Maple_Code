package io.github.mangi.eta.ui.screens.imagegen

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.mangi.eta.R
import io.github.mangi.eta.data.account.MapleAccountState
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MaplePrimaryButton
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.preference.ArrowPreference

@Composable
internal fun ImageGenMapleSection(
    account: MapleAccountState,
    store: ImageGenMapleStore,
    onOpenAccount: () -> Unit,
    enabled: Boolean = true,
) {
    SmallTitle(text = stringResource(R.string.maple_imagegen_account_title, stringResource(R.string.maple_brand_service_name)))
    SettingsGroupCard(modifier = Modifier.fillMaxWidth()) {
        when (account) {
            MapleAccountState.Restoring -> MapleLoadingState(text = stringResource(R.string.maple_state_loading))
            MapleAccountState.SignedOut -> ArrowPreference(
                title = stringResource(R.string.maple_action_sign_in),
                summary = stringResource(R.string.maple_imagegen_account_sign_in),
                onClick = onOpenAccount,
            )
            is MapleAccountState.SignedIn -> {
                val choices = listOf(stringResource(R.string.maple_imagegen_group_choose)) + store.groups.map { it.displayName }
                GlassDropdownPreference(
                    title = stringResource(R.string.maple_imagegen_group),
                    items = choices,
                    selectedIndex = store.groups.indexOfFirst { it.name == store.group } + 1,
                    onSelectedIndexChange = { index -> store.selectGroup(store.groups.getOrNull(index - 1)?.name) },
                    enabled = enabled && !store.connecting,
                    backdrop = currentGlassOverlayBackdrop(),
                )
                MapleCrossfade(state = store.loading) { loading ->
                    if (loading) {
                        MapleLoadingState(text = stringResource(R.string.maple_imagegen_models_loading))
                    } else if (store.models.isNotEmpty()) {
                        ImageGenModelPreference(
                            models = store.models,
                            currentModel = store.modelId.orEmpty(),
                            enabled = enabled && !store.connecting,
                            onSelected = store::selectModel,
                            allowCustom = false,
                        )
                    } else if (store.loaded && store.error == null) {
                        ListEmptyState(title = stringResource(R.string.maple_imagegen_group_empty))
                    }
                }
                val error = store.error ?: account.imageConnectionError
                if (error != null && store.models.isEmpty()) {
                    MapleErrorState(message = error, onAction = store::loadModels)
                } else {
                    MapleInlineError(message = error)
                }
                Column(modifier = Modifier.padding(MapleDimens.CardContentPadding)) {
                    MaplePrimaryButton(
                        text = stringResource(R.string.maple_imagegen_connect),
                        onClick = store::connectSelected,
                        loading = store.connecting,
                        enabled = enabled && store.canConnect,
                    )
                }
            }
        }
    }
}

@Composable
internal fun ImageGenModelPreference(
    models: List<Model>,
    currentModel: String,
    enabled: Boolean,
    onSelected: (String) -> Unit,
    allowCustom: Boolean = true,
) {
    val custom = stringResource(R.string.imagegen_preset_custom_model)
    val selected = models.indexOfFirst { it.modelId == currentModel.trim() }
    val labels = models.map { model ->
        if (model.displayName == model.modelId) model.modelId else "${model.displayName} (${model.modelId})"
    } + if (allowCustom) listOf(custom) else emptyList()
    GlassDropdownPreference(
        title = stringResource(R.string.maple_imagegen_available_models),
        items = labels,
        selectedIndex = if (selected >= 0) selected else if (allowCustom) models.size else 0,
        onSelectedIndexChange = { index -> models.getOrNull(index)?.let { onSelected(it.modelId) } },
        enabled = enabled,
        backdrop = currentGlassOverlayBackdrop(),
    )
}
