// Adapted from compose-miuix-ui GlassShader / GlassUniforms, Copyright 2026 compose-miuix-ui contributors.
// SPDX-License-Identifier: Apache-2.0
package io.github.mangi.eta.ui.components.chat

import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import top.yukonga.miuix.kmp.blur.BackdropEffectScope
import top.yukonga.miuix.kmp.blur.BackdropPipeline
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.runtimeShaderEffect
import top.yukonga.miuix.kmp.material.EdgeStroke
import top.yukonga.miuix.kmp.material.GlassDefaults
import top.yukonga.miuix.kmp.material.GlassMaterial
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.material.GlassStyle
import top.yukonga.miuix.kmp.material.ShaderBrushCache
import top.yukonga.miuix.kmp.material.agsl.MaterialAgsl
import top.yukonga.miuix.kmp.material.drawGlassEdge
import top.yukonga.miuix.kmp.material.drawGlassMask
import top.yukonga.miuix.kmp.material.setSilhouetteUniforms
import kotlin.math.ceil

/** 仅用于聊天的 Luminosity + SrcOver 材质。取样源已模糊，折射和颜色在一次着色中完成。 */
internal class ChatGlassPipeline(
    override val shape: GlassShape,
    private val style: GlassStyle,
    private val body: Color,
    private val material: GlassMaterial,
    private val stroke: EdgeStroke,
) : BackdropPipeline {
    private val edgeCache = ShaderBrushCache()
    private val maskCache = ShaderBrushCache()

    override fun configureEffects(scope: BackdropEffectScope) = with(scope) {
        // 由 MIUIX 决定原有的取样网格和边距；不把重复的高斯滤镜提交给 GPU。
        blur(material.blurRadius.toPx())
        renderEffect = null
        val scale = downscaleFactor
        val pad = padding / scale
        val unit = density / GlassDefaults.SourceDensity / scale
        val light = material.first.color
        val tint = checkNotNull(material.second).color
        runtimeShaderEffect("MapleChatGlass", ChatGlassShader, "child") {
            setSilhouetteUniforms(this@ChatGlassPipeline.shape, scope.layoutDirection, scope.size, scope, scale)
            setFloatUniform("pad", pad)
            setFloatUniform("geometry", style.edge.width * unit, style.edge.thickness * unit, style.edge.reflectOffset * unit, style.edge.pow)
            setFloatUniform("optics", 1f / style.refract.ior, style.reflect.strength, style.reflect.lighten, style.inner.bottom)
            setFloatUniform("tone", light.red, light.alpha, style.blend.saturation, body.red)
            setFloatUniform("tint", tint.red, tint.green, tint.blue, tint.alpha)
        }
    }

    override fun drawFront(scope: DrawScope) = with(scope) {
        // 高光在边带之外为零，蒙版为一。排除完全位于圆角内部的矩形，保留原分辨率描边。
        val radius = maxOf(
            shape.topStart.toPx(size, this), shape.topEnd.toPx(size, this),
            shape.bottomStart.toPx(size, this), shape.bottomEnd.toPx(size, this),
        )
        val inset = ceil(maxOf(2f * radius, stroke.bevel.toPx(), style.edge.width * density / GlassDefaults.SourceDensity) + 1f)
        if (inset * 2f < size.minDimension) {
            clipRect(inset, inset, size.width - inset, size.height - inset, ClipOp.Difference) { drawRim() }
        } else {
            drawRim()
        }
    }

    private fun DrawScope.drawRim() {
        drawGlassEdge(shape, stroke, style, body, 1f, edgeCache)
        drawGlassMask(shape, maskCache)
    }
}

internal val ChatGlassShader = """
uniform shader child;
uniform float pad;
uniform float4 geometry;
uniform float4 optics;
uniform float4 tone;
uniform float4 tint;
${MaterialAgsl.SilhouetteSdf}
${MaterialAgsl.RimLighting}

float3 sampleGlass(float2 p) {
    float2 uv = clamp(p + pad, float2(0.5), in_size + (2.0 * pad - 0.5));
    float3 c = float3(child.eval(uv).rgb);
    float3 shifted = c + (tone.x - dot(c, float3(0.3, 0.59, 0.11)));
    float lo = min(min(shifted.r, shifted.g), shifted.b);
    float hi = max(max(shifted.r, shifted.g), shifted.b);
    if (lo < 0.0) shifted = tone.x + (shifted - tone.x) * (tone.x / (tone.x - lo));
    if (hi > 1.0) shifted = tone.x + (shifted - tone.x) * ((1.0 - tone.x) / (hi - tone.x));
    return mix(mix(c, shifted, tone.y), tint.rgb, tint.a);
}

float3 finishGlass(float3 c, float y) {
    float l = dot(c, float3(0.2125, 0.7153, 0.0721));
    float glow = smoothstep(0.0, 1.0, y / max(in_size.y, 1.0));
    return clamp(mix(float3(l), c, tone.z) * tone.w + glow * glow * optics.w, 0.0, 1.0);
}

float3 bend(float2 p, float d, float2 g, float edge) {
    float depth = clamp(-d / edge, 0.0, 1.0);
    float turn = edgeCurve(depth, geometry.w);
    float3 n = normalize(float3(g * edgeCurveSlope(depth, geometry.w), 1.0));
    float3 ray = float3(0.0, 0.0, -1.0);
    float2 offset = refract(ray, n, optics.x).xy * (2.0 * (geometry.y - edge * (1.0 - turn)));
    float3 c = sampleGlass(p + offset);
    float rim = 1.0 - edgeCurve(min(depth / kRimBandFraction, 1.0), 1.0);
    if (rim > 0.000001) {
        float3 reflected = sampleGlass(p + reflect(ray, n).xy * (geometry.z * (1.0 - turn)));
        c = mix(c, reflected, rim * optics.y);
        float strength = mix(0.3, 1.0, smoothstep(0.2, 1.0, distance(float3(1.0), c)));
        c += reflected * ((1.0 - turn) * optics.z * strength);
    }
    return finishGlass(c, p.y);
}

half4 main(float2 coord) {
    float2 p = coord - pad;
    float edge = max(geometry.x, 1.0);
    float2 inset = min(p, in_size - p);
    float reach = max(edge, 2.0 * pickRadius(p, in_size * 0.5));
    if (min(inset.x, inset.y) >= reach) return half4(half3(finishGlass(sampleGlass(p), p.y)), 1.0);
    float d = silhouetteSdf(p);
    if (-d >= edge) return half4(half3(finishGlass(sampleGlass(p), p.y)), 1.0);
    float2 g = sdfGradient(p);
    float3 c = bend(p, d, g, edge);
    if (length(g) > 0.5) {
        c = 0.5 * c + 0.25 * (bend(p - g * 0.375, d - 0.375, g, edge) + bend(p + g * 0.375, d + 0.375, g, edge));
    }
    return half4(half3(c), 1.0);
}
"""
