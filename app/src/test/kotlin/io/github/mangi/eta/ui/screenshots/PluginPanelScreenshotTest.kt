package io.github.mangi.eta.ui.screenshots

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.plugin.PluginEntry
import io.github.mangi.eta.agent.plugin.PluginOffer
import io.github.mangi.eta.ui.components.chat.HomeStartPanel
import io.github.mangi.eta.ui.components.chat.HomeSuggestion
import io.github.mangi.eta.ui.components.plugin.PluginBadge
import io.github.mangi.eta.ui.components.plugin.PluginChatComposer
import io.github.mangi.eta.ui.components.plugin.pluginViewIcon
import io.github.mangi.eta.ui.screens.plugins.PluginOfferCard
import io.github.mangi.eta.ui.screens.plugins.PluginDetailOverview
import io.github.mangi.eta.ui.screens.plugins.PluginDetailFeatures
import io.github.mangi.eta.data.model.AppearanceSettings
import io.github.mangi.eta.data.model.AppearanceThemeMode
import io.github.mangi.eta.data.workspace.WorkspaceSelectionStore
import io.github.mangi.eta.ui.app.AgentAppTheme
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.plugin.LocalPluginPageSlot
import io.github.mangi.eta.ui.components.plugin.PluginEffectHostState
import io.github.mangi.eta.ui.components.plugin.PluginPanelPageHost
import io.github.mangi.eta.ui.components.plugin.PluginPanelSnapshot
import io.github.mangi.eta.ui.components.plugin.PluginPanelState
import io.github.mangi.eta.ui.components.plugin.PluginTarget
import io.github.mangi.eta.ui.components.plugin.PluginView
import io.github.mangi.eta.ui.components.plugin.PluginViewComponents
import io.github.mangi.eta.ui.components.plugin.pluginNativeIcon
import java.io.File
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import top.yukonga.miuix.kmp.squircle.LocalSquircleEnabled
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Host snapshots plus a test-only report for remaining components. Software canvas excludes glass shaders. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "zh-rCN-w392dp-h850dp-xhdpi",
    shadows = [SoftwareRuntimeShaderSupportShadow::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class PluginPanelScreenshotTest {
    private data class Scene(val name: String, val width: Int, val dark: Boolean, val scale: Float = 1f, val page: Boolean = false)

    @Test
    fun realPanelsMeasureAndDrawAcrossThemesAndCompactWidths() {
        val directory = System.getProperty("maple.screenshots.dir")?.let { File(it).apply { mkdirs() } }
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).apply { get().setTheme(R.style.Theme_Eta) }.setup().visible()
        val activity = controller.get()
        WorkspaceSelectionStore.init(activity)
        val decor = activity.window.decorView
        val looper = shadowOf(Looper.getMainLooper())
        val names = listOf("styles", "clipboard", "workbench", "toolbox", "escape", "album", "album-empty", "report")
        val documents = names.associateWith { name ->
            JSONObject(requireNotNull(javaClass.getResourceAsStream("/plugins/$name.json")).bufferedReader().use { it.readText() })
        }.toMutableMap()
        // Optional local snapshots from the actual market archives, not bundled with the application.
        val nativePanels = listOf("money", "dashboard").filter { name ->
            val snapshot = directory?.resolve("$name.json")?.takeIf(File::isFile) ?: return@filter false
            documents[name] = JSONObject(snapshot.readText())
            true
        }
        val marketPanels = directory?.resolve("market")?.listFiles().orEmpty().filter { it.extension == "json" }.map { file ->
            val key = "market-" + file.nameWithoutExtension
            documents[key] = JSONObject(file.readText())
            key
        }
        val covered = mutableSetOf<String>()
        fun collectTypes(node: JSONObject) {
            node.optString("type").takeIf { it in PluginViewComponents }?.let { covered.add(it) }
            for (field in listOf("children", "items")) {
                val children = node.optJSONArray(field) ?: continue
                for (i in 0 until children.length()) children.optJSONObject(i)?.let(::collectTypes)
            }
        }
        documents.values.forEach { collectTypes(it.getJSONObject("view")) }
        assertEquals(PluginViewComponents.toSet(), covered)
        val scenes = names.flatMap { listOf(Scene(it, 392, false), Scene(it, 392, true), Scene(it, 320, false, 1.4f)) } +
            listOf(Scene("escape", 392, false, page = true), Scene("escape", 392, true, page = true),
                Scene("escape", 320, false, 1.4f, page = true)) +
            (nativePanels + marketPanels).flatMap { listOf(Scene(it, 392, false, page = true), Scene(it, 392, true, page = true),
                Scene(it, 320, false, 1.4f, page = true)) }
        val previews = listOf("catalog", "detail", "home").flatMap {
            listOf(Scene(it, 392, false), Scene(it, 392, true), Scene(it, 320, false, 1.4f))
        }
        val offers = listOf(
            PluginOffer("@brody715/dsh-skincare", "0.3.1", "护肤知识库", "增强宿主 Agent 的护肤知识与证据核对能力：13 个链接式中文知识模块与 AAD 来源索引", "search", "", ""),
            PluginOffer("@ccch1mneyyy/dsh-media", "0.4.0", "生图生视频", "通过当前主机生成图片和视频", "media", "", ""),
            PluginOffer("@chinatusu/local-git", "0.1.1", "Git", "在 DSH Go 里查看和操作本地 Git 仓库：状态、暂存、提交、分支、提交记录、远程仓库配置。", "tools", "", ""),
        )
        val detail = PluginEntry("dsh-ddj-go", "0.2.4", "叮咚鸡 Go", "原生仪表盘和文件面板，可浏览手稿、图稿及手稿文书。",
            enabled = true, generation = 1, installedFrom = "", web = true,
            native = JSONObject("""{"contributes":{
                "panels":[{"id":"files","ready":true},{"id":"dashboard","ready":true}],
                "composer.strip":[{"id":"status","ready":true}],"composer.tools":[{"id":"files","ready":true}]}}"""),
            issues = listOf("Unsupported injected services: webServer", "Web client contributions require the original web host"),
            tools = listOf("ddj_go_dashboard", "ddj_go_files").map { JSONObject().put("name", it) })
        val homeEntry = PluginEntry("home", "1", "工具箱", enabled = true, generation = 1,
            native = JSONObject("""{"contributes":{
                "emptyState.starters":[{"id":"notes","ready":true,"label":"速记便签","subtitle":"记录灵感","icon":"note"},
                  {"id":"qr","ready":true,"label":"二维码工作台","subtitle":"生成二维码","icon":"qr"}],
                "composer.strip":[{"id":"status","ready":true,"icon":"chart","text":"手稿 · 2/4 · 写作"}],
                "composer.actions":[{"id":"new","ready":true,"label":"新建便签","icon":"note"},
                  {"id":"clock","ready":true,"label":"番茄钟","icon":"clock"}]}}"""))
        var scene by mutableStateOf(scenes.first())
        var lastLayout: Scene? = null
        val actions = mutableListOf<Pair<String, Any?>>()
        // Own the frame clock: the AndroidUiDispatcher used by another test may hold a stale looper.
        val clock = BroadcastFrameClock()
        val recomposeScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + clock)
        val recomposer = Recomposer(recomposeScope.coroutineContext)
        try {
            recomposeScope.launch { recomposer.runRecomposeAndApplyChanges() }
            activity.setContent(parent = recomposer) {
                val current = scene
                key(current) {
                    val response = documents[current.name]
                    val appearance = AppearanceSettings(
                        themeMode = if (current.dark) AppearanceThemeMode.DARK else AppearanceThemeMode.LIGHT,
                        progressiveBlurEnabled = false,
                    )
                    AgentAppTheme(appearance = appearance) {
                        CompositionLocalProvider(
                            LocalSquircleEnabled provides false,
                            LocalDensity provides Density(2f, current.scale),
                        ) {
                            // Robolectric also remeasures the decor with the device width during frame callbacks.
                            // Pin the content width so size springs do not alternate between the two constraints.
                            if (response == null) {
                                Column(Modifier.width(current.width.dp).fillMaxHeight()
                                    .background(MiuixTheme.colorScheme.background)
                                    .onGloballyPositioned { lastLayout = current }) {
                                    if (current.name == "detail") {
                                        Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = MapleDimens.PageTopSpacing)) {
                                            PluginDetailOverview(detail.name, detail.title, detail.description, detail, null, null)
                                            PluginDetailFeatures(detail)
                                        }
                                    } else if (current.name == "catalog") {
                                        Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = MapleDimens.PageTopSpacing)) {
                                            for (offer in offers) PluginOfferCard(offer, null, null, Modifier, {}, {}, {})
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
                                                verticalAlignment = Alignment.CenterVertically) {
                                                PluginBadge("ddj", "叮咚鸡", size = MapleDimens.ButtonHeight)
                                                PluginBadge("emoji", "🍁", size = MapleDimens.IconSize)
                                                PluginBadge("small", "魔法上下文", size = MapleDimens.ButtonIconSize)
                                            }
                                        }
                                    } else {
                                        HomeStartPanel(
                                            listOf(HomeSuggestion("写代码", pluginViewIcon("code"), "实现一个功能"),
                                                HomeSuggestion("看项目", pluginViewIcon("folder"), "梳理项目结构"),
                                                HomeSuggestion("分析问题", pluginViewIcon("search"), "排查运行错误"),
                                                HomeSuggestion("整理文档", pluginViewIcon("document"), "总结最近的改动")),
                                            true, false, {}, {}, {}, Modifier.weight(1f), listOf(homeEntry),
                                        )
                                        PluginChatComposer({ "" }, false, Modifier.padding(horizontal = MapleDimens.PageHorizontal), listOf(homeEntry))
                                    }
                                }
                                return@CompositionLocalProvider
                            }
                            val view = response.getJSONObject("view")
                            val entry = PluginEntry(response.optString("name", current.name), "1.0.0",
                                view.optString("title").ifBlank { response.optString("title", current.name) },
                                icon = when (current.name) {
                                    "money" -> "wallet"
                                    "dashboard" -> "chart"
                                    else -> response.optString("icon")
                                })
                            val data = response.optJSONObject("data") ?: JSONObject()
                            if (current.page) {
                                val scope = rememberCoroutineScope()
                                val slot = remember {
                                    val owner = PluginEffectHostState(activity, scope)
                                    val target = PluginTarget(entry, "panels", JSONObject().put("title", response.optString("title", entry.title)))
                                    owner.panel = PluginPanelState(target, "zh-Hans", "").apply {
                                        snapshot = PluginPanelSnapshot(view, data, null, false)
                                        loading = false
                                    }
                                    mutableStateOf<PluginEffectHostState?>(owner)
                                }
                                Column(Modifier.width(current.width.dp).fillMaxHeight().onGloballyPositioned { lastLayout = current }) {
                                    CompositionLocalProvider(LocalPluginPageSlot provides slot) { PluginPanelPageHost() }
                                }
                            } else Column(Modifier.width(current.width.dp).fillMaxHeight().background(MiuixTheme.colorScheme.surface)
                                .verticalScroll(rememberScrollState()).padding(MapleDimens.CardContentPadding)) {
                                PluginView(
                                    entry = entry, view = view, data = data,
                                    modifier = Modifier.onGloballyPositioned { if (it.size.height > 0) lastLayout = current },
                                    onAction = { id, value -> actions.add(id to value) },
                                )
                            }
                        }
                    }
                }
            }
            for (next in previews + scenes) {
                scene = next
                val width = next.width * 2
                val height = when (next.name) {
                    "catalog" -> if (next.width == 320) 2200 else 1700
                    "detail" -> if (next.width == 320) 3200 else 2100
                    "workbench", "report" -> 4400
                    "album" -> 2600
                    "escape" -> if (next.page) 1700 else 3400
                    else -> 1700
                }
                fun settle() = repeat(36) {
                    Snapshot.sendApplyNotifications()
                    looper.idle()
                    looper.idleFor(Duration.ofMillis(16))
                    clock.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
                    decor.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                    decor.layout(0, 0, width, height)
                }
                fun capture(name: String) {
                    if (directory == null) return
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    try {
                        decor.draw(Canvas(bitmap))
                        val mode = if (next.dark) "dark" else "light"
                        File(directory, "plugin-$name-$mode-${next.width}.png").outputStream().use {
                            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                        }
                    } finally {
                        bitmap.recycle()
                    }
                }
                settle()
                assertTrue("Panel did not compose: $next", lastLayout == next)
                capture(if (next.page && next.name == "escape") "page" else next.name)
                val root = requireNotNull(findRoot(decor)).semanticsOwner.unmergedRootSemanticsNode
                if (next.name == "catalog") {
                    fun centered(letter: String, name: String) {
                        val node = root.textNode(letter)
                        val outer = generateSequence(node) { it.parent }
                            .first { it.config.getOrNull(SemanticsProperties.TestTag) == "plugin_badge:$name" }.boundsInRoot
                        assertTrue("Invisible badge: $name", outer.width > 0 && outer.height > 0)
                        assertEquals("$name: center X", outer.center.x, node.boundsInRoot.center.x, 1.5f)
                        assertEquals("$name: center Y", outer.center.y, node.boundsInRoot.center.y, 1.5f)
                    }
                    offers.forEach { offer ->
                        centered(offer.title.take(1), offer.name)
                        val heading = root.textNode(offer.title).boundsInRoot
                        val description = root.textNode(offer.description).boundsInRoot
                        assertTrue("Title/summary overlap: $next", heading.bottom < description.top)
                    }
                    centered("叮", "ddj")
                    centered("魔", "small")
                    centered("🍁", "emoji")
                    continue
                }
                if (next.name == "detail") {
                    val access = root.button(activity.getString(R.string.maple_plugin_project_access,
                        activity.getString(R.string.maple_home_workspace_default)))
                    assertTrue("Read access control disabled", !access.config.contains(SemanticsProperties.Disabled))
                    root.textNode(activity.getString(R.string.maple_plugin_settings_loaded))
                    root.textNode(activity.getString(R.string.maple_plugin_web_only))
                    val badge = root.textNode("叮")
                    val frame = generateSequence(badge) { it.parent }
                        .first { it.config.getOrNull(SemanticsProperties.TestTag) == "plugin_badge:dsh-ddj-go" }.boundsInRoot
                    assertEquals(frame.center.x, badge.boundsInRoot.center.x, 1.5f)
                    assertEquals(frame.center.y, badge.boundsInRoot.center.y, 1.5f)
                    val tools = root.button(activity.getString(R.string.maple_plugin_settings_tools))
                    tools.click()
                    settle()
                    root.textNode("ddj_go_files")
                    root.textNode("ddj_go_dashboard")
                    continue
                }
                if (next.name == "home") {
                    val first = root.textNode("速记便签").boundsInRoot
                    val second = root.textNode("二维码工作台").boundsInRoot
                    if (next.width == 392) {
                        assertEquals(first.top, second.top, 1f)
                        assertTrue(first.right < second.left)
                    } else assertTrue(first.bottom < second.top)
                    assertTrue(root.textNode("记录灵感").boundsInRoot.top > first.bottom)
                    assertTrue(root.textNode("手稿 · 2/4 · 写作").boundsInRoot.bottom < root.textNode("新建便签").boundsInRoot.top)
                    root.button("番茄钟")
                    continue
                }
                if (next.name in marketPanels) {
                    val fixture = documents.getValue(next.name)
                    val icon = fixture.optString("icon")
                    if (icon.isNotBlank()) assertTrue("Missing icon: $icon", pluginNativeIcon(icon) != null)
                    val heading = root.textNode(fixture.getString("title"))
                    // Market replays include tabs and data-bound children, not
                    // only the static stacks used by the curated fixtures below.
                    if (next.name.startsWith("market-replay-")) {
                        assertTrue("Missing panel identity: $next",
                            fixture.getString("pkg").isNotBlank() && fixture.getString("id").isNotBlank())
                        val frame = heading.boundsInRoot
                        assertTrue("Invisible panel title: $next", frame.width > 0 && frame.height > 0)
                        continue
                    }
                    when (next.name) {
                        "market-context-gate", "market-round-status" -> {
                            val data = fixture.getJSONObject("data")
                            root.textNode(data.getString("state"))
                            root.textNode(data.getString(if (next.name == "market-context-gate") "plan" else "threshold"))
                        }
                        "market-real-context", "market-real-island" -> {
                            val context = next.name == "market-real-context"
                            root.textNode("25%")
                            root.textNode(if (context) "4k/16k" else "4K / 16K")
                            val first = root.textNode(if (context) "剩余可用" else "状态").boundsInRoot
                            val last = root.textNode(if (context) "输入" else "今日费用").boundsInRoot
                            if (next.width == 392) {
                                assertEquals(first.top, last.top, 1f)
                                assertTrue(first.right < last.left)
                            } else assertTrue(first.bottom < last.top)
                        }
                        "market-synthetic-figures" -> {
                            root.describedNode("synthetic-chart.png")
                            root.textNode("data.csv")
                        }
                        "market-synthetic-manuscript" -> root.textNode("draft.md")
                        "market-synthetic-documents" -> root.textNode("cover-letter.txt")
                        "market-empty-roots-manuscript" -> root.textNode("这个目录里还没有文件。")
                    }
                    val first = fixture.getJSONObject("view").getJSONArray("children").getJSONObject(0)
                    (first.opt("label") as? String)?.let { root.textNode(it) }
                    continue
                }
                if (next.name in nativePanels) {
                    if (next.name == "money") {
                        val left = root.textNode("余额").boundsInRoot
                        val right = root.textNode("API 花费").boundsInRoot
                        if (next.width == 392) {
                            assertEquals(left.top, right.top, 1f)
                            assertTrue(left.right < right.left)
                        }
                        val scroller = generateSequence(root.textNode("余额")) { it.parent }
                            .first { it.config.contains(SemanticsActions.ScrollBy) }
                        val scroll = scroller.config[SemanticsActions.ScrollBy].action!!
                        assertTrue(scroll(0f, height * 0.58f))
                        settle()
                        capture("money-trend")
                        assertTrue(scroll(0f, height * 10f))
                        settle()
                        capture("money-actions")
                        assertTrue(root.button("价目表").boundsInRoot.height >= MapleDimens.ButtonHeight.value * 2)
                    } else {
                        root.textNode("应用工作区")
                        root.button("刷新")
                    }
                    continue
                }
                if (next.page) {
                    val first = root.button("编辑原文").boundsInRoot
                    val second = root.button("JSON 字符串转义").boundsInRoot
                    assertTrue("Action covered by page chrome: $next $first $second",
                        first.top > 0 && second.top > first.bottom && second.bottom <= height)
                    val scroller = generateSequence(root.button("编辑原文")) { it.parent }
                        .first { it.config.contains(SemanticsActions.ScrollBy) }
                    assertTrue(scroller.config[SemanticsActions.ScrollBy].action?.invoke(0f, height.toFloat()) == true)
                    settle()
                    val last = root.button("插入结果到草稿").boundsInRoot
                    assertTrue("Last action inaccessible after scroll: $next $last",
                        last.height >= MapleDimens.ButtonHeight.value * 2 && last.bottom <= height)
                    capture("scrolled")
                    continue
                }
                actions.clear()
                when (next.name) {
                    "styles" -> {
                        val label = root.textNode("已完成").layoutResult()
                        assertEquals(androidx.compose.ui.text.style.TextAlign.End, label.layoutInput.style.textAlign)
                    }
                    "album" -> {
                        root.textNode("已用空间")
                        root.textNode("本周新贴纸")
                        root.textNode("海边")
                        root.textNode("回家路上")
                        val first = root.describedNode("海")
                        val second = root.describedNode("日落")
                        assertEquals(first.boundsInRoot.top, second.boundsInRoot.top, 1f)
                        assertTrue(first.boundsInRoot.right < second.boundsInRoot.left)
                        val third = root.describedNode("苔").boundsInRoot
                        val last = root.describedNode("暮色").boundsInRoot
                        val firstBounds = first.boundsInRoot
                        assertTrue("Gallery overlap: $next", firstBounds.bottom < last.top)
                        if (next.width == 320) {
                            assertEquals(firstBounds.left, third.left, 1f)
                            assertEquals(second.boundsInRoot.left, last.left, 1f)
                            assertEquals(third.top, last.top, 1f)
                        } else {
                            assertEquals(firstBounds.top, third.top, 1f)
                            assertEquals(firstBounds.left, last.left, 1f)
                        }
                        root.button("清空").click()
                        assertEquals("clear", actions.single().first)
                    }
                    "album-empty" -> {
                        root.textNode("还没有贴纸")
                        root.button("放回").click()
                        assertEquals("restore", actions.single().first)
                    }
                    "report" -> {
                        listOf("本周已同步 3 份报告", "正在整理周报", "3/12", "份数", "已归档", "本周", "报告封面")
                            .forEach { root.textNode(it) }
                        root.describedNode("周一: 每日新增 2; 周二: 每日新增 4; 周三: 每日新增 3")
                        for (text in listOf("日期", "份数", "本周", "上周", "9", "6")) {
                            val node = root.textNode(text)
                            val box = node.boundsInRoot
                            assertTrue("Clipped report cell: $next $text $box", box.width > 0 && box.left >= 0 && box.right <= width)
                            assertEquals("$text width: $next", node.layoutResult().size.width.toFloat(), box.width, 1f)
                        }
                        val previous = root.textNode("上周").boundsInRoot
                        val current = root.textNode("本周").boundsInRoot
                        if (next.width == 320) assertTrue(previous.top > root.textNode("9").boundsInRoot.bottom)
                        else {
                            assertEquals(current.top, previous.top, 1f)
                            assertTrue(current.right < previous.left)
                            assertEquals(root.textNode("9").boundsInRoot.top, root.textNode("6").boundsInRoot.top, 1f)
                        }
                        val show = root.describedNode(activity.getString(R.string.maple_plugin_figures_show_data))
                        assertTrue(show.config.contains(SemanticsActions.OnClick))
                        assertTrue(show.boundsInRoot.left >= 0 && show.boundsInRoot.right <= width)
                        show.click()
                        settle()
                        root.textNode(activity.getString(R.string.maple_plugin_figures_category))
                        val hide = root.describedNode(activity.getString(R.string.maple_plugin_figures_hide_data))
                        assertTrue(hide.config.contains(SemanticsActions.OnClick))
                        hide.click()
                        settle()
                        root.describedNode("样本")
                        root.button("近三十天").click()
                        root.button("发布周报").click()
                        assertEquals(listOf("range", "publish"), actions.map { it.first })
                        assertEquals("month", (actions.first().second as JSONObject).getString("value"))
                        assertTrue((actions.last().second as JSONObject).getBoolean("confirmed"))
                    }
                    "clipboard" -> {
                        val preview = documents.getValue("clipboard").getJSONObject("data").getString("preview")
                        val node = root.textNode(preview)
                        val layout = node.layoutResult()
                        assertEquals("Preview clipped by parent: $next", layout.size.height.toFloat(), node.boundsInRoot.height, 1f)
                        assertEquals(next.toString(), preview.length, layout.getLineEnd(layout.lineCount - 1, visibleEnd = true))
                        assertTrue("Preview clipped: $next", !layout.hasVisualOverflow)
                        if (next.width == 320) assertTrue("Expected wrapped preview", layout.lineCount > 1)
                        val labels = listOf("JSON 格式化", "Base64 解码", "Base64 编码", "时间戳转日期", "提取链接", "复制原文", "清空")
                        val buttons = labels.map { root.button(it) }
                        val bounds = buttons.map { it.boundsInRoot }
                        bounds.forEach {
                            assertEquals(next.toString(), MapleDimens.CardContentPadding.value * 2, it.left, 1f)
                            assertEquals(next.toString(), width - it.left, it.right, 1f)
                            assertTrue("Short button: $next $it", it.height >= MapleDimens.ButtonHeight.value * 2)
                        }
                        bounds.zipWithNext().forEach { (a, b) ->
                            assertEquals("Inconsistent button gaps: $next", MapleDimens.PageTopSpacing.value * 2, b.top - a.bottom, 1f)
                        }
                        buttons.forEach { it.click() }
                        assertEquals(listOf("json", "b64dec", "b64enc", "time", "links", "copyraw", "clear"), actions.map { it.first })
                    }
                    "workbench" -> {
                        root.textNode("名称 *")
                        val settings = root.button("设置").boundsInRoot
                        val preview = root.button("预览")
                        assertEquals(settings.width, preview.boundsInRoot.width, 1f)
                        assertTrue(settings.right < preview.boundsInRoot.left)
                        val save = root.button("保存设置")
                        assertTrue("Last tag clipped", root.button("code").boundsInRoot.height >= MapleDimens.ButtonHeight.value * 2)
                        val ratings = (1..5).map { root.button(it.toString()).boundsInRoot }
                        assertTrue("Uneven rating row: $ratings", ratings.all { it.top == ratings.first().top })
                        assertTrue("Submit clipped: $next", save.boundsInRoot.height >= MapleDimens.ButtonHeight.value * 2)
                        save.click()
                        assertEquals("save", actions.single().first)
                        assertEquals(13, (actions.single().second as JSONObject).getJSONObject("values").length())
                        root.button("增加").click()
                        settle()
                        root.textNode("37.5")
                        preview.click()
                        settle()
                        root.textNode("已保存")
                        // This original fixture has an invalid PNG. Its alt initial must remain centered
                        // in the circular retry target, including while using enlarged system fonts.
                        val initial = root.textNode("示").boundsInRoot
                        val avatar = root.button("示").boundsInRoot
                        assertEquals(next.toString(), avatar.center.x, initial.center.x, 1f)
                        assertEquals(next.toString(), avatar.center.y, initial.center.y, 1f)
                        capture("preview")
                        root.button("数据格式").click()
                        settle()
                        root.textNode("return { patch: { form: validatedValues } };")
                        root.describedNode(activity.getString(R.string.copy_code))
                        capture("code")
                    }
                    "escape" -> {
                        val data = documents.getValue("escape").getJSONObject("data")
                        root.textNode(data.getString("inputText"))
                        val result = root.textNode(data.getString("resultText"))
                        assertEquals(result.layoutResult().size.height.toFloat(), result.boundsInRoot.height, 1f)
                        val copy = root.button("复制结果")
                        assertTrue("Extra blank rows before copy: $next",
                            copy.boundsInRoot.top - result.boundsInRoot.bottom <= MapleDimens.CardContentPadding.value * 2 + 1)
                        copy.click()
                        root.button("插入结果到草稿").click()
                        assertEquals(listOf("copy", "insert"), actions.map { it.first })
                    }
                }
            }
        } finally {
            recomposer.cancel()
            recomposeScope.cancel()
            controller.pause().stop().destroy()
            looper.idle()
        }
    }

    private fun findRoot(view: View): ViewRootForTest? {
        if (view is ViewRootForTest) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) findRoot(view.getChildAt(i))?.let { return it }
        return null
    }

    private fun SemanticsNode.textNode(text: String): SemanticsNode {
        fun find(node: SemanticsNode): SemanticsNode? {
            if (node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true) return node
            return node.children.firstNotNullOfOrNull(::find)
        }
        return requireNotNull(find(this)) { "Missing text: $text" }
    }

    private fun SemanticsNode.describedNode(text: String): SemanticsNode {
        fun find(node: SemanticsNode): SemanticsNode? {
            if (node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(text) == true) return node
            return node.children.firstNotNullOfOrNull(::find)
        }
        return requireNotNull(find(this)) { "Missing content description: $text" }
    }

    private fun SemanticsNode.layoutResult(): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        check(config[SemanticsActions.GetTextLayoutResult].action?.invoke(results) == true)
        return results.single()
    }

    private fun SemanticsNode.button(text: String): SemanticsNode {
        fun find(node: SemanticsNode, parent: SemanticsNode?): SemanticsNode? {
            val button = if (node.config.contains(SemanticsActions.OnClick)) node else parent
            if (button != null && node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true) return button
            return node.children.firstNotNullOfOrNull { find(it, button) }
        }
        return requireNotNull(find(this, null)) { "Missing button: $text" }
    }

    private fun SemanticsNode.click() = assertTrue(config[SemanticsActions.OnClick].action?.invoke() == true)
}
