/*
 * Adapted from Folia (https://github.com/chthollyphile/folia-major),
 * src/components/visualizer/lumiere/rigs/prism.ts (TypeScript / PixiJS / GLSL).
 * Copyright (c) 2026 chthollyphile and Folia contributors.
 * Licensed under the GNU Affero General Public License v3.0 (AGPL-3.0).
 * See THIRD_PARTY_NOTICES.md and licenses/Folia-AGPL-3.0.txt.
 *
 * Ported to Kotlin/Android (Canvas + AGSL) for kk player as a core subset:
 * light field, light rigs, motes, lyric window, shots and paragraph transitions.
 */

package com.ran.kk_music_player.ui.lumiere

import kotlin.math.PI

// 棱镜族（色散）：白光经棱镜、晶片、水滴分成光谱。光谱色由色散模块按截面位置给出，饱和度受控。

/** 一道光谱色的细光束（谱线、合光用）。 */
private fun prismTinted(
    tint: Rgb,
    x: Double,
    y: Double,
    angle: Double,
    intensity: Double = 0.7,
    reach: Double = 0.0
): BeamSpec = shaft(
    x = x,
    y = y,
    angle = angle,
    spread = 0.012,
    width = 0.012,
    length = 1.4,
    intensity = intensity,
    streaks = 0.2,
    streakFreq = 3.0,
    core = 0.7,
    sway = null,
    tint = tint,
    reach = reach
)

/** 光谱带（n）：一条横贯画面的连续光谱带，字在带上。 */
val prismBand = profile(
    kind = "prism-band",
    label = "光谱带",
    family = "prism",
    mood = Mood.NEUTRAL,
    light = rig(
        listOf(
            shaft(
                x = -0.05, y = 0.4, angle = 0.12, spread = 0.05, width = 0.16, length = 2.5,
                softness = 0.4, intensity = 0.9, streaks = 0.25, streakFreq = 6.0, core = 0.3,
                spectrum = 1.0, sway = Osc(0.02, 14.0, 0.0)
            )
        ),
        fog = LUMIERE_FOG.copy(density = 0.8),
        glare = null
    ),
    region = Region(0.5, 0.56, 0.72, 0.46),
    typography = Typography.HORIZONTAL,
    decay = DecaySpec(1.0, 1.0)
)

/** 谱线（q）：暗场里一排竖直的发射谱线，字像是谱线的标注。 */
val prismLines = profile(
    kind = "prism-lines",
    label = "谱线",
    family = "prism",
    mood = Mood.QUIET,
    light = rig(
        listOf(
            prismTinted(Rgb(1.0, 0.35, 0.3), x = 0.22, y = -0.05, angle = PI / 2),
            prismTinted(Rgb(1.0, 0.8, 0.3), x = 0.36, y = -0.05, angle = PI / 2, intensity = 0.5),
            prismTinted(Rgb(0.5, 1.0, 0.5), x = 0.47, y = -0.05, angle = PI / 2, intensity = 0.8),
            prismTinted(Rgb(0.4, 0.8, 1.0), x = 0.61, y = -0.05, angle = PI / 2, intensity = 0.6),
            prismTinted(Rgb(0.6, 0.45, 1.0), x = 0.78, y = -0.05, angle = PI / 2, intensity = 0.45)
        ),
        fog = LUMIERE_FOG.copy(density = 0.7, ambient = 0.015),
        glare = null
    ),
    region = Region(0.5, 0.48, 0.72, 0.6),
    typography = Typography.VERTICAL,
    decay = DecaySpec(0.6, 1.6)
)

/** 虹扇（l）：色散光扇绕光源缓慢转动。 */
val prismWheel = profile(
    kind = "prism-wheel",
    label = "虹扇",
    family = "prism",
    mood = Mood.LOUD,
    light = rig(
        (0..2).map { k ->
            shaft(
                x = 0.5, y = 0.08, angle = PI / 2 + (k - 1) * 0.7, spread = 0.18, width = 0.01,
                length = 1.1, softness = 0.4, intensity = 0.8, streaks = 0.3, streakFreq = 8.0,
                core = 0.2, spectrum = 1.0, sway = Osc(0.5, 16.0, k / 3.0)
            )
        },
        fog = LUMIERE_FOG.copy(density = 0.9),
        glare = LUMIERE_GLARE.copy(y = 0.08, radius = 0.1, intensity = 1.1, streak = 0.4)
    ),
    typography = Typography.CROSSED,
    decay = DecaySpec(1.2, 0.8)
)

val PRISM_PROFILES: List<LumiereProfile> = listOf(prismBand, prismLines, prismWheel)
