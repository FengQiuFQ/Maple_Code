package io.github.mangi.eta.agent.widget

/** Shared with the model's work guidance; the classes are implemented by the sandbox, not a CDN. */
internal object InlineWidgetDesign {
    val guidance = """
Widget design defaults, not a template: use any HTML/SVG/Canvas/JS composition suited to the task; follow explicit user styling.
Prefer MIUIX: theme colors on every surface and label, flat rounded controls, clear hierarchy, compact spacing. SVG labels inherit currentColor; use explicit strokes for geometry. Check contrast in both themes.
Canvas: resolve theme variables via getComputedStyle before setting fillStyle/strokeStyle.
Optional host classes: .widget (12px gaps), .widget-header/.widget-title, .plot, .controls, .control-head (label/value), .seg (equal buttons), .stats>.stat with .label/.value. Reuse or override selectively.
Adapt to the actual card width, including 320px phones; natural height, readable labels, full results with units, no redundant chrome or empty space. Prefer label/value above a full-width slider. Larger scenes and other layouts are welcome when useful. Use real formulas, responsive drawing and working interactions; pause animations.
    """.trimIndent()
}
