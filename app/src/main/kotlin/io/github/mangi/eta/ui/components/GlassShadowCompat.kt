// Shadow parameter mapping adapted from compose-miuix-ui Glass.kt.
// Copyright 2026 compose-miuix-ui contributors. SPDX-License-Identifier: Apache-2.0
package io.github.mangi.eta.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Dp
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassTopAppBarDefaults
import top.yukonga.miuix.kmp.material.GlassDefaults
import top.yukonga.miuix.kmp.material.GlassShadow
import top.yukonga.miuix.kmp.material.GlassShadows
import top.yukonga.miuix.kmp.material.GlassShape

/** Floating controls only; header buttons retain MIUIX's inherited shape and shadow animation. */
@Composable
internal fun FloatingGlassIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    backdrop: Backdrop? = null,
    size: Dp = GlassTopAppBarDefaults.ButtonSize,
    content: @Composable () -> Unit,
) {
    val shape = remember(size) { GlassShape(size / 2) }
    GlassIconButton(
        onClick = onClick,
        modifier = modifier.mapleGlassDropShadow(shape),
        backdrop = backdrop,
        size = size,
        shape = shape,
        shadow = null,
        content = content,
    )
}

/**
 * MIUIX's draw-based shadow parameters, avoiding the separate RuntimeShader shadow layer.
 * The glass body remains unchanged; the blur kernel differs from AGSL's dispersion curve.
 */
internal fun Modifier.mapleGlassDropShadow(
    shape: GlassShape,
    shadow: GlassShadow? = GlassShadows.Regular,
    alpha: () -> Float = { 1f },
): Modifier = if (shadow == null) this else dropShadow(shape) {
    val sourceScale = density / GlassDefaults.SourceDensity
    radius = (shadow.radius * sourceScale).coerceAtLeast(1f)
    offset = Offset(shadow.offsetX * sourceScale, shadow.offsetY * sourceScale)
    color = shadow.color
    this.alpha = alpha().coerceIn(0f, 1f)
}
