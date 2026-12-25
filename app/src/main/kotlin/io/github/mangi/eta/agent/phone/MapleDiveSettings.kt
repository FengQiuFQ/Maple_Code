package io.github.mangi.eta.agent.phone

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.StringRes
import io.github.mangi.eta.R
import io.github.mangi.eta.data.model.ReasoningEffort
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class MapleDiveSettings(
    /** 输入框靠上或靠下；隐藏输入框时保留位置选择。 */
    val topInput: Boolean = true,
    /** 当前屏幕上是否显示输入框，不控制回答的显示。 */
    val showInput: Boolean = true,
    val artseekEnabled: Boolean = false,
    /** 仅用于屏上任务，独立于普通会话的思考设置。 */
    val reasoningEffort: ReasoningEffort = ReasoningEffort.DEFAULT,
    val caption: MapleDiveCaptionStyle = MapleDiveCaptionStyle(),
    val edgeGlow: Boolean = true,
    val glowPalette: GlowPalette = GlowPalette.AURORA,
    val glowBrightness: GlowBrightness = GlowBrightness.SOFT,
)

internal enum class GlowPalette(@StringRes val label: Int) {
    AURORA(R.string.maple_dive_glow_aurora), OCEAN(R.string.maple_dive_glow_ocean),
    SUNSET(R.string.maple_dive_glow_sunset), LILAC(R.string.maple_dive_glow_lilac),
}

internal enum class GlowBrightness(val percent: Int) { DIM(40), SOFT(70), NORMAL(100) }

internal data class MapleDiveCaptionStyle(
    val ink: Ink = Ink.BLACK,
    val paper: Paper = Paper.WHITE,
    val outline: Outline = Outline.SOFT,
    val size: Size = Size.NORMAL,
) {
    enum class Ink(@StringRes val label: Int) {
        BLACK(R.string.maple_dive_black), NAVY(R.string.maple_dive_navy),
        PLUM(R.string.maple_dive_plum), WHITE(R.string.maple_dive_white),
    }

    enum class Paper(@StringRes val label: Int) {
        WHITE(R.string.maple_dive_white), CREAM(R.string.maple_dive_cream), MIST(R.string.maple_dive_mist),
        CHARCOAL(R.string.maple_dive_charcoal), TRANSPARENT(R.string.maple_dive_transparent),
    }

    enum class Outline(@StringRes val label: Int) {
        NONE(R.string.maple_dive_outline_none), FINE(R.string.maple_dive_outline_fine),
        SOFT(R.string.maple_dive_outline_soft), BOLD(R.string.maple_dive_outline_bold),
    }

    enum class Size(val percent: Int) { SMALL(85), NORMAL(100), LARGE(115), EXTRA_LARGE(130) }

    // 保留用户刚选的颜色，仅在同亮度组合时调整另一项。透明底不限制字色。
    fun withInk(next: Ink) = copy(
        ink = next,
        paper = when {
            paper == Paper.TRANSPARENT -> paper
            next == Ink.WHITE -> Paper.CHARCOAL
            paper == Paper.CHARCOAL -> Paper.WHITE
            else -> paper
        },
    )

    fun withPaper(next: Paper) = copy(
        paper = next,
        ink = when {
            next == Paper.TRANSPARENT -> ink
            next == Paper.CHARCOAL -> Ink.WHITE
            ink == Ink.WHITE -> Ink.BLACK
            else -> ink
        },
    )
}

/** 屏上输入、回答与页面观察偏好。 */
internal object MapleDiveSettingsStore {
    private const val FILE = "maple_dive"

    @Volatile
    private var preferences: SharedPreferences? = null
    private val state = MutableStateFlow(MapleDiveSettings())
    val settings: StateFlow<MapleDiveSettings> = state.asStateFlow()

    fun init(context: Context) {
        if (preferences != null) return
        synchronized(this) {
            if (preferences != null) return
            val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            val saved = prefs.all
            fun <T : Enum<T>> choice(key: String, values: List<T>, fallback: T) =
                values.firstOrNull { it.name == saved[key] } ?: fallback
            val defaults = MapleDiveCaptionStyle()
            val caption = MapleDiveCaptionStyle(
                ink = choice("caption_ink", MapleDiveCaptionStyle.Ink.entries, defaults.ink),
                outline = choice("caption_outline", MapleDiveCaptionStyle.Outline.entries, defaults.outline),
                size = choice("caption_size", MapleDiveCaptionStyle.Size.entries, defaults.size),
            ).withPaper(choice("caption_paper", MapleDiveCaptionStyle.Paper.entries, defaults.paper))
            state.value = MapleDiveSettings(
                topInput = prefs.getBoolean("top_input", true),
                showInput = prefs.getBoolean("show_input", true),
                artseekEnabled = prefs.getBoolean("artseek_enabled", false),
                reasoningEffort = ReasoningEffort.fromWireValue(saved["reasoning_effort"] as? String)
                    ?: ReasoningEffort.DEFAULT,
                caption = caption,
                edgeGlow = saved["edge_glow"] as? Boolean ?: true,
                glowPalette = choice("glow_palette", GlowPalette.entries, GlowPalette.AURORA),
                glowBrightness = choice("glow_brightness", GlowBrightness.entries, GlowBrightness.SOFT),
            )
            preferences = prefs
        }
    }

    fun current(context: Context): MapleDiveSettings {
        init(context)
        return state.value
    }

    fun update(context: Context, transform: (MapleDiveSettings) -> MapleDiveSettings) {
        init(context)
        synchronized(this) {
            val next = transform(state.value)
            val prefs = checkNotNull(preferences)
            prefs.edit()
                .putBoolean("top_input", next.topInput)
                .putBoolean("show_input", next.showInput)
                .putBoolean("artseek_enabled", next.artseekEnabled)
                .putString("reasoning_effort", next.reasoningEffort.wireValue)
                .putString("caption_ink", next.caption.ink.name)
                .putString("caption_paper", next.caption.paper.name)
                .putString("caption_outline", next.caption.outline.name)
                .putString("caption_size", next.caption.size.name)
                .putBoolean("edge_glow", next.edgeGlow)
                .putString("glow_palette", next.glowPalette.name)
                .putString("glow_brightness", next.glowBrightness.name)
                .apply()
            state.value = next
        }
    }
}
