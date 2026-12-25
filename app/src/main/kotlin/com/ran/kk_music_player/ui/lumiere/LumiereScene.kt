/*
 * Adapted from Folia (https://github.com/chthollyphile/folia-major),
 * src/components/visualizer/lumiere/scene.ts, lumiereUnitLayout.ts and light/motes.ts (TypeScript / PixiJS).
 * Copyright (c) 2026 chthollyphile and Folia contributors.
 * Licensed under the GNU Affero General Public License v3.0 (AGPL-3.0).
 * See THIRD_PARTY_NOTICES.md and licenses/Folia-AGPL-3.0.txt.
 *
 * Ported to Kotlin/Android Canvas for kk player; 整首歌一个场景单元：
 * 光场 → 浮尘 → 歌词窗口 → 前景散景，随镜头换光位（镜头边界处两套光束交叉渐变、光源缓动移动）。
 */

package com.ran.kk_music_player.ui.lumiere

import android.graphics.Typeface
import com.ran.kk_music_player.ui.sonnet.SonnetMath
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** 浮尘 / 前景散景的一粒：位置是 (种子, t) 的闭式函数，不做逐帧积分。 */
internal class Mote(
    val bx: Double,
    val by: Double,
    val depth: Double,
    val size: Double,
    val phaseA: Double,
    val phaseB: Double,
    val freqA: Double,
    val freqB: Double,
    val twinklePhase: Double,
    val twinkleFreq: Double
)

internal object LumiereMotes {
    private const val MARGIN = 0.08

    fun build(spec: MotesSpec, aspect: Double, seed: String): List<Mote> {
        val rng = SonnetMath.Mulberry32(SonnetMath.fnvHash(seed))
        return List(spec.count) {
            val depth = rng.next()
            val bx = rng.next() * (aspect + MARGIN * 2) - MARGIN
            val by = rng.next() * (1.0 + MARGIN * 2) - MARGIN
            val size = spec.sizeMin + (spec.sizeMax - spec.sizeMin) * depth * depth
            Mote(
                bx = bx,
                by = by,
                depth = depth,
                size = size,
                phaseA = rng.next() * PI * 2.0,
                phaseB = rng.next() * PI * 2.0,
                freqA = 0.6 + rng.next() * 0.8,
                freqB = 0.5 + rng.next() * 0.9,
                twinklePhase = rng.next() * PI * 2.0,
                twinkleFreq = 0.8 + rng.next() * 2.2
            )
        }
    }

    private fun wrap(value: Double, low: Double, high: Double): Double {
        val span = high - low
        return low + ((((value - low) % span) + span) % span)
    }

    /** 某一时刻一粒浮尘的位置（高度单位）与亮度。进了光束才亮，出光束就熄。 */
    fun state(mote: Mote, spec: MotesSpec, time: Double, beams: List<ResolvedBeam>, aspect: Double): Triple<Double, Double, Double> {
        val omega = (PI * 2.0) / max(spec.swirlPeriod, 0.1)
        val speed = 0.45 + mote.depth * 0.9
        val swirl = spec.swirl * (0.5 + mote.depth)
        val x = wrap(mote.bx + spec.driftX * speed * time + swirl * sin(time * omega * mote.freqA + mote.phaseA), -MARGIN, aspect + MARGIN)
        val y = wrap(mote.by + spec.driftY * speed * time + swirl * cos(time * omega * mote.freqB + mote.phaseB), -MARGIN, 1.0 + MARGIN)
        val lit = LumiereLight.compressLight(LumiereLight.lightAt(beams, x, y)) * spec.gain
        val twinkle = 1.0 - spec.twinkle + spec.twinkle * (0.5 + 0.5 * sin(time * mote.twinkleFreq * PI * 2.0 + mote.twinklePhase))
        val alpha = min(1.0, (lit + spec.ambient) * twinkle)
        return Triple(x, y, alpha)
    }
}

/** 一个场景单元：编译好的节目、每个镜头的光场、歌词窗口与浮尘。 */
class LumiereScene internal constructor(
    internal val program: LumiereProgram,
    internal val width: Int,
    internal val height: Int,
    internal val aspect: Double,
    /** 领头光位（文字区、字号、运镜、浮尘按它）：第一个有歌词的镜头。 */
    internal val lead: LumiereProfile,
    internal val rigs: List<LightRig>,
    internal val window: LumiereWindow,
    internal val motes: List<Mote>,
    internal val frontMotes: List<Mote>
)

internal object LumiereSceneBuilder {
    /** 镜头边界处光位交叉渐变多久（秒）。 */
    const val HANDOFF = 0.9

    /** 光源（眩光）从上一个光位的位置移到新位置用多久（秒）。 */
    const val GLARE_MOVE = 1.6

    fun build(
        program: LumiereProgram,
        width: Int,
        height: Int,
        topInsetPx: Float,
        typeface: Typeface,
        measure: (String, Float) -> Float
    ): LumiereScene {
        val aspect = width.toDouble() / max(1, height).toDouble()
        val shots = program.shots
        val leadShot = shots.firstOrNull { it.lineIndices.isNotEmpty() } ?: shots.firstOrNull()
        val lead = profileOf(leadShot?.kind ?: LUMIERE_KINDS.first())
        val rigs = shots.map { profileOf(it.kind).light(aspect) }
        val region = Region(lead.region.cx * aspect, lead.region.cy, lead.region.w * aspect, lead.region.h)
        val scene = LumiereScene(
            program = program,
            width = width,
            height = height,
            aspect = aspect,
            lead = lead,
            rigs = rigs,
            window = LumiereWindow(
                width = width.toFloat(),
                height = height.toFloat(),
                lines = program.lines,
                region = region,
                heroPx = (lead.heroSize * height).toFloat(),
                typographyOf = { index ->
                    val shot = shots.firstOrNull { it.lineIndices.contains(index) }
                        ?: shots.lastOrNull { it.lineIndices.firstOrNull()?.let { first -> first < index } == true }
                    if (shot != null) profileOf(shot.kind).typography else lead.typography
                },
                decay = lead.decay,
                seed = program.seed,
                typeface = typeface,
                topInsetPx = topInsetPx,
                measure = measure
            ),
            motes = LumiereMotes.build(lead.motes, aspect, "${program.seed}:motes"),
            frontMotes = lead.front?.let { LumiereMotes.build(it, aspect, "${program.seed}:front") } ?: emptyList()
        )
        return scene
    }
}
