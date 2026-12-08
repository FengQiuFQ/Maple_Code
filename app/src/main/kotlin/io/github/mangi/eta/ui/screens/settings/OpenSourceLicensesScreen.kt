package io.github.mangi.eta.ui.screens.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Description
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.settingsGroup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 随应用打包的许可证与声明文件目录；新增文件放进这里即可在本页出现。 */
private const val LICENSE_ASSET_DIR = "licenses"

/** 本项目的许可证正文（与仓库根目录 LICENSE 相同）。 */
private const val PROJECT_LICENSE_FILE = "GPL-3.0.txt"

/** 正文按固定行数分块交给 Lazy 列表，块之间不加间距，拼起来就是原文。 */
private const val LINES_PER_BLOCK = 40

private sealed interface LicenseListState {
    data object Loading : LicenseListState
    data class Loaded(val files: List<String>) : LicenseListState
    data class Failed(val reason: String) : LicenseListState
}

private sealed interface LicenseDocumentState {
    data object Loading : LicenseDocumentState
    data class Loaded(val blocks: List<String>) : LicenseDocumentState
    data class Failed(val reason: String) : LicenseDocumentState
}

/** 打开中的许可证：[title] 作面板标题，[file] 为许可证目录下的文件名。 */
private data class OpenedLicense(val title: String, val file: String)

/**
 * 开源许可：本项目许可证与随应用打包的全部第三方许可证、声明文件。
 * 正文从 assets 原样读出，以等宽字体在底部面板中滚动显示，不做任何改写。
 */
@Composable
internal fun OpenSourceLicensesScreen(
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val assets = remember(context) { context.assets }

    var listReloadKey by remember { mutableIntStateOf(0) }
    var listState by remember { mutableStateOf<LicenseListState>(LicenseListState.Loading) }
    LaunchedEffect(listReloadKey) {
        listState = LicenseListState.Loading
        listState = try {
            val files = withContext(Dispatchers.IO) {
                assets.list(LICENSE_ASSET_DIR).orEmpty()
                    .filter { it.isNotBlank() }
                    .sortedBy { it.lowercase() }
            }
            LicenseListState.Loaded(files)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            LicenseListState.Failed(failure.message ?: failure.javaClass.simpleName)
        }
    }

    var openedLicense by remember { mutableStateOf<OpenedLicense?>(null) }
    var retainedLicense by remember { mutableStateOf<OpenedLicense?>(null) }
    if (openedLicense != null) retainedLicense = openedLicense
    var documentReloadKey by remember { mutableIntStateOf(0) }
    var documentState by remember { mutableStateOf<LicenseDocumentState>(LicenseDocumentState.Loading) }
    LaunchedEffect(openedLicense, documentReloadKey) {
        val target = openedLicense ?: return@LaunchedEffect
        documentState = LicenseDocumentState.Loading
        documentState = try {
            val blocks = withContext(Dispatchers.IO) {
                assets.open("$LICENSE_ASSET_DIR/${target.file}").bufferedReader(Charsets.UTF_8).use { reader ->
                    reader.readText()
                        .lines()
                        .chunked(LINES_PER_BLOCK)
                        .map { lines -> lines.joinToString(separator = "\n") }
                }
            }
            LicenseDocumentState.Loaded(blocks)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            LicenseDocumentState.Failed(failure.message ?: failure.javaClass.simpleName)
        }
    }

    val projectTitle = stringResource(R.string.maple_brand_app_name)

    ScaffoldPage(
        title = stringResource(R.string.maple_route_licenses),
        onBack = onBack,
        overlay = {
            GlassBottomSheet(
                show = openedLicense != null,
                backdrop = currentGlassOverlayBackdrop(),
                progressiveBlur = false,
                title = retainedLicense?.title,
                onDismissRequest = { openedLicense = null },
                onDismissFinished = { if (openedLicense == null) retainedLicense = null },
                insideMargin = DpSize(0.dp, 0.dp),
            ) { _ ->
                LicenseDocumentContent(
                    state = documentState,
                    onRetry = { documentReloadKey += 1 },
                )
            }
        },
    ) {
        settingsGroup(
            key = "licenses_project",
            titleRes = R.string.maple_settings_licenses_group_project,
        ) {
            MapleArrowPreference(
                title = projectTitle,
                summary = stringResource(R.string.maple_settings_licenses_project_license),
                icon = Icons.Rounded.Code,
                onClick = { openedLicense = OpenedLicense(title = projectTitle, file = PROJECT_LICENSE_FILE) },
            )
        }

        settingsGroup(
            key = "licenses_files",
            titleRes = R.string.maple_settings_licenses_group_files,
        ) {
            MapleCrossfade(
                state = listState,
                modifier = Modifier.fillMaxWidth(),
                transform = MapleMotion.StateSwap,
            ) { state ->
                when (state) {
                    LicenseListState.Loading -> MapleLoadingState(
                        text = stringResource(R.string.maple_settings_licenses_loading),
                    )
                    is LicenseListState.Failed -> MapleErrorState(
                        message = state.reason,
                        onAction = { listReloadKey += 1 },
                    )
                    is LicenseListState.Loaded -> if (state.files.isEmpty()) {
                        ListEmptyState(title = stringResource(R.string.maple_settings_licenses_empty))
                    } else {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            state.files.forEach { file ->
                                val title = file.substringBeforeLast('.')
                                MapleArrowPreference(
                                    title = title,
                                    summary = file,
                                    icon = Icons.Rounded.Description,
                                    onClick = { openedLicense = OpenedLicense(title = title, file = file) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LicenseDocumentContent(
    state: LicenseDocumentState,
    onRetry: () -> Unit,
) {
    val density = LocalDensity.current
    val sheetHeight = with(density) { LocalWindowInfo.current.containerSize.height.toDp() } * 0.72f
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(sheetHeight)
            .navigationBarsPadding(),
    ) {
        MapleCrossfade(
            state = state,
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter,
            transform = MapleMotion.StateSwap,
        ) { documentState ->
            when (documentState) {
                LicenseDocumentState.Loading -> MapleLoadingState(
                    text = stringResource(R.string.maple_state_loading),
                )
                is LicenseDocumentState.Failed -> MapleErrorState(
                    message = documentState.reason,
                    onAction = onRetry,
                )
                is LicenseDocumentState.Loaded -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        horizontal = MapleDimens.CardContentPadding,
                        vertical = MapleDimens.GroupSpacing,
                    ),
                ) {
                    itemsIndexed(documentState.blocks) { _, block ->
                        Text(
                            text = block,
                            style = MiuixTheme.textStyles.body2.copy(fontFamily = FontFamily.Monospace),
                            color = MiuixTheme.colorScheme.onSurface,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}
