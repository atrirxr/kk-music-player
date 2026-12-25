/*
 * Adapted from meetube / MeeTube (https://github.com/yashoncode/meetube).
 * Copyright (C) 2026-present yashoncode.
 * Licensed under the GNU General Public License v3.0 (GPL-3.0).
 * See THIRD_PARTY_NOTICES.md and licenses/meetube-GPL-3.0.txt.
 *
 * Kotlin/Android port and modifications for kk player's liquid-glass navigation,
 * controls, idle folding, scroll hiding and snow background.
 */

package com.ran.kk_music_player.ui.glass

import android.graphics.Canvas
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import java.util.function.Consumer
import kotlin.math.ceil

/**
 * meetube LiquidRod 迁移（实心透明折射玻璃棒）：背景保持清晰直立，
 * 玻璃弯曲达到中部、边缘向内侧取样弯折并镜像压缩，叠加柔和内发光、细描边与五点色散。
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class LiquidRod(
    private val kind: Int,
    private val light: Boolean,
    private val dp: Float,
    var highlightBoost: Float = 0f
) {
    private val node = RenderNode(if (kind == BAR) "KK liquid bar" else "KK liquid tab")
    private val shader = RuntimeShader(AGSL)
    private var w = 0f
    private var h = 0f
    private var blur = 0f
    private var appliedBoost = Float.NaN
    private var x = 0f
    private var y = 0f

    fun draw(canvas: Canvas, box: RectF, blurPx: Float, behind: Consumer<Canvas>) {
        val bw = box.width()
        val bh = box.height()
        if (bw < 1f || bh < 1f) return
        val amount = minOf(bw, bh) * (if (kind == BAR) 1f else 1.45f)
        val margin = (ceil(amount - minOf(bw, bh)).toInt()) + 2
        if (bw != w || bh != h || blurPx != blur || highlightBoost != appliedBoost) {
            w = bw
            h = bh
            blur = blurPx
            appliedBoost = highlightBoost
            node.setPosition(
                0, 0,
                ceil(bw).toInt() + 2 * margin,
                ceil(bh).toInt() + 2 * margin
            )
            node.setRenderEffect(effect(bw, bh, amount, margin, blurPx))
        }
        x = box.left - margin
        y = box.top - margin
        val recording = node.beginRecording()
        try {
            recording.translate(-x, -y)
            behind.accept(recording)
        } finally {
            node.endRecording()
        }
        redraw(canvas)
    }

    fun redraw(canvas: Canvas) {
        if (!node.hasDisplayList()) return
        val saved = canvas.save()
        canvas.translate(x, y)
        canvas.drawRenderNode(node)
        canvas.restoreToCount(saved)
    }

    fun setAlpha(alpha: Float) {
        node.setAlpha(alpha)
    }

    private fun effect(bw: Float, bh: Float, amount: Float, margin: Int, blurPx: Float): RenderEffect {
        val bar = kind == BAR
        val strength = if (light) 0.35f else 1f
        shader.setFloatUniform("origin", margin.toFloat(), margin.toFloat())
        shader.setFloatUniform("size", bw, bh)
        shader.setFloatUniform("amount", amount)
        shader.setFloatUniform("dispersion", if (bar) 0.12f else 0.3f)
        // 高透液体玻璃：仅保留靠近边缘的微弱光泽与细高光边；highlightBoost 只增强边缘折射高光，不加自发光内光晕
        val boost = if (bar) highlightBoost.coerceIn(0f, 2f) else 0f
        shader.setFloatUniform(
            "light",
            (if (bar) 0.12f else 0.08f) * strength,
            (if (bar) 0.06f else 0.04f) * strength,
            12f * dp,
            (if (bar) 0.28f else 0.18f) * (if (light) 0.6f else 1f) + 0.22f * boost
        )
        shader.setFloatUniform("dp", dp)
        shader.setFloatUniform("ink", if (light) 0f else 1f)
        val lens = RenderEffect.createRuntimeShaderEffect(shader, "content")
        return if (blurPx <= 0f) lens
        else RenderEffect.createChainEffect(lens, RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP))
    }

    companion object {
        const val BAR = 0
        const val TAB = 1

        private const val AGSL =
            "uniform shader content;\n" +
                "uniform float2 origin;\n" +
                "uniform float2 size;\n" +
                "uniform float amount;\n" +
                "uniform float dispersion;\n" +
                "uniform float4 light;\n" +
                "uniform float dp;\n" +
                "uniform float ink;\n" +
                "half4 main(float2 coord) {\n" +
                "    float2 halfSize = size * 0.5;\n" +
                "    float2 p = coord - origin - halfSize;\n" +
                "    float radius = min(halfSize.x, halfSize.y);\n" +
                "    float2 corner = max(abs(p) - (halfSize - float2(radius)), 0.0);\n" +
                "    float reach = length(corner);\n" +
                "    float sd = reach - radius;\n" +
                "    float cover = clamp(0.5 - sd, 0.0, 1.0);\n" +
                "    if (cover <= 0.0) return half4(0.0);\n" +
                "    float2 normal = sign(p) * corner / max(reach, 0.001);\n" +
                "    float u = clamp(1.0 + min(sd, 0.0) / radius, 0.0, 1.0);\n" +
                "    float2 bend = -amount * (1.0 - sqrt(1.0 - u * u)) * normal;\n" +
                "    float2 at = coord + bend;\n" +
                "    float2 split = bend * dispersion * (p.x * p.y) / (halfSize.x * halfSize.y);\n" +
                "    half3 c1 = content.eval(at + split).rgb;\n" +
                "    half3 c2 = content.eval(at + split * 0.5).rgb;\n" +
                "    half3 c3 = content.eval(at).rgb;\n" +
                "    half3 c4 = content.eval(at - split * 0.5).rgb;\n" +
                "    half3 c5 = content.eval(at - split).rgb;\n" +
                "    half3 color = half3((c1.r + c2.r) * 0.5, (c2.g + c3.g + c4.g) / 3.0, (c4.b + c5.b) * 0.5);\n" +
                "    float fall = clamp(1.0 + sd / light.z, 0.0, 1.0);\n" +
                "    float glow = mix(light.x, light.y, clamp((coord.y - origin.y) / size.y, 0.0, 1.0)) * fall * fall;\n" +
                "    float rim = light.w * clamp(1.0 - abs(sd + 0.75 * dp) / dp, 0.0, 1.0);\n" +
                "    color = mix(color, half3(ink), half(clamp(glow + rim, 0.0, 1.0)));\n" +
                "    return half4(color, 1.0) * cover;\n" +
                "}\n"
    }
}
