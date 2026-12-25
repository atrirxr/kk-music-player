/*
 * Adapted from Folia (https://github.com/chthollyphile/folia-major),
 * src/components/visualizer/lumiere/rigs/motes.ts (TypeScript / PixiJS / GLSL).
 * Copyright (c) 2026 chthollyphile and Folia contributors.
 * Licensed under the GNU Affero General Public License v3.0 (AGPL-3.0).
 * See THIRD_PARTY_NOTICES.md and licenses/Folia-AGPL-3.0.txt.
 *
 * Ported to Kotlin/Android (Canvas + AGSL) for kk player as a core subset:
 * light field, light rigs, motes, lyric window, shots and paragraph transitions.
 */

package com.ran.kk_music_player.ui.lumiere

import kotlin.math.PI

// 萤尘族：以烟与粒子为主，光很少——浮尘、萤火、烟缕、飞烬、光雪、散景、晨雾、光群、化尘、极光。
// 也是间奏镜头的主力。

/** 浮尘（q）：暗室里一束斜光，光里的尘埃缓缓旋转。 */
val motesDust = profile(
    kind = "motes-dust",
    label = "浮尘",
    family = "motes",
    mood = Mood.QUIET,
    light = rig(
        listOf(
            shaft(
                x = 0.15, y = -0.05, angle = 1.05, spread = 0.1, width = 0.1, length = 1.5,
                intensity = 0.8, streaks = 0.4
            )
        ),
        fog = LUMIERE_FOG.copy(density = 0.8, ambient = 0.015),
        glare = null
    ),
    motes = LUMIERE_MOTES.copy(
        count = 420,
        sizeMin = 0.003,
        sizeMax = 0.012,
        driftX = 0.002,
        driftY = -0.004,
        swirl = 0.035,
        swirlPeriod = 14.0,
        gain = 1.6
    ),
    typography = Typography.HORIZONTAL,
    decay = DecaySpec(0.7, 1.4)
)

/** 萤火（q）：几乎没有光束，只有散落的萤光点，自己亮着、忽明忽暗。 */
val motesFirefly = profile(
    kind = "motes-firefly",
    label = "萤火",
    family = "motes",
    mood = Mood.QUIET,
    light = rig(
        listOf(shaft(spread = 0.05, intensity = 0.15)),
        fog = LUMIERE_FOG.copy(density = 0.6, ambient = 0.02),
        glare = null
    ),
    motes = LUMIERE_MOTES.copy(
        count = 90,
        sizeMin = 0.008,
        sizeMax = 0.022,
        driftX = 0.003,
        driftY = -0.003,
        swirl = 0.06,
        swirlPeriod = 11.0,
        twinkle = 0.9,
        ambient = 0.55,
        gain = 0.8
    ),
    front = LUMIERE_FRONT.copy(count = 14, ambient = 0.12, twinkle = 0.7),
    region = Region(0.5, 0.5, 0.5, 0.62),
    typography = Typography.VERTICAL,
    decay = DecaySpec(0.6, 1.6)
)

/** 极光（l）：画面上方帘子一样流动的光幕。 */
val motesAurora = profile(
    kind = "motes-aurora",
    label = "极光",
    family = "motes",
    mood = Mood.LOUD,
    light = rig(
        listOf(0.2, 0.4, 0.6, 0.8).mapIndexed { i, x ->
            shaft(
                x = x, y = -0.1, angle = PI / 2 + 0.1, spread = 0.06, width = 0.16, length = 0.7,
                softness = 0.8, intensity = 0.7, streaks = 0.9, streakFreq = 30.0, streakSpeed = 0.3,
                core = 0.2, spectrum = 0.5, tint = Rgb(0.6, 1.0, 0.8),
                sway = Osc(0.12, 8.0 + i * 1.7, i * 0.2)
            )
        },
        fog = LUMIERE_FOG.copy(density = 0.9, ambient = 0.03),
        glare = null
    ),
    region = Region(0.5, 0.62, 0.72, 0.4),
    typography = Typography.HORIZONTAL,
    decay = DecaySpec(1.2, 0.8)
)

val MOTES_PROFILES: List<LumiereProfile> = listOf(motesDust, motesFirefly, motesAurora)
