/*
 * Adapted from Folia (https://github.com/chthollyphile/folia-major),
 * src/components/visualizer/lumiere/rigs/botany.ts (TypeScript / PixiJS / GLSL).
 * Copyright (c) 2026 chthollyphile and Folia contributors.
 * Licensed under the GNU Affero General Public License v3.0 (AGPL-3.0).
 * See THIRD_PARTY_NOTICES.md and licenses/Folia-AGPL-3.0.txt.
 *
 * Ported to Kotlin/Android (Canvas + AGSL) for kk player as a core subset:
 * light field, light rigs, motes, lyric window, shots and paragraph transitions.
 */

package com.ran.kk_music_player.ui.lumiere

import kotlin.math.PI

// 叶脉族（光合）：嫩叶、叶脉、林冠、花与藤在光里生长。「萌芽」是 L0 的第一个光位。

/** 族默认值：浮尘略少、往上飘得更快。 */
private val BOTANY_MOTES = LUMIERE_MOTES.copy(count = 220, driftY = -0.012)

/**
 * 萌芽（q）：一道窄光柱与一圈光扇。
 * 竖排为主：当前行竖在光柱里，像茎一样从叶上长出来。
 */
val botanySprout = profile(
    kind = "botany-sprout",
    label = "萌芽",
    family = "botany",
    mood = Mood.QUIET,
    light = {
        LightRig(
            beams = listOf(
                BeamSpec(
                    x = 0.5,
                    y = -0.05,
                    angle = PI / 2,
                    spread = 0.075,
                    width = 0.07,
                    length = 1.2,
                    softness = 0.7,
                    intensity = 0.95,
                    streaks = 0.5,
                    streakFreq = 6.0,
                    streakSpeed = 0.06,
                    core = 0.7,
                    sway = Osc(0.008, 15.0, 0.2)
                ),
                BeamSpec(
                    x = 0.5,
                    y = -0.05,
                    angle = PI / 2,
                    spread = 0.26,
                    width = 0.0,
                    length = 0.75,
                    softness = 0.95,
                    intensity = 0.42,
                    streaks = 0.85,
                    streakFreq = 30.0,
                    streakSpeed = 0.04,
                    core = 0.3,
                    sway = null
                )
            ),
            fog = FogSpec(
                density = 0.9,
                tyndallBase = 0.14,
                scale = 2.0,
                driftX = -0.006,
                driftY = -0.03,
                warp = 1.1,
                ambient = 0.025
            ),
            glare = GlareSpec(x = 0.5, y = -0.01, radius = 0.1, intensity = 0.9, streak = 0.35)
        )
    },
    motes = MotesSpec(
        count = 200,
        sizeMin = 0.004,
        sizeMax = 0.011,
        driftX = -0.003,
        driftY = -0.012,
        swirl = 0.018,
        swirlPeriod = 11.0,
        twinkle = 0.55,
        ambient = 0.012,
        gain = 1.2
    ),
    front = MotesSpec(
        count = 6,
        sizeMin = 0.05,
        sizeMax = 0.12,
        driftX = -0.004,
        driftY = -0.002,
        swirl = 0.01,
        swirlPeriod = 16.0,
        twinkle = 0.2,
        ambient = 0.015,
        gain = 0.25
    ),
    region = Region(0.5, 0.44, 0.72, 0.6),
    heroSize = 0.08,
    typography = Typography.VERTICAL,
    decay = DecaySpec(0.75, 1.2),
    camera = CameraSpec(0.03, 0.0, 0.004)
)

/** 叶脉（n）：一片大叶斜在画面上，脉络被斜光一段段点亮。 */
val botanyVeins = profile(
    kind = "botany-veins",
    label = "叶脉",
    family = "botany",
    mood = Mood.NEUTRAL,
    light = rig(
        listOf(
            shaft(
                x = 0.15, y = -0.05, angle = 1.1, spread = 0.12, width = 0.12, length = 1.4,
                intensity = 0.9, streaks = 0.5, streakFreq = 6.0
            )
        ),
        fog = LUMIERE_FOG.copy(density = 0.9),
        glare = LUMIERE_GLARE.copy(x = 0.15, y = -0.02, radius = 0.14, intensity = 0.8)
    ),
    motes = BOTANY_MOTES,
    region = Region(0.5, 0.72, 0.72, 0.36),
    typography = Typography.HORIZONTAL,
    decay = DecaySpec(1.0, 1.0)
)

/** 林冠（l）：仰视树冠，几道光从叶间射下。 */
val botanyCanopy = profile(
    kind = "botany-canopy",
    label = "林冠",
    family = "botany",
    mood = Mood.LOUD,
    light = rig(
        listOf(0.25, 0.48, 0.7).mapIndexed { i, x ->
            shaft(
                x = x, y = -0.05, angle = 1.45 + i * 0.1, spread = 0.08, width = 0.08, length = 1.3,
                softness = 0.6, intensity = 0.85, streaks = 0.5, streakFreq = 6.0,
                gobo = GoboSpec(GoboPattern.LEAVES, 9.0, 0.5, 0.14),
                sway = Osc(0.03, 6.0 + i, i * 0.3)
            )
        },
        fog = LUMIERE_FOG.copy(density = 1.1, driftX = 0.008),
        glare = null
    ),
    motes = LUMIERE_MOTES.copy(count = 300, driftX = 0.008, driftY = 0.006, swirl = 0.03),
    typography = Typography.CROSSED,
    decay = DecaySpec(1.2, 0.8)
)

val BOTANY_PROFILES: List<LumiereProfile> = listOf(botanySprout, botanyVeins, botanyCanopy)
