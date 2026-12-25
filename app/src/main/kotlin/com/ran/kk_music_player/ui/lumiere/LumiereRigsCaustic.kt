/*
 * Adapted from Folia (https://github.com/chthollyphile/folia-major),
 * src/components/visualizer/lumiere/rigs/caustic.ts (TypeScript / PixiJS / GLSL).
 * Copyright (c) 2026 chthollyphile and Folia contributors.
 * Licensed under the GNU Affero General Public License v3.0 (AGPL-3.0).
 * See THIRD_PARTY_NOTICES.md and licenses/Folia-AGPL-3.0.txt.
 *
 * Ported to Kotlin/Android (Canvas + AGSL) for kk player as a core subset:
 * light field, light rigs, motes, lyric window, shots and paragraph transitions.
 */

package com.ran.kk_music_player.ui.lumiere

import kotlin.math.PI

// 焦散族：水、玻璃、晶体折出的流动光网。焦散模块调制光束，也可以在一块区域（池底、杯底）单独发亮。

/** 族默认值：文字区略靠上，浮尘涡动更慢更大。 */
private val CAUSTIC_REGION = Region(0.5, 0.46, 0.72, 0.46)
private val CAUSTIC_MOTES = LUMIERE_MOTES.copy(driftY = -0.004, swirl = 0.03, swirlPeriod = 12.0)

/** 一道又宽又软的顶光（焦散族的公共形状）。 */
private fun causticSoftTop(
    spread: Double = 0.22,
    width: Double = 0.2,
    length: Double = 1.4,
    softness: Double = 0.8,
    intensity: Double = 0.8,
    streaks: Double = 0.3,
    core: Double = 0.3
): BeamSpec = shaft(
    spread = spread,
    width = width,
    length = length,
    softness = softness,
    intensity = intensity,
    streaks = streaks,
    core = core
)

/** 池底（q）：顶光落进水里，光柱里是流动的焦散网，池底有一片焦散光斑。 */
val causticPool = profile(
    kind = "caustic-pool",
    label = "池底",
    family = "caustic",
    mood = Mood.QUIET,
    light = rig(
        listOf(causticSoftTop()),
        fog = LUMIERE_FOG.copy(density = 0.8, driftY = -0.015, ambient = 0.02),
        glare = LUMIERE_GLARE.copy(intensity = 0.6),
        caustic = CausticSpec(
            scale = 2.2,
            speed = 0.35,
            inBeam = 0.8,
            floor = CausticFloor(cx = 0.5, cy = 0.82, rx = 0.42, ry = 0.14, strength = 0.7)
        )
    ),
    motes = CAUSTIC_MOTES,
    region = CAUSTIC_REGION,
    typography = Typography.HORIZONTAL,
    decay = DecaySpec(0.7, 1.4)
)

/** 晶影（n）：光穿过水晶，投下放射的光斑与一点彩色。 */
val causticCrystal = profile(
    kind = "caustic-crystal",
    label = "晶影",
    family = "caustic",
    mood = Mood.NEUTRAL,
    light = rig(
        (0..4).map { k ->
            shaft(
                x = 0.5, y = 0.26, angle = PI / 2 + (k - 2) * 0.45, spread = 0.05, width = 0.01,
                length = 0.8, softness = 0.5, intensity = 0.6, streaks = 0.3, core = 0.4,
                spectrum = 0.7, sway = Osc(0.05, 12.0, k * 0.15)
            )
        },
        fog = LUMIERE_FOG.copy(density = 0.9),
        glare = LUMIERE_GLARE.copy(x = 0.5, y = 0.26, radius = 0.07, intensity = 1.0, streak = 0.5),
        caustic = CausticSpec(
            scale = 3.4,
            speed = 0.2,
            inBeam = 0.4,
            floor = CausticFloor(cx = 0.5, cy = 0.8, rx = 0.3, ry = 0.09, strength = 0.5)
        )
    ),
    motes = CAUSTIC_MOTES,
    region = Region(0.5, 0.58, 0.72, 0.44),
    typography = Typography.CROSSED,
    decay = DecaySpec(1.0, 1.0)
)

/** 水面（l）：从水下仰望，水面的光斑与几道斜射下来的光束。 */
val causticSurface = profile(
    kind = "caustic-surface",
    label = "水面",
    family = "caustic",
    mood = Mood.LOUD,
    light = rig(
        listOf(0.2, 0.42, 0.6, 0.8).mapIndexed { i, x ->
            shaft(
                x = x, y = 0.1, angle = 1.35 + i * 0.06, spread = 0.04, width = 0.05, length = 1.2,
                softness = 0.6, intensity = 0.7, streaks = 0.5, streakFreq = 6.0, core = 0.5,
                sway = Osc(0.05, 6.0 + i, i * 0.2)
            )
        },
        fog = LUMIERE_FOG.copy(density = 1.1, driftY = -0.02),
        glare = null,
        caustic = CausticSpec(
            scale = 2.6,
            speed = 0.6,
            inBeam = 0.9,
            floor = CausticFloor(cx = 0.5, cy = 0.06, rx = 0.6, ry = 0.07, strength = 0.9)
        )
    ),
    motes = LUMIERE_MOTES.copy(count = 300, driftY = -0.02, swirl = 0.03),
    region = Region(0.5, 0.58, 0.72, 0.46),
    typography = Typography.HORIZONTAL,
    decay = DecaySpec(1.2, 0.8)
)

val CAUSTIC_PROFILES: List<LumiereProfile> = listOf(causticPool, causticCrystal, causticSurface)
