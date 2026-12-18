package io.github.mangi.eta.ui.screens.account

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AltRoute
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.data.account.MapleAccountGroup
import io.github.mangi.eta.data.account.MapleAccountRepository
import io.github.mangi.eta.data.account.MapleAccountState
import io.github.mangi.eta.data.account.MapleInferencePurpose
import io.github.mangi.eta.data.account.MapleModelFamily
import io.github.mangi.eta.data.account.MapleResult
import io.github.mangi.eta.ui.app.LocalAppearanceSettings
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.MaplePrimaryButton
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType

/**
 * “选择模型与分组”面板的唯一入口。刚登录时自动打开；账户页、首次引导与首页引导卡都调用 [open]，
 * 打开的是同一个挂在应用根部的面板，不在各页面另做一套。
 */
internal object MapleModelAccessPrompt {
    private val mutableVisible = MutableStateFlow(false)
    val visible: StateFlow<Boolean> = mutableVisible.asStateFlow()

    fun open() {
        mutableVisible.value = true
    }

    fun dismiss() {
        mutableVisible.value = false
    }
}

/** 保留实际模型计数，展示时优先使用分组目录声明的分类。 */
@Immutable
internal data class MapleGroupOffer(
    val group: MapleAccountGroup,
    val familyCounts: Map<MapleModelFamily, Int>,
) {
    fun count(family: MapleModelFamily): Int {
        val platformFamily = MapleModelFamily.ofPlatform(group.platform)
        return if (platformFamily == null) familyCounts[family] ?: 0
        else if (platformFamily == family) familyCounts.values.sum() else 0
    }
}

internal sealed interface MapleGroupOffersLoad {
    data object Loading : MapleGroupOffersLoad
    data class Ready(val offers: List<MapleGroupOffer>) : MapleGroupOffersLoad
    data class Failed(val message: String) : MapleGroupOffersLoad
}

/**
 * 面板状态：读取各分组的模型并归类，记录用户选的家族与分组，确认时交给账户层创建密钥。
 * 刚登录时什么都不预选；之后再打开时按当前分组回填，方便只换其中一项。
 */
@Stable
internal class MapleModelAccessStore(
    private val scope: CoroutineScope,
    private val readModels: suspend (String) -> MapleResult<List<String>> = MapleAccountRepository::groupModels,
) {
    var load by mutableStateOf<MapleGroupOffersLoad>(MapleGroupOffersLoad.Loading)
        private set
    var family by mutableStateOf<MapleModelFamily?>(null)
        private set
    var group by mutableStateOf<String?>(null)
        private set
    var smartRouting by mutableStateOf(false)
        private set
    var confirming by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    /** 确认后服务端要求先验证密钥：面板收起，由验证弹窗接着完成，完成后接入继续。 */
    var awaitingVerification by mutableStateOf(false)

    private var loadedGroups: List<MapleAccountGroup>? = null
    private var preselectGroup: String? = null
    private var loadJob: Job? = null
    private var selectionRevision = 0L
    @Volatile private var loadRevision = 0L

    private val offers: List<MapleGroupOffer>
        get() = (load as? MapleGroupOffersLoad.Ready)?.offers.orEmpty()

    fun prepare(state: MapleAccountState.SignedIn) {
        val retry = error != null || load is MapleGroupOffersLoad.Failed
        error = null
        selectionRevision++
        preselectGroup = state.selectedGroup.takeUnless { state.awaitingChoice || it.isBlank() }
        if (state.groups != loadedGroups || retry) {
            reload(state.groups, restoreSelection = true)
        } else {
            applyPreselection()
        }
    }

    /** 云端刷新只替换列表数据，保留用户正在点选的模型家族与分组。 */
    fun updateGroups(groups: List<MapleAccountGroup>) {
        if (groups == loadedGroups) return
        if (groups.map { it.name } == loadedGroups?.map { it.name }) {
            loadedGroups = groups
            val ready = load as? MapleGroupOffersLoad.Ready
            if (ready != null) {
                val updated = groups.associateBy { it.name }
                load = MapleGroupOffersLoad.Ready(ready.offers.map { it.copy(group = updated.getValue(it.group.name)) })
                reconcileSelection()
            }
        } else {
            reload(groups)
        }
    }

    fun retry() {
        loadedGroups?.let { reload(it, restoreSelection = family == null) }
    }

    private fun reload(groups: List<MapleAccountGroup>, restoreSelection: Boolean = false) {
        loadJob?.cancel()
        val request = ++loadRevision
        loadedGroups = groups
        val cached = offers.associateBy { it.group.name }
        val wasReady = load is MapleGroupOffersLoad.Ready
        val revision = selectionRevision
        error = null
        // 同一标识的名称、简介和倍率立即替换；已有内容不会为了后台读取退回加载页。
        load = if (wasReady) {
            MapleGroupOffersLoad.Ready(groups.mapNotNull { cached[it.name]?.copy(group = it) })
        } else {
            MapleGroupOffersLoad.Loading
        }
        if (wasReady && restoreSelection) applyPreselection()
        reconcileSelection()
        loadJob = scope.launch {
            val results = coroutineScope {
                groups.map { group ->
                    async(Dispatchers.IO) {
                        cached[group.name]?.copy(group = group)?.let { return@async it to null }
                        when (val result = readModels(group.name)) {
                            is MapleResult.Success -> MapleGroupOffer(group, MapleModelFamily.countsOf(result.value)) to null
                            is MapleResult.Failure -> null to result.message
                        }
                    }
                }.awaitAll()
            }
            if (request != loadRevision) return@launch
            val metadata = loadedGroups.orEmpty().associateBy { it.name }
            val failed = results.firstNotNullOfOrNull { it.second }
            val prepared = if (failed != null) {
                MapleGroupOffersLoad.Failed(failed)
            } else {
                MapleGroupOffersLoad.Ready(results.mapNotNull { it.first }.map { offer ->
                    offer.copy(group = metadata.getValue(offer.group.name))
                })
            }
            if (prepared is MapleGroupOffersLoad.Failed && wasReady) {
                error = prepared.message
            } else {
                load = prepared
                if (prepared is MapleGroupOffersLoad.Ready) {
                    if (restoreSelection && selectionRevision == revision) applyPreselection()
                    reconcileSelection()
                }
            }
        }
    }

    private fun reconcileSelection() {
        var chosen = family ?: return
        if (group != null && groupsFor(chosen).none { it.group.name == group }) {
            val selected = offers.firstOrNull { !it.group.automatic && it.group.name == group }
            val platformFamily = selected?.let { MapleModelFamily.ofPlatform(it.group.platform) }
            if (selected != null && platformFamily != null && selected.count(platformFamily) > 0) {
                chosen = platformFamily
                family = platformFamily
            } else {
                group = null
            }
        }
        if (smartRouting && autoOfferFor(chosen) == null) smartRouting = false
    }

    private fun applyPreselection() {
        val current = preselectGroup
        val offer = current?.let { name -> offers.firstOrNull { it.group.name == name } }
        if (current == null || offer == null) {
            family = null
            group = null
            smartRouting = false
            return
        }
        smartRouting = offer.group.automatic
        group = current.takeUnless { offer.group.automatic }
        family = MapleModelFamily.ofPlatform(offer.group.platform)?.takeIf { offer.count(it) > 0 }
            ?: offer.familyCounts.maxByOrNull { it.value }?.key
    }

    fun groupsFor(family: MapleModelFamily): List<MapleGroupOffer> =
        offers.filter { !it.group.automatic && it.count(family) > 0 }

    fun autoOfferFor(family: MapleModelFamily): MapleGroupOffer? =
        offers.firstOrNull { it.group.automatic && it.count(family) > 0 }

    fun groupCount(family: MapleModelFamily): Int =
        groupsFor(family).size + if (autoOfferFor(family) != null) 1 else 0

    fun selectFamily(target: MapleModelFamily) {
        selectionRevision++
        family = target
        error = null
        if (group != null && groupsFor(target).none { it.group.name == group }) group = null
        if (smartRouting && autoOfferFor(target) == null) smartRouting = false
    }

    fun selectGroup(name: String) {
        selectionRevision++
        group = name
        error = null
    }

    fun changeSmartRouting(enabled: Boolean) {
        selectionRevision++
        smartRouting = enabled
        error = null
    }

    private fun targetGroup(): String? {
        val chosen = family ?: return null
        return if (smartRouting) autoOfferFor(chosen)?.group?.name else group
    }

    val canConfirm: Boolean
        get() = !confirming && load is MapleGroupOffersLoad.Ready && targetGroup() != null

    fun confirm(onClosed: (success: Boolean) -> Unit) {
        val chosenFamily = family ?: return
        val target = targetGroup() ?: return
        confirming = true
        error = null
        scope.launch {
            val result = MapleAccountRepository.confirmModelChoice(target, chosenFamily)
            confirming = false
            when (result) {
                is MapleResult.Success -> onClosed(true)
                is MapleResult.Failure -> {
                    val verifying = (MapleAccountRepository.state.value as? MapleAccountState.SignedIn)
                        ?.inferenceVerification != null
                    if (verifying) {
                        awaitingVerification = true
                        onClosed(false)
                    } else {
                        error = result.message
                    }
                }
            }
        }
    }
}

/**
 * 挂在应用根部：刚登录（从未登录变为已登录且在等选择）时自动打开一次；恢复已有会话不弹，
 * 由账户页、首次引导与首页引导卡提供入口。[accountPageVisible] 时账户页自己显示密钥验证弹窗，这里不重复。
 */
@Composable
internal fun MapleModelAccessHost(accountPageVisible: Boolean, onOpenImageGen: () -> Unit = {}) {
    val account by MapleAccountRepository.state.collectAsStateWithLifecycle()
    val visible by MapleModelAccessPrompt.visible.collectAsStateWithLifecycle()
    val signedIn = account as? MapleAccountState.SignedIn
    val scope = rememberCoroutineScope()
    val store = remember { MapleModelAccessStore(scope) }
    val haptics = rememberMapleHaptics()

    LaunchedEffect(Unit) {
        var before: MapleAccountState? = null
        MapleAccountRepository.state.collect { current ->
            if (before is MapleAccountState.SignedOut && current is MapleAccountState.SignedIn && current.awaitingChoice) {
                MapleModelAccessPrompt.open()
            }
            if (current !is MapleAccountState.SignedIn) {
                MapleModelAccessPrompt.dismiss()
                store.awaitingVerification = false
            }
            before = current
        }
    }
    LaunchedEffect(visible, signedIn?.user?.id) {
        val current = MapleAccountRepository.state.value as? MapleAccountState.SignedIn
        if (visible && current != null) {
            store.prepare(current)
            MapleAccountRepository.refreshGroups()
        }
    }
    LaunchedEffect(visible, signedIn?.groups) {
        if (visible && signedIn != null) store.updateGroups(signedIn.groups)
    }
    LaunchedEffect(signedIn?.inferenceVerification == null) {
        if (signedIn?.inferenceVerification == null) store.awaitingVerification = false
    }

    // 收起动画期间保留最后一份账户数据，面板内容不会先变空再消失。
    val shown = rememberRetained(signedIn)
    MapleModelAccessSheet(
        show = visible && signedIn != null,
        state = shown,
        store = store,
        onDismiss = { if (!store.confirming) MapleModelAccessPrompt.dismiss() },
        onConfirm = {
            store.confirm { success ->
                if (success) haptics.confirm()
                MapleModelAccessPrompt.dismiss()
            }
        },
        onOpenImageGen = {
            MapleModelAccessPrompt.dismiss()
            onOpenImageGen()
        },
    )
    if (!accountPageVisible) {
        MapleTokenVerificationDialog(verification = signedIn?.inferenceVerification?.takeIf {
            it.purpose == MapleInferencePurpose.CHAT && (store.awaitingVerification || it.interactive)
        })
    }
}

@Composable
private fun MapleModelAccessSheet(
    show: Boolean,
    state: MapleAccountState.SignedIn?,
    store: MapleModelAccessStore,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    onOpenImageGen: () -> Unit,
) {
    GlassBottomSheet(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        progressiveBlur = LocalAppearanceSettings.current.progressiveBlurEnabled,
        title = stringResource(R.string.maple_model_access_title),
        allowDismiss = !store.confirming,
        onDismissRequest = onDismiss,
        insideMargin = DpSize(0.dp, 0.dp),
    ) { contentPadding ->
        val current = state ?: return@GlassBottomSheet
        // 标题栏浮在内容上方：内容先让出标题栏的高度，滚动时再从标题栏下面经过。
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(contentPadding)
                .navigationBarsPadding()
                .padding(top = MapleDimens.IconEndPadding, bottom = MapleDimens.CardContentPadding),
        ) {
            Text(
                text = stringResource(
                    if (current.awaitingChoice) R.string.maple_model_access_intro_new else R.string.maple_model_access_intro_switch,
                ),
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MapleDimens.PageHorizontal + MapleDimens.CardContentPadding)
                    .padding(bottom = MapleDimens.IconEndPadding),
            )
            SmallTitle(text = stringResource(R.string.maple_model_access_family_title))
            MapleCrossfade(state = store.load, modifier = Modifier.fillMaxWidth()) { load ->
                when (load) {
                    MapleGroupOffersLoad.Loading -> SettingsGroupCard {
                        MapleLoadingState(text = stringResource(R.string.maple_model_access_loading))
                    }
                    is MapleGroupOffersLoad.Failed -> SettingsGroupCard {
                        MapleErrorState(message = load.message, onAction = store::retry)
                    }
                    is MapleGroupOffersLoad.Ready -> Column(modifier = Modifier.fillMaxWidth()) {
                        FamilyGrid(store = store)
                        GroupChoices(store = store)
                    }
                }
            }
            MapleInlineError(
                message = store.error,
                modifier = Modifier.padding(horizontal = MapleDimens.PageHorizontal),
            )
            SettingsGroupCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MapleDimens.PageHorizontal)
                    .padding(bottom = MapleDimens.GroupSpacing),
            ) {
                ArrowPreference(
                    title = stringResource(R.string.image_gen_settings_title),
                    summary = stringResource(R.string.imagegen_enable_summary),
                    onClick = onOpenImageGen,
                )
            }
            MaplePrimaryButton(
                text = stringResource(
                    if (current.awaitingChoice) R.string.maple_model_access_confirm_new else R.string.maple_model_access_confirm_switch,
                ),
                onClick = onConfirm,
                enabled = store.canConfirm,
                loading = store.confirming,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MapleDimens.PageHorizontal),
            )
        }
    }
}

@Composable
private fun FamilyGrid(store: MapleModelAccessStore) {
    val haptics = rememberMapleHaptics()
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MapleDimens.PageHorizontal)
            .padding(bottom = MapleDimens.GroupSpacing),
    ) {
        // 每张卡片都放得下标识、名称和单选点时一行四个竖排卡片（与网页控制台一致）；
        // 手机竖屏一行两个横排卡片，标识、名称与单选点各占一段，互不遮挡，名称不被截断。
        val stacked = maxWidth >= FamilyStackedMinWidth * 4 + FamilyCardGap * 3
        val columns = if (stacked) 4 else 2
        Column(verticalArrangement = Arrangement.spacedBy(FamilyCardGap)) {
            MapleModelFamily.entries.chunked(columns).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(FamilyCardGap)) {
                    row.forEach { family ->
                        val count = store.groupCount(family)
                        FamilyCard(
                            family = family,
                            selected = store.family == family,
                            groupCount = count,
                            enabled = count > 0 && !store.confirming,
                            stacked = stacked,
                            onClick = {
                                haptics.click()
                                store.selectFamily(family)
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FamilyCard(
    family: MapleModelFamily,
    selected: Boolean,
    groupCount: Int,
    enabled: Boolean,
    stacked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MiuixTheme.colorScheme
    val borderColor by animateColorAsState(
        targetValue = if (selected) colors.primary else Color.Transparent,
        animationSpec = MapleMotion.fast(),
        label = "family_border",
    )
    val name = stringResource(family.labelRes())
    val count = if (groupCount > 0) {
        pluralStringResource(R.plurals.maple_model_access_family_groups, groupCount, groupCount)
    } else {
        stringResource(R.string.maple_model_access_family_none)
    }
    Card(
        modifier = modifier
            .alpha(if (groupCount > 0) 1f else DisabledAlpha)
            .squircleBorder(FamilyBorderWidth, borderColor, CardDefaults.CornerRadius),
        insideMargin = if (stacked) {
            PaddingValues(horizontal = MapleDimens.IconEndPadding, vertical = FamilyCardVerticalPadding)
        } else {
            PaddingValues(horizontal = FamilyCardCompactPadding, vertical = FamilyCardCompactPadding)
        },
        pressFeedbackType = PressFeedbackType.Sink,
        onClick = if (enabled) onClick else null,
    ) {
        if (stacked) {
            Box(modifier = Modifier.fillMaxWidth()) {
                // 单选点在右上角，与标识同一高度：卡片最窄时标识右缘与它之间仍有间隙，名称在标识下方，不会碰到它。
                RadioDot(selected = selected, modifier = Modifier.align(Alignment.TopEnd))
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    FamilyLogos(family = family, logoSize = FamilyLogoSize, overlap = 0.dp)
                    Spacer(modifier = Modifier.height(MapleDimens.IconEndPadding))
                    FamilyName(name = name)
                    FamilyCount(count = count)
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FamilyLogos(family = family, logoSize = FamilyCompactLogoSize, overlap = FamilyLogoOverlap)
                Spacer(modifier = Modifier.width(FamilyCompactGap))
                Column(modifier = Modifier.weight(1f)) {
                    FamilyName(name = name)
                    FamilyCount(count = count)
                }
                RadioDot(selected = selected, modifier = Modifier.padding(start = MapleDimens.IconEndPadding))
            }
        }
    }
}

/** 家族标识：竖排卡片里并排；横排卡片里叠放（后一个压住前一个的一部分，带卡片底色描边分隔）。 */
@Composable
private fun FamilyLogos(
    family: MapleModelFamily,
    logoSize: Dp,
    overlap: Dp,
) {
    val logos = family.logos()
    val ring = MiuixTheme.colorScheme.surfaceContainer
    val stacked = overlap > 0.dp
    val step = if (stacked) logoSize - overlap else logoSize + FamilyLogoGap
    Box(modifier = Modifier.size(width = logoSize + step * (logos.size - 1).coerceAtLeast(0), height = logoSize)) {
        logos.forEachIndexed { index, logo ->
            Image(
                painter = painterResource(logo),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .offset(x = step * index)
                    .size(logoSize)
                    .then(if (stacked) Modifier.border(FamilyBorderWidth, ring, CircleShape) else Modifier)
                    .clip(CircleShape),
            )
        }
    }
}

@Composable
private fun FamilyName(name: String) {
    Text(
        text = name,
        style = MiuixTheme.textStyles.body2,
        fontWeight = FontWeight.SemiBold,
        color = MiuixTheme.colorScheme.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun FamilyCount(count: String) {
    Text(
        text = count,
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun RadioDot(selected: Boolean, modifier: Modifier = Modifier) {
    val colors = MiuixTheme.colorScheme
    val fill by animateColorAsState(
        targetValue = if (selected) colors.primary else Color.Transparent,
        animationSpec = MapleMotion.fast(),
        label = "family_radio_fill",
    )
    val ring by animateColorAsState(
        targetValue = if (selected) colors.primary else colors.outline,
        animationSpec = MapleMotion.fast(),
        label = "family_radio_ring",
    )
    Box(
        modifier = modifier
            .size(RadioSize)
            .clip(CircleShape)
            .background(fill)
            .border(FamilyBorderWidth, ring, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        MapleExpand(visible = selected) {
            Box(modifier = Modifier.size(RadioDotSize).background(colors.onPrimary, CircleShape))
        }
    }
}

@Composable
private fun GroupChoices(store: MapleModelAccessStore) {
    val haptics = rememberMapleHaptics()
    val family = rememberRetained(store.family)
    MapleExpand(visible = store.family != null) {
        val shownFamily = family ?: return@MapleExpand
        val groups = store.groupsFor(shownFamily)
        val autoOffer = store.autoOfferFor(shownFamily)
        Column(modifier = Modifier.fillMaxWidth()) {
            SmallTitle(text = stringResource(R.string.maple_account_group_title))
            SettingsGroupCard {
                if (autoOffer != null) {
                    SwitchPreference(
                        checked = store.smartRouting,
                        onCheckedChange = store::changeSmartRouting,
                        title = stringResource(R.string.maple_model_access_smart_routing),
                        summary = stringResource(R.string.maple_model_access_smart_routing_summary),
                        startAction = { SettingsIcon(icon = Icons.Rounded.AltRoute) },
                        enabled = !store.confirming,
                    )
                }
                MapleExpand(visible = !store.smartRouting || autoOffer == null) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        groups.forEach { offer ->
                            BasicComponent(
                                title = offer.group.displayName,
                                summary = offer.group.description.takeIf { it.isNotBlank() },
                                startAction = { SettingsIcon(icon = Icons.Rounded.Layers) },
                                endActions = {
                                    StatusText(text = stringResource(R.string.maple_model_access_ratio, formatRatio(offer.group.ratio)))
                                    // 勾选位始终占位：选中与未选中的行，倍率都对齐在同一条线上。
                                    Box(
                                        modifier = Modifier
                                            .padding(start = MapleDimens.IconEndPadding)
                                            .size(MapleDimens.IconSize),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        MapleCrossfade(state = store.group == offer.group.name) { checked ->
                                            if (checked) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Check,
                                                    contentDescription = null,
                                                    tint = MiuixTheme.colorScheme.primary,
                                                    modifier = Modifier.size(MapleDimens.IconSize),
                                                )
                                            }
                                        }
                                    }
                                },
                                onClick = {
                                    haptics.click()
                                    store.selectGroup(offer.group.name)
                                },
                                enabled = !store.confirming,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun MapleModelFamily.labelRes(): Int = when (this) {
    MapleModelFamily.ANTHROPIC -> R.string.maple_model_family_anthropic
    MapleModelFamily.OPENAI -> R.string.maple_model_family_openai
    MapleModelFamily.DOMESTIC -> R.string.maple_model_family_domestic
    MapleModelFamily.OTHER -> R.string.maple_model_family_other
}

private fun MapleModelFamily.logos(): List<Int> = when (this) {
    MapleModelFamily.ANTHROPIC -> listOf(R.drawable.provider_logo_anthropic)
    MapleModelFamily.OPENAI -> listOf(R.drawable.provider_logo_openai)
    MapleModelFamily.DOMESTIC -> listOf(R.drawable.provider_logo_deepseek, R.drawable.provider_logo_kimi)
    MapleModelFamily.OTHER -> listOf(R.drawable.model_logo_gemini, R.drawable.model_logo_grok)
}

/** 一行四个竖排卡片时每张卡片的最小宽度：并排两个标识与右上角单选点之间留得出间隙。 */
private val FamilyStackedMinWidth = 112.dp
private val FamilyCardGap = 8.dp
private val FamilyCardVerticalPadding = 14.dp
private val FamilyCardCompactPadding = 12.dp
private val FamilyCompactGap = 10.dp
private val FamilyLogoSize = 26.dp
private val FamilyCompactLogoSize = 24.dp
private val FamilyLogoOverlap = 8.dp
private val FamilyLogoGap = 4.dp
private val FamilyBorderWidth = 1.5.dp
private val RadioSize = 14.dp
private val RadioDotSize = 5.dp
private const val DisabledAlpha = 0.4f
