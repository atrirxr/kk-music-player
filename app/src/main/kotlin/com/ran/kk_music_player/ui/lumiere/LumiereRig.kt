/*
 * Adapted from Folia (https://github.com/chthollyphile/folia-major),
 * src/components/visualizer/lumiere/light/rig.ts, types.ts and scene.ts (TypeScript / PixiJS / GLSL).
 * Copyright (c) 2026 chthollyphile and Folia contributors.
 * Licensed under the GNU Affero General Public License v3.0 (AGPL-3.0).
 * See THIRD_PARTY_NOTICES.md and licenses/Folia-AGPL-3.0.txt.
 *
 * Ported to Kotlin/Android (Canvas + AGSL) for kk player as a core subset:
 * light field, light rigs, motes, lyric window, shots and paragraph transitions.
 */

package com.ran.kk_music_player.ui.lumiere

import android.graphics.Color
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** 0..1 的线性 RGB 小数组（与 folia 的 Rgb 一致）。 */
data class Rgb(val r: Double, val g: Double, val b: Double) {
    fun mix(other: Rgb, k: Double): Rgb =
        Rgb(r + (other.r - r) * k, g + (other.g - g) * k, b + (other.b - b) * k)

    fun scale(k: Double): Rgb = Rgb(r * k, g * k, b * k)

    val peak: Double get() = max(r, max(g, b))

    fun toColorInt(): Int {
        fun c(v: Double) = (min(1.0, max(0.0, v)) * 255.0 + 0.5).toInt()
        return Color.rgb(c(r), c(g), c(b))
    }
}

val WHITE_RGB = Rgb(1.0, 1.0, 1.0)

/** 参考图的香槟金。 */
val CHAMPAGNE = Rgb(1.0, 0.86, 0.62)

/** 未唱字偏向的冷灰蓝。 */
val UNLIT_COOL = Rgb(0.62, 0.68, 0.8)

data class Osc(val amplitude: Double, val period: Double, val phase: Double)

enum class GoboPattern(val id: Int) { BLINDS(1), CROSS(2), LATTICE(3), LEAVES(4) }

/** 窗影图样，在光束截面坐标里算：u = 横向位置（−1..1），v = 沿光束的距离（高度单位）。 */
data class GoboSpec(
    val pattern: GoboPattern,
    val frequency: Double,
    val duty: Double,
    val drift: Double
)

data class BeamSpec(
    /** 光源位置（画面比例，可以在画外）。 */
    val x: Double,
    val y: Double,
    /** 弧度，π/2 = 竖直向下。 */
    val angle: Double,
    /** 半张角（弧度）。负数为会聚：光束先收窄到焦点，过了焦点再散开（沙漏形）。 */
    val spread: Double,
    /** 光源处的宽度（高度单位）；窗、门缝之类的光有初始宽度。 */
    val width: Double,
    /** 沿光束方向的衰减长度（高度单位）。 */
    val length: Double,
    /** 边缘软度 0..1（占半宽的比例）。 */
    val softness: Double,
    val intensity: Double,
    /** 束内条纹：多少（0..1）、密度、滚动速度。 */
    val streaks: Double,
    val streakFreq: Double,
    val streakSpeed: Double,
    /** 中心比边缘亮多少（0..1）。 */
    val core: Double = 0.5,
    val sway: Osc? = null,
    val pulse: Osc? = null,
    /** 乘在光色上。 */
    val tint: Rgb? = null,
    /** 镜头开始后光束用多少秒从光源伸长到全长（垂降）；0 = 一开始就是全长。 */
    val reveal: Double = 0.0,
    val gobo: GoboSpec? = null,
    /** 色散：光束从一侧到另一侧按色相展开成彩虹的程度 0..1（只影响颜色）。 */
    val spectrum: Double = 0.0,
    /** 射程（高度单位）：光束走到这里就收住；0 = 一直延伸。 */
    val reach: Double = 0.0
)

data class CausticFloor(val cx: Double, val cy: Double, val rx: Double, val ry: Double, val strength: Double)

/** 焦散：水面焦散的光网，调制光束亮度，也可以在一块区域（池底）单独发亮。 */
data class CausticSpec(
    val scale: Double,
    val speed: Double,
    val inBeam: Double,
    val floor: CausticFloor? = null
)

enum class WaveMode(val id: Int) { RINGS(1), SLITS(2), SOURCES(3), AIRY(4) }

/** 干涉与衍射：在一块区域里发光的条纹。 */
data class WaveSpec(
    val mode: WaveMode,
    val cx: Double,
    val cy: Double,
    val radius: Double,
    val frequency: Double,
    val speed: Double,
    val strength: Double,
    val separation: Double = 0.0,
    val shield: Double = 0.45
)

data class FogSpec(
    val density: Double,
    val tyndallBase: Double,
    val scale: Double,
    val driftX: Double,
    val driftY: Double,
    val warp: Double,
    val ambient: Double
)

data class GlareSpec(
    val x: Double,
    val y: Double,
    val radius: Double,
    val intensity: Double,
    val streak: Double
)

data class LightRig(
    val beams: List<BeamSpec>,
    val fog: FogSpec,
    val glare: GlareSpec?,
    val caustic: CausticSpec? = null,
    val wave: WaveSpec? = null
)

/** 解析到某一时刻、换算到高度单位的光束。 */
data class ResolvedBeam(
    val ox: Double,
    val oy: Double,
    val dx: Double,
    val dy: Double,
    val halfWidth: Double,
    val tanSpread: Double,
    val softness: Double,
    val length: Double,
    val intensity: Double,
    val streaks: Double,
    val streakFreq: Double,
    val streakPhase: Double,
    val core: Double,
    val color: Rgb,
    val goboPattern: Int,
    val goboFreq: Double,
    val goboDuty: Double,
    val goboPhase: Double,
    val spectrum: Double,
    val reach: Double
)

data class MotesSpec(
    val count: Int,
    /** 尺寸范围（高度单位，贴图直径）。 */
    val sizeMin: Double,
    val sizeMax: Double,
    /** 漂移（高度单位 / 秒）。 */
    val driftX: Double,
    val driftY: Double,
    /** 涡动幅度（高度单位）与周期（秒）。 */
    val swirl: Double,
    val swirlPeriod: Double,
    /** 闪烁 0..1。 */
    val twinkle: Double,
    /** 光束之外的亮度。 */
    val ambient: Double,
    /** 光束里的亮度倍率。 */
    val gain: Double
)

/** 文字区（画面比例，中心 + 宽高）。 */
data class Region(val cx: Double, val cy: Double, val w: Double, val h: Double)

/** HORIZONTAL：横排为主；VERTICAL：竖排为主（右起）；CROSSED：当前行横排，周围的行自由落点、横竖都有。 */
enum class Typography { HORIZONTAL, VERTICAL, CROSSED }

enum class Mood { QUIET, NEUTRAL, LOUD }

/** 崩解：字点亮后多久开始漂离、强度。 */
data class DecaySpec(val strength: Double, val delay: Double)

data class CameraSpec(val push: Double, val driftX: Double, val driftY: Double)

/**
 * 一个光位 = 光束组 + 烟雾 + 浮尘 + 前景散景 + 文字区 + 字号 + 排版 + 崩解 + 运镜，全是数据。
 * [light] 收到宽高比，返回这个光位的光场。
 */
data class LumiereProfile(
    val kind: String,
    val label: String,
    val family: String,
    val mood: Mood,
    val light: (aspect: Double) -> LightRig,
    val motes: MotesSpec,
    val front: MotesSpec?,
    val region: Region,
    /** 当前行字号（占画面高度）。 */
    val heroSize: Double,
    val typography: Typography,
    val decay: DecaySpec,
    val camera: CameraSpec
)

// ---------------------------------------------------------------------------------------------
// 各族光位共用的积木（rigs/base.ts）

const val LUMIERE_DOWN = PI / 2

/** 主光柱：窄、亮、束内有一丝丝的亮纹。 */
fun shaft(
    x: Double = 0.5,
    y: Double = -0.04,
    angle: Double = LUMIERE_DOWN,
    spread: Double = 0.09,
    width: Double = 0.05,
    length: Double = 0.8,
    softness: Double = 0.6,
    intensity: Double = 0.95,
    streaks: Double = 0.6,
    streakFreq: Double = 7.0,
    streakSpeed: Double = 0.08,
    core: Double = 0.75,
    sway: Osc? = Osc(0.012, 13.0, 0.0),
    pulse: Osc? = null,
    tint: Rgb? = null,
    reveal: Double = 0.0,
    gobo: GoboSpec? = null,
    spectrum: Double = 0.0,
    reach: Double = 0.0
): BeamSpec = BeamSpec(
    x, y, angle, spread, width, length, softness, intensity, streaks, streakFreq, streakSpeed,
    core, sway, pulse, tint, reveal, gobo, spectrum, reach
)

/** 主光柱外的一圈放射光扇。 */
fun fan(
    x: Double = 0.5,
    y: Double = -0.04,
    angle: Double = LUMIERE_DOWN,
    spread: Double = 0.3,
    width: Double = 0.0,
    length: Double = 0.6,
    softness: Double = 0.9,
    intensity: Double = 0.32,
    streaks: Double = 0.85,
    streakFreq: Double = 26.0,
    streakSpeed: Double = 0.05,
    core: Double = 0.4,
    sway: Osc? = Osc(0.02, 17.0, 0.3),
    pulse: Osc? = null,
    tint: Rgb? = null,
    reveal: Double = 0.0,
    gobo: GoboSpec? = null,
    spectrum: Double = 0.0,
    reach: Double = 0.0
): BeamSpec = BeamSpec(
    x, y, angle, spread, width, length, softness, intensity, streaks, streakFreq, streakSpeed,
    core, sway, pulse, tint, reveal, gobo, spectrum, reach
)

val LUMIERE_FOG = FogSpec(1.0, 0.12, 2.4, 0.008, -0.04, 0.9, 0.03)
val LUMIERE_GLARE = GlareSpec(0.5, 0.0, 0.12, 0.9, 0.45)

val LUMIERE_MOTES = MotesSpec(
    count = 260, sizeMin = 0.004, sizeMax = 0.013, driftX = 0.004, driftY = -0.01,
    swirl = 0.02, swirlPeriod = 9.0, twinkle = 0.5, ambient = 0.015, gain = 1.3
)
val LUMIERE_FRONT = MotesSpec(
    count = 9, sizeMin = 0.05, sizeMax = 0.15, driftX = 0.006, driftY = -0.002,
    swirl = 0.012, swirlPeriod = 14.0, twinkle = 0.2, ambient = 0.02, gain = 0.3
)

fun rig(
    beams: List<BeamSpec>,
    fog: FogSpec = LUMIERE_FOG,
    glare: GlareSpec? = LUMIERE_GLARE,
    caustic: CausticSpec? = null,
    wave: WaveSpec? = null
): (Double) -> LightRig = { LightRig(beams, fog, glare, caustic, wave) }

fun profile(
    kind: String,
    label: String,
    family: String,
    mood: Mood,
    light: (Double) -> LightRig,
    typography: Typography,
    decay: DecaySpec,
    motes: MotesSpec = LUMIERE_MOTES,
    front: MotesSpec? = LUMIERE_FRONT,
    region: Region = Region(0.5, 0.54, 0.72, 0.5),
    heroSize: Double = 0.085,
    camera: CameraSpec = CameraSpec(0.035, 0.0, -0.006)
): LumiereProfile = LumiereProfile(
    kind, label, family, mood, light, motes, front, region, heroSize, typography, decay, camera
)

// ---------------------------------------------------------------------------------------------
// 光束强度的 CPU 公式（与 AGSL 光场里的 beamMask 一字不差）：
// 字与浮尘的亮度按这一份算，光场按着色器那一份画，光柱扫到哪里，哪里的字就亮。

object LumiereLight {
    const val MAX_BEAMS = 6

    /** 低频把光束抬亮的上限（低频打满时亮 15%）。 */
    const val AUDIO_GAIN = 0.15

    /** 窗影的影子里仍透过的散射光（全黑的条纹像条形码）。 */
    const val GOBO_LEAK = 0.12

    fun clamp01(value: Double): Double = min(1.0, max(0.0, value))

    fun smoothstep(edge0: Double, edge1: Double, x: Double): Double {
        val t = clamp01((x - edge0) / (edge1 - edge0))
        return t * t * (3.0 - 2.0 * t)
    }

    fun smooth(value: Double): Double {
        val t = clamp01(value)
        return t * t * (3.0 - 2.0 * t)
    }

    fun lerp(a: Double, b: Double, k: Double): Double = a + (b - a) * k

    private fun fract(value: Double): Double = value - floor(value)

    fun hash11(input: Double): Double {
        var p = fract(input * 0.1031)
        p *= p + 33.33
        p *= p + p
        return fract(p)
    }

    fun hash12(x: Double, y: Double): Double {
        var a = fract(x * 0.1031)
        var b = fract(y * 0.1031)
        var c = fract(x * 0.1031)
        val d = a * (b + 33.33) + b * (c + 33.33) + c * (a + 33.33)
        a += d
        b += d
        c += d
        return fract((a + b) * c)
    }

    fun valueNoise1(x: Double): Double {
        val i = floor(x)
        val f = x - i
        val u = f * f * (3.0 - 2.0 * f)
        return hash11(i) * (1.0 - u) + hash11(i + 1.0) * u
    }

    fun valueNoise2(x: Double, y: Double): Double {
        val ix = floor(x)
        val iy = floor(y)
        val fx = x - ix
        val fy = y - iy
        val ux = fx * fx * (3.0 - 2.0 * fx)
        val uy = fy * fy * (3.0 - 2.0 * fy)
        val a = hash12(ix, iy)
        val b = hash12(ix + 1.0, iy)
        val c = hash12(ix, iy + 1.0)
        val d = hash12(ix + 1.0, iy + 1.0)
        return (a * (1.0 - ux) + b * ux) * (1.0 - uy) + (c * (1.0 - ux) + d * ux) * uy
    }

    /** 低频 → 光束亮度倍率：取 1.5 次方，弱的起伏几乎不动，只有重拍才抬起来。 */
    fun audioLift(bass: Double): Double = 1.0 + AUDIO_GAIN * max(0.0, bass).let { it * sqrt(it) }

    private fun oscillate(osc: Osc?, time: Double): Double =
        if (osc == null) 0.0
        else osc.amplitude * sin((time / max(osc.period, 0.001) + osc.phase) * PI * 2.0)

    /**
     * 解析光束。[intensity] 是整体亮度倍率（光位的进场 / 退场都乘在这里），
     * [local] 是镜头开始后的秒数（reveal 按它算）。
     */
    fun resolveBeams(
        rig: LightRig,
        time: Double,
        aspect: Double,
        intensity: Double,
        bass: Double,
        color: Rgb,
        local: Double
    ): List<ResolvedBeam> = rig.beams.take(MAX_BEAMS).map { beam ->
        val angle = beam.angle + oscillate(beam.sway, time)
        val pulse = 1.0 + oscillate(beam.pulse, time)
        val tint = beam.tint ?: WHITE_RGB
        val reveal = if (beam.reveal > 0.0) 0.06 + 0.94 * smoothstep(0.0, 1.0, local / beam.reveal) else 1.0
        ResolvedBeam(
            ox = beam.x * aspect,
            oy = beam.y,
            dx = cos(angle),
            dy = sin(angle),
            halfWidth = beam.width / 2.0,
            tanSpread = tan(beam.spread),
            softness = beam.softness,
            length = beam.length * reveal,
            intensity = beam.intensity * pulse * intensity * audioLift(bass),
            streaks = beam.streaks,
            streakFreq = beam.streakFreq,
            streakPhase = time * beam.streakSpeed,
            core = beam.core,
            color = Rgb(tint.r * color.r, tint.g * color.g, tint.b * color.b),
            goboPattern = beam.gobo?.pattern?.id ?: 0,
            goboFreq = beam.gobo?.frequency ?: 0.0,
            goboDuty = beam.gobo?.duty ?: 1.0,
            goboPhase = (beam.gobo?.drift ?: 0.0) * time,
            spectrum = beam.spectrum,
            reach = beam.reach
        )
    }

    /** 透光条：fract(x) 落在 [0, duty) 里为 1，边缘柔化。 */
    private fun band(x: Double, duty: Double): Double {
        val f = fract(x)
        return 1.0 - smoothstep(duty - 0.06, duty + 0.06, f) + smoothstep(0.94, 1.0, f)
    }

    private fun goboPattern(pattern: Int, frequency: Double, duty: Double, phase: Double, u: Double, v: Double): Double {
        if (pattern == 1) return min(1.0, band(u * frequency * 0.5 + phase, duty))
        if (pattern == 2) return smoothstep(duty * 0.5, duty * 0.5 + 0.08, abs(u))
        if (pattern == 3) {
            return min(1.0, band(u * frequency * 0.5 + v * frequency * 0.8 + phase, duty)) *
                min(1.0, band(u * frequency * 0.5 - v * frequency * 0.8 - phase, duty))
        }
        if (pattern == 4) return smoothstep(duty - 0.12, duty + 0.12, valueNoise2(u * frequency, v * frequency * 0.6 + phase))
        return 1.0
    }

    /** 窗影图样在截面坐标 (u, v) 上的透光率。 */
    fun goboMask(pattern: Int, frequency: Double, duty: Double, phase: Double, u: Double, v: Double): Double =
        if (pattern > 0) GOBO_LEAK + (1.0 - GOBO_LEAK) * goboPattern(pattern, frequency, duty, phase, u, v) else 1.0

    /** 一束光在点 (x, y)（高度单位）处的强度（不含烟雾与颜色）。 */
    fun beamMask(beam: ResolvedBeam, x: Double, y: Double): Double {
        val px = x - beam.ox
        val py = y - beam.oy
        val along = px * beam.dx + py * beam.dy
        if (along <= 0.0) return 0.0
        val signedPerp = px * -beam.dy + py * beam.dx
        val perp = abs(signedPerp)
        // 取绝对值：会聚的光束过了焦点再散开。
        val half = abs(beam.halfWidth + along * beam.tanSpread) + 1e-4
        val s = perp / half
        val edge = smoothstep(1.0, 1.0 - max(beam.softness, 0.02), s)
        if (edge <= 0.0) return 0.0
        val signed = s * (if (signedPerp >= 0.0) 1.0 else -1.0)
        val streak = 1.0 - beam.streaks + beam.streaks * valueNoise1(signed * beam.streakFreq + beam.streakPhase)
        val core = 1.0 - beam.core + beam.core * (1.0 - s * s)
        val falloff = exp(-along / max(beam.length, 0.001))
        val gobo = if (beam.goboPattern > 0) {
            goboMask(beam.goboPattern, beam.goboFreq, beam.goboDuty, beam.goboPhase, signed, along)
        } else 1.0
        // 射程末端的收尾随光束宽度变长：宽光束一刀切会变成方头。
        val reach = if (beam.reach > 0.0) {
            1.0 - smoothstep(beam.reach - max(0.04, half * 2.5), beam.reach, along)
        } else 1.0
        // 从光源处平滑渐起：光源背后没有光，光源处的光束又有宽度，不渐起就会在光源处留一条硬直边。
        val start = smoothstep(0.0, abs(beam.halfWidth) * 2.0 + 0.01, along)
        return edge * streak * core * falloff * gobo * reach * start * beam.intensity
    }

    /**
     * 光束截面上的横向位置（−1..1，红在一侧、紫在另一侧），给色散用；光束之外为 0。
     * 与 beamMask 用同一条几何：沿光束的距离、当前半宽与边缘软度。
     */
    fun beamSide(beam: ResolvedBeam, x: Double, y: Double): Double {
        val px = x - beam.ox
        val py = y - beam.oy
        val along = px * beam.dx + py * beam.dy
        if (along <= 0.0) return 0.0
        val signedPerp = px * -beam.dy + py * beam.dx
        val half = abs(beam.halfWidth + along * beam.tanSpread) + 1e-4
        val s = abs(signedPerp) / half
        if (smoothstep(1.0, 1.0 - max(beam.softness, 0.02), s) <= 0.0) return 0.0
        return s * (if (signedPerp >= 0.0) 1.0 else -1.0)
    }

    /** 所有光束在 (x, y) 处的总强度（高度单位坐标）。 */
    fun lightAt(beams: List<ResolvedBeam>, x: Double, y: Double): Double {
        var sum = 0.0
        for (beam in beams) sum += beamMask(beam, x, y)
        return sum
    }

    /** 与着色器相同的柔和压缩，避免交叠处爆白。 */
    fun compressLight(value: Double): Double = 1.0 - exp(-value)

    /** 两套光位之间的烟雾与眩光（光束另算：两套都进光场，按强度交叉渐变）。 */
    fun blendRig(from: LightRig, to: LightRig, k: Double, glareK: Double): LightRig {
        val glare = if (from.glare != null && to.glare != null) {
            GlareSpec(
                x = lerp(from.glare.x, to.glare.x, glareK),
                y = lerp(from.glare.y, to.glare.y, glareK),
                radius = lerp(from.glare.radius, to.glare.radius, glareK),
                intensity = lerp(from.glare.intensity, to.glare.intensity, glareK),
                streak = lerp(from.glare.streak, to.glare.streak, glareK)
            )
        } else if (k < 0.5) {
            from.glare?.copy(intensity = from.glare.intensity * (1.0 - k * 2.0))
        } else {
            to.glare?.copy(intensity = to.glare.intensity * (k * 2.0 - 1.0))
        }
        return LightRig(
            beams = emptyList(),
            fog = FogSpec(
                density = lerp(from.fog.density, to.fog.density, k),
                tyndallBase = lerp(from.fog.tyndallBase, to.fog.tyndallBase, k),
                scale = lerp(from.fog.scale, to.fog.scale, k),
                driftX = lerp(from.fog.driftX, to.fog.driftX, k),
                driftY = lerp(from.fog.driftY, to.fog.driftY, k),
                warp = lerp(from.fog.warp, to.fog.warp, k),
                ambient = lerp(from.fog.ambient, to.fog.ambient, k)
            ),
            glare = glare,
            caustic = fadeCaustic(if (k < 0.5) from.caustic else to.caustic, if (k < 0.5) 1.0 - k * 2.0 else k * 2.0 - 1.0),
            wave = if (k < 0.5) {
                from.wave?.copy(strength = from.wave.strength * (1.0 - k * 2.0))
            } else {
                to.wave?.copy(strength = to.wave.strength * (k * 2.0 - 1.0))
            }
        )
    }

    private fun fadeCaustic(caustic: CausticSpec?, k: Double): CausticSpec? = caustic?.copy(
        inBeam = caustic.inBeam * k,
        floor = caustic.floor?.copy(strength = caustic.floor.strength * k)
    )
}
