/*
 * Adapted from Folia (https://github.com/chthollyphile/folia-major),
 * src/components/visualizer/lumiere/light/lightFieldShader.ts (TypeScript / GLSL).
 * Copyright (c) 2026 chthollyphile and Folia contributors.
 * Licensed under the GNU Affero General Public License v3.0 (AGPL-3.0).
 * See THIRD_PARTY_NOTICES.md and licenses/Folia-AGPL-3.0.txt.
 *
 * Ported to AGSL (Android 13+) for kk player, with a low-resolution CPU fallback for older systems.
 * 光场：多束体积光 × 烟雾密度（丁达尔）、烟雾底色、光源眩光、焦散与干涉条纹。
 * 光束公式与 LumiereLight.beamMask 一字不差（改一边要改另一边）。
 */

package com.ran.kk_music_player.ui.lumiere

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** 一帧光场：解析好的光束、光位、时间与各种倍率。 */
data class LightFieldFrame(
    val beams: List<ResolvedBeam>,
    val rig: LightRig,
    val time: Double,
    /** 烟雾的整体浓度倍率。 */
    val fogScale: Double,
    /** 光色（0..1），给烟雾底色与眩光。 */
    val color: Rgb,
    /** 眩光的整体倍率（进退场）。 */
    val glareScale: Double,
    /** 烟雾倍频数（画质）。 */
    val octaves: Int,
    /** 文字区（画面比例的中心与宽高），干涉条纹在这里压暗。 */
    val textRegion: Region?
)

/**
 * 光场绘制。API 33+ 用 AGSL 逐像素算；更低版本把同样的公式算在一张低分辨率位图上再放大（省掉逐帧全屏运算）。
 */
internal class LumiereLightField {
    private var shader: Any? = null
    private var shaderFailed = false
    // 光场是纯发光叠加层：SCREEN 混合让黑色/零光强像素完全透出下层共享封面背景，
    // 不像 SRC_OVER 那样把半透明烟雾当成一层灰色独立底盖在封面上。
    private val shaderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
    }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
    }
    private var bitmap: Bitmap? = null
    private var pixels = IntArray(0)
    private var lowWidth = 0
    private var lowHeight = 0

    /**
     * @param stageWidth 歌词坐标系宽度（光束公式的归一化基准）。
     * @param stageHeight 歌词坐标系高度（光束公式里 1 单位 = stageHeight 像素）。
     * @param dest 绘制范围（与画布当前局部坐标一致，可超出歌词坐标系，让光场铺满全屏无裁剪缝）。
     */
    fun draw(canvas: Canvas, stageWidth: Float, stageHeight: Float, dest: android.graphics.RectF, frame: LightFieldFrame) {
        if (stageWidth <= 0f || stageHeight <= 0f || dest.width() <= 0f || dest.height() <= 0f) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !shaderFailed) {
            if (shader == null) {
                shader = try {
                    Api33.create()
                } catch (error: Throwable) {
                    shaderFailed = true
                    null
                }
            }
            val runtime = shader
            if (runtime != null) {
                try {
                    Api33.draw(canvas, runtime as RuntimeShader, stageWidth, stageHeight, dest, frame, shaderPaint)
                    return
                } catch (error: Throwable) {
                    shaderFailed = true
                    shader = null
                }
            }
        }
        drawFallback(canvas, stageWidth, stageHeight, dest, frame)
    }

    fun release() {
        shader = null
        bitmap?.recycle()
        bitmap = null
        pixels = IntArray(0)
        lowWidth = 0
        lowHeight = 0
    }

    // -----------------------------------------------------------------------------------------
    // 低分辨率 CPU 回落（API 33 以下）：同样的公式，算在约 6000 像素的位图上再双线性放大。

    private fun drawFallback(canvas: Canvas, stageWidth: Float, stageHeight: Float, dest: android.graphics.RectF, frame: LightFieldFrame) {
        val target = 6000.0
        val scale = kotlin.math.sqrt(target / (dest.width().toDouble() * dest.height().toDouble()))
        val w = max(16, (dest.width() * scale).toInt())
        val h = max(16, (dest.height() * scale).toInt())
        if (w != lowWidth || h != lowHeight || bitmap == null) {
            bitmap?.recycle()
            bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            pixels = IntArray(w * h)
            lowWidth = w
            lowHeight = h
        }
        val target32 = bitmap ?: return
        val aspect = stageWidth.toDouble() / stageHeight.toDouble()
        val beams = frame.beams
        val rig = frame.rig
        val fog = rig.fog
        val time = frame.time
        val glare = rig.glare
        val caustic = rig.caustic
        val wave = rig.wave
        val region = frame.textRegion
        val out = pixels
        var index = 0
        val destLeft = dest.left.toDouble()
        val destTop = dest.top.toDouble()
        val destW = dest.width().toDouble()
        val destH = dest.height().toDouble()
        val unitH = stageHeight.toDouble()
        for (py in 0 until h) {
            val ly = destTop + (py + 0.5) / h.toDouble() * destH
            val y = ly / unitH
            for (px in 0 until w) {
                val lx = destLeft + (px + 0.5) / w.toDouble() * destW
                val x = lx / unitH
                val density = fallbackFog(x, y, time, fog)
                val tyndall = fog.tyndallBase + (1.0 - fog.tyndallBase) * density * fog.density * frame.fogScale
                val causticValue = if (caustic != null) fallbackCaustic(x, y, time * caustic.speed + 23.0, caustic.scale) else 0.0
                val causticLift = if (caustic != null) 1.0 + (0.25 + 1.5 * causticValue - 1.0) * caustic.inBeam else 1.0
                var lr = 0.0
                var lg = 0.0
                var lb = 0.0
                for (beam in beams) {
                    val mask = LumiereLight.beamMask(beam, x, y)
                    if (mask <= 0.0) continue
                    val color = if (beam.spectrum > 0.0) {
                        val hue = LumiereLight.clamp01(0.5 + 0.5 * LumiereLight.beamSide(beam, x, y)) * 0.8
                        val spectrum = spectrumColor(hue)
                        val peak = beam.color.peak
                        Rgb(
                            beam.color.r + (spectrum.r * peak - beam.color.r) * beam.spectrum,
                            beam.color.g + (spectrum.g * peak - beam.color.g) * beam.spectrum,
                            beam.color.b + (spectrum.b * peak - beam.color.b) * beam.spectrum
                        )
                    } else beam.color
                    lr += color.r * mask
                    lg += color.g * mask
                    lb += color.b * mask
                }
                val lift = tyndall * causticLift
                lr *= lift
                lg *= lift
                lb *= lift
                if (caustic != null && caustic.floor != null && caustic.floor.strength > 0.0) {
                    val floor = caustic.floor
                    val ex = (x - floor.cx * aspect) / max(floor.rx * aspect, 1e-3)
                    val ey = (y - floor.cy) / max(floor.ry, 1e-3)
                    val mask = LumiereLight.smoothstep(1.0, 0.6, kotlin.math.sqrt(ex * ex + ey * ey))
                    val k = causticValue * floor.strength * frame.glareScale * mask
                    lr += frame.color.r * k
                    lg += frame.color.g * k
                    lb += frame.color.b * k
                }
                if (wave != null) {
                    val k = fallbackWave(x, y, time, wave, aspect, region) * wave.strength * frame.glareScale
                    lr += frame.color.r * k
                    lg += frame.color.g * k
                    lb += frame.color.b * k
                }
                val ambient = density * fog.ambient * frame.fogScale
                lr += frame.color.r * ambient
                lg += frame.color.g * ambient
                lb += frame.color.b * ambient
                if (glare != null && glare.intensity * frame.glareScale > 0.0) {
                    val gx = x - glare.x * aspect
                    val gy = y - glare.y
                    val r = max(glare.radius, 1e-3)
                    val dist = kotlin.math.sqrt(gx * gx + gy * gy)
                    val glow = exp(-dist / r) * 0.55 + exp(-(dist * dist) / (r * r * 0.03))
                    val streak = exp(-abs(gy) / (r * 0.035)) * exp(-abs(gx) / (r * 7.0)) * glare.streak
                    val k = (glow + streak) * glare.intensity * frame.glareScale
                    lr += frame.color.r * k
                    lg += frame.color.g * k
                    lb += frame.color.b * k
                }
                // 保持色相的压缩：按最大通道压到 0..1，只在极亮处微微发白。
                val peak = max(lr, max(lg, lb))
                val mapped = 1.0 - exp(-peak)
                var cr = if (peak > 1e-5) lr / peak * mapped else 0.0
                var cg = if (peak > 1e-5) lg / peak * mapped else 0.0
                var cb = if (peak > 1e-5) lb / peak * mapped else 0.0
                val white = 0.3 * mapped * mapped * mapped
                cr += (mapped - cr) * white
                cg += (mapped - cg) * white
                cb += (mapped - cb) * white
                val dither = (LumiereLight.hash12(px.toDouble(), py.toDouble()) - 0.5) / 255.0
                fun channel(v: Double) = (LumiereLight.clamp01(v + dither) * 255.0 + 0.5).toInt()
                out[index++] = 0xff000000.toInt() or (channel(cr) shl 16) or (channel(cg) shl 8) or channel(cb)
            }
        }
        target32.setPixels(out, 0, w, 0, 0, w, h)
        canvas.drawBitmap(
            target32,
            android.graphics.Rect(0, 0, w, h),
            dest,
            bitmapPaint
        )
    }

    private fun fallbackFog(x: Double, y: Double, time: Double, fog: FogSpec): Double {
        val qx = (x - fog.driftX * time) * fog.scale
        val qy = (y - fog.driftY * time) * fog.scale
        return LumiereLight.smoothstep(0.28, 0.82, fbm3(qx, qy))
    }

    private fun fbm3(x: Double, y: Double): Double {
        var px = x
        var py = y
        var sum = 0.0
        var amp = 0.5
        var norm = 0.0
        repeat(3) {
            sum += amp * LumiereLight.valueNoise2(px, py)
            norm += amp
            val nx = (0.8 * px + 0.6 * py) * 2.03 + 17.1
            val ny = (-0.6 * px + 0.8 * py) * 2.03 + 9.2
            px = nx
            py = ny
            amp *= 0.5
        }
        return sum / max(norm, 1e-4)
    }

    private fun fallbackCaustic(x: Double, y: Double, t: Double, scale: Double): Double {
        val qx = x * scale * 6.2831853 - 250.0
        val qy = y * scale * 6.2831853 - 250.0
        var ix = qx
        var iy = qy
        var c = 1.0
        val inten = 0.005
        for (n in 0 until 4) {
            val tt = t * (1.0 - (3.5 / (n + 1)))
            val nx = qx + cos(tt - ix) + sin(tt + iy)
            val ny = qy + sin(tt - iy) + cos(tt + ix)
            val dx = qx / (sin(nx + tt) / inten)
            val dy = qy / (cos(ny + tt) / inten)
            c += 1.0 / kotlin.math.sqrt(dx * dx + dy * dy)
            ix = nx
            iy = ny
        }
        c /= 4.0
        c = 1.17 - Math.pow(c, 1.4)
        return LumiereLight.clamp01(Math.pow(abs(c), 8.0)) * 3.0
    }

    private fun fallbackWave(
        x: Double,
        y: Double,
        time: Double,
        wave: WaveSpec,
        aspect: Double,
        region: Region?
    ): Double {
        val dx = x - wave.cx * aspect
        val dy = y - wave.cy
        val radius = max(wave.radius, 1e-3)
        val r = kotlin.math.sqrt(dx * dx + dy * dy) / radius
        var mask = LumiereLight.smoothstep(1.0, 0.55, r)
        val f = wave.frequency
        val phase = time * wave.speed
        val v: Double = when (wave.mode) {
            WaveMode.RINGS -> 0.5 + 0.5 * cos(r * r * f * 6.0 - phase)
            WaveMode.SLITS -> {
                val sx = dx / radius
                val sy = dy / radius
                val xc = sx * (1.0 + 0.35 * sy * sy)
                val c = cos(xc * f * 3.0 - phase * 0.3)
                mask = LumiereLight.smoothstep(1.0, 0.25, kotlin.math.sqrt((sx * 0.85) * (sx * 0.85) + (sy * 1.5) * (sy * 1.5)))
                c * c * exp(-xc * xc * 2.5)
            }
            WaveMode.SOURCES -> {
                val half = wave.separation * 0.5
                val d1 = kotlin.math.sqrt((dx + half) * (dx + half) + dy * dy)
                val d2 = kotlin.math.sqrt((dx - half) * (dx - half) + dy * dy)
                (0.5 + 0.5 * cos((d1 - d2) * f * 20.0)) * (0.5 + 0.5 * cos((d1 + d2) * f * 6.0 - phase))
            }
            WaveMode.AIRY -> {
                val sx = r * f * 4.0 + 1e-3
                val sc = sin(sx) / sx
                min(sc * sc * 4.0, 1.5)
            }
        }
        val shield = if (region != null) {
            val qx = (x - region.cx * aspect) / max(region.w * aspect / 2.0, 1e-3)
            val qy = (y - region.cy) / max(region.h / 2.0, 1e-3)
            1.0 - wave.shield * LumiereLight.smoothstep(1.0, 0.35, kotlin.math.sqrt(qx * qx + qy * qy))
        } else 1.0
        return v * mask * shield
    }

    /** 色散：色相 → 光谱色（红在一侧、紫在另一侧）。 */
    private fun spectrumColor(hue: Double): Rgb {
        val h = LumiereLight.clamp01(hue)
        fun channel(offset: Double): Double {
            val f = h + offset
            val k = LumiereLight.clamp01(abs((f - kotlin.math.floor(f)) * 6.0 - 3.0) - 1.0)
            return 1.0 + (k - 1.0) * 0.85
        }
        return Rgb(channel(0.0), channel(2.0 / 3.0), channel(1.0 / 3.0))
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private object Api33 {
        fun create(): RuntimeShader = RuntimeShader(AGSL)

        fun draw(
            canvas: Canvas,
            shader: RuntimeShader,
            stageWidth: Float,
            stageHeight: Float,
            dest: android.graphics.RectF,
            frame: LightFieldFrame,
            paint: Paint
        ) {
            val aspect = stageWidth / stageHeight
            shader.setFloatUniform("uSize", stageWidth, stageHeight)
            shader.setFloatUniform("uTime", frame.time.toFloat())
            val beams = frame.beams
            for (i in 0 until LumiereLight.MAX_BEAMS) {
                val beam = beams.getOrNull(i)
                val a = beam?.let { arrayOf(it.ox, it.oy, it.dx, it.dy) } ?: ZERO4
                val b = beam?.let { arrayOf(it.halfWidth, it.tanSpread, it.softness, it.length) } ?: ZERO4
                val c = beam?.let { arrayOf(it.intensity, it.streaks, it.streakFreq, it.streakPhase) } ?: ZERO4
                val d = beam?.let { arrayOf(it.color.r, it.color.g, it.color.b, it.core) } ?: ZERO4
                val e = beam?.let { arrayOf(it.goboPattern.toDouble(), it.goboFreq, it.goboDuty, it.goboPhase) } ?: ZERO4
                val f = beam?.let { arrayOf(it.spectrum, it.reach, 0.0, 0.0) } ?: ZERO4
                shader.setFloatUniform("uBeamA$i", a[0].toFloat(), a[1].toFloat(), a[2].toFloat(), a[3].toFloat())
                shader.setFloatUniform("uBeamB$i", b[0].toFloat(), b[1].toFloat(), b[2].toFloat(), b[3].toFloat())
                shader.setFloatUniform("uBeamC$i", c[0].toFloat(), c[1].toFloat(), c[2].toFloat(), c[3].toFloat())
                shader.setFloatUniform("uBeamD$i", d[0].toFloat(), d[1].toFloat(), d[2].toFloat(), d[3].toFloat())
                shader.setFloatUniform("uBeamE$i", e[0].toFloat(), e[1].toFloat(), e[2].toFloat(), e[3].toFloat())
                shader.setFloatUniform("uBeamF$i", f[0].toFloat(), f[1].toFloat(), f[2].toFloat(), f[3].toFloat())
            }
            val fog = frame.rig.fog
            shader.setFloatUniform(
                "uFogA",
                (fog.density * frame.fogScale).toFloat(), fog.tyndallBase.toFloat(),
                fog.scale.toFloat(), fog.warp.toFloat()
            )
            shader.setFloatUniform(
                "uFogB",
                fog.driftX.toFloat(), fog.driftY.toFloat(),
                (fog.ambient * frame.fogScale).toFloat(), frame.octaves.toFloat()
            )
            shader.setFloatUniform("uFogColor", frame.color.r.toFloat(), frame.color.g.toFloat(), frame.color.b.toFloat())
            val glare = frame.rig.glare
            shader.setFloatUniform(
                "uGlare",
                ((glare?.x ?: 0.0) * aspect).toFloat(), (glare?.y ?: 0.0).toFloat(),
                (glare?.radius ?: 0.0).toFloat(),
                ((glare?.intensity ?: 0.0) * frame.glareScale).toFloat()
            )
            shader.setFloatUniform("uGlareB", (glare?.streak ?: 0.0).toFloat(), 0f, 0f, 0f)
            shader.setFloatUniform("uGlareColor", frame.color.r.toFloat(), frame.color.g.toFloat(), frame.color.b.toFloat())
            val caustic = frame.rig.caustic
            shader.setFloatUniform(
                "uCaustic",
                (caustic?.scale ?: 0.0).toFloat(), (caustic?.speed ?: 0.0).toFloat(),
                (caustic?.inBeam ?: 0.0).toFloat(), if (caustic != null) 1f else 0f
            )
            shader.setFloatUniform(
                "uCausticFloor",
                ((caustic?.floor?.cx ?: 0.0) * aspect).toFloat(), (caustic?.floor?.cy ?: 0.0).toFloat(),
                ((caustic?.floor?.rx ?: 0.0) * aspect).toFloat(), (caustic?.floor?.ry ?: 0.0).toFloat()
            )
            shader.setFloatUniform("uCausticB", ((caustic?.floor?.strength ?: 0.0) * frame.glareScale).toFloat(), 0f, 0f, 0f)
            val wave = frame.rig.wave
            shader.setFloatUniform(
                "uWave",
                (wave?.mode?.id ?: 0).toFloat(), (wave?.frequency ?: 0.0).toFloat(),
                (wave?.speed ?: 0.0).toFloat(), ((wave?.strength ?: 0.0) * frame.glareScale).toFloat()
            )
            shader.setFloatUniform(
                "uWaveB",
                ((wave?.cx ?: 0.0) * aspect).toFloat(), (wave?.cy ?: 0.0).toFloat(),
                (wave?.radius ?: 0.0).toFloat(), (wave?.separation ?: 0.0).toFloat()
            )
            val region = frame.textRegion
            shader.setFloatUniform(
                "uShield",
                ((region?.cx ?: 0.0) * aspect).toFloat(), (region?.cy ?: 0.0).toFloat(),
                (if (region != null) region.w * aspect / 2.0 else 1.0).toFloat(),
                ((region?.h ?: 2.0) / 2.0).toFloat()
            )
            shader.setFloatUniform("uShieldB", if (region != null && wave != null) (wave.shield).toFloat() else 0f, 0f, 0f, 0f)
            paint.shader = shader
            canvas.drawRect(dest, paint)
            paint.shader = null
        }

        private val ZERO4 = arrayOf(0.0, 0.0, 0.0, 0.0)
    }
}

/**
 * 光场着色器（AGSL）。与 lightFieldShader.ts 的片元着色器逐式对应；光束按分量传进来（最多 6 束）。
 */
private val AGSL = """
uniform float2 uSize;
uniform float uTime;
uniform float4 uBeamA0; uniform float4 uBeamB0; uniform float4 uBeamC0; uniform float4 uBeamD0; uniform float4 uBeamE0; uniform float4 uBeamF0;
uniform float4 uBeamA1; uniform float4 uBeamB1; uniform float4 uBeamC1; uniform float4 uBeamD1; uniform float4 uBeamE1; uniform float4 uBeamF1;
uniform float4 uBeamA2; uniform float4 uBeamB2; uniform float4 uBeamC2; uniform float4 uBeamD2; uniform float4 uBeamE2; uniform float4 uBeamF2;
uniform float4 uBeamA3; uniform float4 uBeamB3; uniform float4 uBeamC3; uniform float4 uBeamD3; uniform float4 uBeamE3; uniform float4 uBeamF3;
uniform float4 uBeamA4; uniform float4 uBeamB4; uniform float4 uBeamC4; uniform float4 uBeamD4; uniform float4 uBeamE4; uniform float4 uBeamF4;
uniform float4 uBeamA5; uniform float4 uBeamB5; uniform float4 uBeamC5; uniform float4 uBeamD5; uniform float4 uBeamE5; uniform float4 uBeamF5;
uniform float4 uFogA;            // density, tyndallBase, scale, warp
uniform float4 uFogB;            // driftX, driftY, ambient, octaves
uniform float3 uFogColor;
uniform float4 uGlare;           // x, y, radius, intensity
uniform float4 uGlareB;          // streak
uniform float3 uGlareColor;
uniform float4 uCaustic;         // scale, speed, inBeam, enabled
uniform float4 uCausticFloor;    // cx, cy, rx, ry
uniform float4 uCausticB;        // floor strength
uniform float4 uWave;            // mode, frequency, speed, strength
uniform float4 uWaveB;           // cx, cy, radius, separation
uniform float4 uShield;          // text region cx, cy, rx, ry
uniform float4 uShieldB;         // x: stripe dimming inside the text region

float hash11(float x) {
    float p = fract(x * 0.1031);
    p *= p + 33.33;
    p *= p + p;
    return fract(p);
}

float hash12(float2 p) {
    float3 p3 = fract(float3(p.x, p.y, p.x) * 0.1031);
    p3 += float3(dot(p3, float3(p3.y, p3.z, p3.x) + 33.33));
    return fract((p3.x + p3.y) * p3.z);
}

float valueNoise1(float x) {
    float i = floor(x);
    float f = x - i;
    float u = f * f * (3.0 - 2.0 * f);
    return mix(hash11(i), hash11(i + 1.0), u);
}

float valueNoise2(float2 p) {
    float2 i = floor(p);
    float2 f = p - i;
    float2 u = f * f * (3.0 - 2.0 * f);
    float a = hash12(i);
    float b = hash12(i + float2(1.0, 0.0));
    float c = hash12(i + float2(0.0, 1.0));
    float d = hash12(i + float2(1.0, 1.0));
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

float fbm(float2 p, float octaves) {
    float sum = 0.0;
    float amp = 0.5;
    float norm = 0.0;
    float2 q = p;
    for (int i = 0; i < 6; i++) {
        if (float(i) >= octaves) break;
        sum += amp * valueNoise2(q);
        norm += amp;
        q = float2(0.8 * q.x + 0.6 * q.y, -0.6 * q.x + 0.8 * q.y) * 2.03 + float2(17.1, 9.2);
        amp *= 0.5;
    }
    return sum / max(norm, 0.0001);
}

float fog(float2 p, float t) {
    float2 drift = uFogB.xy * t;
    float2 q = (p - drift) * uFogA.z;
    float octaves = uFogB.w;
    float2 w = float2(
        fbm(q + float2(0.0, t * 0.07), 3.0),
        fbm(q + float2(5.2, 1.3) - float2(t * 0.05, 0.0), 3.0)
    );
    float n = fbm(q + uFogA.w * (w - 0.5) * 2.0, octaves);
    return smoothstep(0.28, 0.82, n);
}

float band(float x, float duty) {
    float f = fract(x);
    return min(1.0, 1.0 - smoothstep(duty - 0.06, duty + 0.06, f) + smoothstep(0.94, 1.0, f));
}

float goboPattern(float4 E, float u, float v) {
    float pattern = E.x;
    if (pattern < 1.5) return band(u * E.y * 0.5 + E.w, E.z);
    if (pattern < 2.5) return smoothstep(E.z * 0.5, E.z * 0.5 + 0.08, abs(u));
    if (pattern < 3.5) return band(u * E.y * 0.5 + v * E.y * 0.8 + E.w, E.z) * band(u * E.y * 0.5 - v * E.y * 0.8 - E.w, E.z);
    return smoothstep(E.z - 0.12, E.z + 0.12, valueNoise2(float2(u * E.y, v * E.y * 0.6 + E.w)));
}

float goboMask(float4 E, float u, float v) {
    if (E.x < 0.5) return 1.0;
    return 0.12 + 0.88 * goboPattern(E, u, v);
}

float2 beamMask(float4 A, float4 B, float4 C, float coreAmount, float4 E, float reach, float2 p) {
    float2 d = p - A.xy;
    float along = dot(d, A.zw);
    if (along <= 0.0) return float2(0.0, 0.0);
    float signedPerp = d.x * -A.w + d.y * A.z;
    float half_ = abs(B.x + along * B.y) + 0.0001;
    float s = abs(signedPerp) / half_;
    float edge = smoothstep(1.0, 1.0 - max(B.z, 0.02), s);
    if (edge <= 0.0) return float2(0.0, 0.0);
    float signedS = s * sign(signedPerp);
    float streak = 1.0 - C.y + C.y * valueNoise1(signedS * C.z + C.w);
    float core = 1.0 - coreAmount + coreAmount * (1.0 - s * s);
    float falloff = exp(-along / max(B.w, 0.001));
    float reachMask = reach > 0.0 ? 1.0 - smoothstep(reach - max(0.04, half_ * 2.5), reach, along) : 1.0;
    float start = smoothstep(0.0, abs(B.x) * 2.0 + 0.01, along);
    return float2(edge * streak * core * falloff * goboMask(E, signedS, along) * reachMask * start * C.x, signedS);
}

float3 spectrumColor(float u) {
    float h = clamp(0.5 + 0.5 * u, 0.0, 1.0) * 0.8;
    float3 k = clamp(abs(fract(float3(h, h, h) + float3(0.0, 0.6666667, 0.3333333)) * 6.0 - 3.0) - 1.0, float3(0.0, 0.0, 0.0), float3(1.0, 1.0, 1.0));
    return mix(float3(1.0, 1.0, 1.0), k, 0.85);
}

float3 beamColor(float4 A, float4 B, float4 C, float4 D, float4 E, float4 F, float2 p) {
    float2 m = beamMask(A, B, C, D.w, E, F.y, p);
    float3 color = D.xyz;
    if (F.x > 0.0) {
        float peak = max(max(color.x, color.y), color.z);
        color = mix(color, spectrumColor(m.y) * peak, F.x);
    }
    return color * m.x;
}

float causticField(float2 p, float t) {
    float2 q = p * uCaustic.x * 6.2831853 - 250.0;
    float2 i = q;
    float c = 1.0;
    float inten = 0.005;
    for (int n = 0; n < 4; n++) {
        float tt = t * (1.0 - (3.5 / float(n + 1)));
        i = q + float2(cos(tt - i.x) + sin(tt + i.y), sin(tt - i.y) + cos(tt + i.x));
        c += 1.0 / max(length(float2(q.x / (sin(i.x + tt) / inten), q.y / (cos(i.y + tt) / inten))), 0.0001);
    }
    c /= 4.0;
    c = 1.17 - pow(max(c, 0.0), 1.4);
    return clamp(pow(abs(c), 8.0), 0.0, 3.0);
}

float wavePattern(float2 p, float t) {
    float2 d = p - uWaveB.xy;
    float radius = max(uWaveB.z, 0.001);
    float r = length(d) / radius;
    float mask = smoothstep(1.0, 0.55, r);
    float mode = uWave.x;
    float f = uWave.y;
    float phase = t * uWave.z;
    float v = 0.0;
    if (mode < 1.5) {
        v = 0.5 + 0.5 * cos(r * r * f * 6.0 - phase);
    } else if (mode < 2.5) {
        float x = d.x / radius;
        float y = d.y / radius;
        float xc = x * (1.0 + 0.35 * y * y);
        float c = cos(xc * f * 3.0 - phase * 0.3);
        v = c * c * exp(-xc * xc * 2.5);
        mask = smoothstep(1.0, 0.25, length(float2(x * 0.85, y * 1.5)));
    } else if (mode < 3.5) {
        float2 s1 = float2(-uWaveB.w * 0.5, 0.0);
        float d1 = length(d - s1);
        float d2 = length(d + s1);
        v = (0.5 + 0.5 * cos((d1 - d2) * f * 20.0)) * (0.5 + 0.5 * cos((d1 + d2) * f * 6.0 - phase));
    } else {
        float x = r * f * 4.0 + 0.001;
        float sc = sin(x) / x;
        v = min(sc * sc * 4.0, 1.5);
    }
    float2 q = (p - uShield.xy) / max(uShield.zw, float2(0.001, 0.001));
    float shield = 1.0 - uShieldB.x * smoothstep(1.0, 0.35, length(q));
    return v * mask * shield * uWave.w;
}

half4 main(float2 fragCoord) {
    float H = max(uSize.y, 1.0);
    float t = uTime;
    float2 p = fragCoord / H;

    float density = fog(p, t);
    float tyndall = uFogA.y + (1.0 - uFogA.y) * density * uFogA.x;

    float caustic = uCaustic.w > 0.5 ? causticField(p, t * uCaustic.y + 23.0) : 0.0;
    float causticLift = mix(1.0, 0.25 + 1.5 * caustic, uCaustic.w > 0.5 ? uCaustic.z : 0.0);

    float3 light = float3(0.0, 0.0, 0.0);
    light += beamColor(uBeamA0, uBeamB0, uBeamC0, uBeamD0, uBeamE0, uBeamF0, p);
    light += beamColor(uBeamA1, uBeamB1, uBeamC1, uBeamD1, uBeamE1, uBeamF1, p);
    light += beamColor(uBeamA2, uBeamB2, uBeamC2, uBeamD2, uBeamE2, uBeamF2, p);
    light += beamColor(uBeamA3, uBeamB3, uBeamC3, uBeamD3, uBeamE3, uBeamF3, p);
    light += beamColor(uBeamA4, uBeamB4, uBeamC4, uBeamD4, uBeamE4, uBeamF4, p);
    light += beamColor(uBeamA5, uBeamB5, uBeamC5, uBeamD5, uBeamE5, uBeamF5, p);
    light *= tyndall * causticLift;

    if (uCaustic.w > 0.5 && uCausticB.x > 0.0) {
        float2 e = (p - uCausticFloor.xy) / max(uCausticFloor.zw, float2(0.001, 0.001));
        light += uFogColor * caustic * uCausticB.x * smoothstep(1.0, 0.6, length(e));
    }
    if (uWave.x > 0.5) light += uFogColor * wavePattern(p, t);

    light += uFogColor * density * uFogB.z;

    if (uGlare.w > 0.0) {
        float2 g = p - uGlare.xy;
        float r = max(uGlare.z, 0.001);
        float dist = length(g);
        float glare = exp(-dist / r) * 0.55 + exp(-(dist * dist) / (r * r * 0.03));
        float streak = exp(-abs(g.y) / (r * 0.035)) * exp(-abs(g.x) / (r * 7.0)) * uGlareB.x;
        light += uGlareColor * (glare + streak) * uGlare.w;
    }

    float peak = max(max(light.x, light.y), light.z);
    float mapped = 1.0 - exp(-peak);
    float3 c = float3(0.0, 0.0, 0.0);
    if (peak > 0.00001) { c = light / peak * mapped; }
    c = mix(c, float3(mapped, mapped, mapped), 0.3 * mapped * mapped * mapped);
    c += float3((hash12(fragCoord) - 0.5) / 255.0);
    c = clamp(c, float3(0.0, 0.0, 0.0), float3(1.0, 1.0, 1.0));
    float a = max(max(c.x, c.y), c.z);
    return half4(c.x, c.y, c.z, a);
}
""".trimIndent()
