/*
 * Adapted from Folia (https://github.com/chthollyphile/folia-major),
 * src/components/visualizer/lumiere/rigs/astral.ts (TypeScript / PixiJS / GLSL).
 * Copyright (c) 2026 chthollyphile and Folia contributors.
 * Licensed under the GNU Affero General Public License v3.0 (AGPL-3.0).
 * See THIRD_PARTY_NOTICES.md and licenses/Folia-AGPL-3.0.txt.
 *
 * Ported to Kotlin/Android (Canvas + AGSL) for kk player as a core subset:
 * light field, light rigs, motes, lyric window, shots and paragraph transitions.
 */

package com.ran.kk_music_player.ui.lumiere

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// 星象族：日食、日冕、轨道、星轨、星座、月与星云。

/** 族默认值：浮尘少一些。 */
private val ASTRAL_MOTES = LUMIERE_MOTES.copy(count = 160)

/** 月光（q）：右上角一弯新月，冷色的光斜照下来，云雾流动。 */
val astralMoon = profile(
    kind = "astral-moon",
    label = "月光",
    family = "astral",
    mood = Mood.QUIET,
    light = rig(
        listOf(
            shaft(
                x = 0.82, y = 0.12, angle = 2.1, spread = 0.12, width = 0.08, length = 1.4,
                softness = 0.8, intensity = 0.75, tint = Rgb(0.72, 0.82, 1.0)
            )
        ),
        fog = LUMIERE_FOG.copy(density = 1.2, driftX = -0.01, driftY = 0.0, ambient = 0.035, warp = 1.3),
        glare = GlareSpec(x = 0.82, y = 0.12, radius = 0.1, intensity = 0.8, streak = 0.2)
    ),
    motes = ASTRAL_MOTES,
    region = Region(0.38, 0.54, 0.5, 0.62),
    typography = Typography.VERTICAL,
    decay = DecaySpec(0.6, 1.6)
)

/** 星云（n）：大片带颜色的烟，光从里面透出来。 */
val astralNebula = profile(
    kind = "astral-nebula",
    label = "星云",
    family = "astral",
    mood = Mood.NEUTRAL,
    light = rig(
        listOf(
            shaft(
                x = 0.4, y = 0.45, angle = -0.6, spread = 0.6, width = 0.1, length = 0.8,
                softness = 1.0, intensity = 0.5, streaks = 0.6, streakFreq = 3.0, core = 0.2,
                spectrum = 0.7, sway = Osc(0.2, 20.0, 0.0)
            ),
            shaft(
                x = 0.6, y = 0.45, angle = 2.4, spread = 0.6, width = 0.1, length = 0.8,
                softness = 1.0, intensity = 0.4, streaks = 0.6, streakFreq = 3.0, core = 0.2,
                spectrum = 0.7, sway = Osc(0.2, 23.0, 0.5)
            )
        ),
        fog = LUMIERE_FOG.copy(
            density = 1.4,
            ambient = 0.06,
            warp = 1.6,
            scale = 1.6,
            driftX = 0.006,
            driftY = 0.002
        ),
        glare = GlareSpec(x = 0.5, y = 0.45, radius = 0.08, intensity = 0.7, streak = 0.2)
    ),
    motes = ASTRAL_MOTES,
    typography = Typography.HORIZONTAL,
    decay = DecaySpec(1.0, 1.0)
)

/** 日食（l）：黑盘周围一圈日冕光，边上一颗贝利珠闪光。 */
val astralEclipse = profile(
    kind = "astral-eclipse",
    label = "日食",
    family = "astral",
    mood = Mood.LOUD,
    light = { aspect ->
        val cx = 0.5
        val cy = 0.34
        val radius = 0.13
        LightRig(
            beams = (0 until 6).map { k ->
                val angle = (k / 6.0) * PI * 2.0 + 0.3
                shaft(
                    x = cx + (cos(angle) * radius) / aspect,
                    y = cy + sin(angle) * radius,
                    angle = angle,
                    spread = 0.14,
                    width = 0.04,
                    length = 0.35,
                    softness = 0.8,
                    intensity = 0.7,
                    streaks = 0.7,
                    streakFreq = 12.0,
                    core = 0.3,
                    sway = Osc(0.04, 9.0 + k, k / 6.0)
                )
            },
            fog = FogSpec(
                density = 0.8,
                tyndallBase = 0.2,
                scale = 2.4,
                driftX = 0.004,
                driftY = -0.01,
                warp = 0.9,
                ambient = 0.02
            ),
            glare = GlareSpec(
                x = 0.5 + 0.13 * cos(-0.8) / aspect,
                y = 0.34 + 0.13 * sin(-0.8),
                radius = 0.05,
                intensity = 1.3,
                streak = 0.9
            )
        )
    },
    motes = ASTRAL_MOTES,
    region = Region(0.5, 0.7, 0.72, 0.4),
    typography = Typography.CROSSED,
    decay = DecaySpec(1.3, 0.7)
)

val ASTRAL_PROFILES: List<LumiereProfile> = listOf(astralMoon, astralNebula, astralEclipse)
