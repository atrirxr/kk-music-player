/*
 * Adapted from Folia (https://github.com/chthollyphile/folia-major),
 * src/components/visualizer/lumiere/rigs/wave.ts (TypeScript / PixiJS / GLSL).
 * Copyright (c) 2026 chthollyphile and Folia contributors.
 * Licensed under the GNU Affero General Public License v3.0 (AGPL-3.0).
 * See THIRD_PARTY_NOTICES.md and licenses/Folia-AGPL-3.0.txt.
 *
 * Ported to Kotlin/Android (Canvas + AGSL) for kk player as a core subset:
 * light field, light rigs, motes, lyric window, shots and paragraph transitions.
 */

package com.ran.kk_music_player.ui.lumiere

import kotlin.math.PI
import kotlin.math.abs

// 衍射族（干涉与衍射）：条纹、光环、莫尔、虹彩。干涉模块在一块区域里发光，窗影与色散做光栅、莫尔、薄膜。

/** 双缝（n）：顶光穿过挡板上的两道缝，下方屏上是明暗相间的干涉条纹。 */
val waveSlits = profile(
    kind = "wave-slits",
    label = "双缝",
    family = "wave",
    mood = Mood.NEUTRAL,
    light = rig(
        listOf(shaft(spread = 0.05, width = 0.04, length = 0.6, intensity = 0.9)),
        fog = LUMIERE_FOG.copy(density = 0.9),
        glare = LUMIERE_GLARE,
        wave = WaveSpec(
            mode = WaveMode.SLITS,
            cx = 0.5,
            cy = 0.72,
            radius = 0.3,
            frequency = 5.0,
            speed = 0.4,
            strength = 0.55
        )
    ),
    region = Region(0.5, 0.5, 0.72, 0.5),
    typography = Typography.CROSSED,
    decay = DecaySpec(1.0, 1.0)
)

/** 牛顿环（q）：一圈圈明暗相间的同心环，字在环心。 */
val waveNewton = profile(
    kind = "wave-newton",
    label = "牛顿环",
    family = "wave",
    mood = Mood.QUIET,
    light = rig(
        listOf(shaft(spread = 0.06, width = 0.04, length = 0.6, intensity = 0.6)),
        fog = LUMIERE_FOG.copy(density = 0.7),
        glare = LUMIERE_GLARE.copy(intensity = 0.5),
        wave = WaveSpec(
            mode = WaveMode.RINGS,
            cx = 0.5,
            cy = 0.5,
            radius = 0.4,
            frequency = 5.0,
            speed = 0.3,
            strength = 0.5,
            shield = 0.75
        )
    ),
    region = Region(0.5, 0.5, 0.4, 0.62),
    typography = Typography.VERTICAL,
    decay = DecaySpec(0.6, 1.6)
)

/** 光栅（n）：一束光打到光栅上，下面分出几级带彩边的衍射光。 */
val waveGrating = profile(
    kind = "wave-grating",
    label = "光栅",
    family = "wave",
    mood = Mood.NEUTRAL,
    light = rig(
        listOf(
            shaft(spread = 0.01, width = 0.03, length = 2.0, intensity = 0.9, reach = 0.32, sway = null)
        ) + (-2..2).map { k ->
            shaft(
                y = 0.3,
                angle = PI / 2 + k * 0.32,
                spread = 0.02,
                width = 0.02,
                length = 1.2,
                intensity = 0.8 - abs(k) * 0.15,
                streaks = 0.2,
                core = 0.6,
                spectrum = if (k == 0) 0.0 else 0.8,
                sway = null
            )
        },
        fog = LUMIERE_FOG.copy(density = 0.9),
        glare = LUMIERE_GLARE.copy(y = 0.3, radius = 0.05, intensity = 0.9, streak = 0.6)
    ),
    region = Region(0.5, 0.7, 0.72, 0.38),
    typography = Typography.HORIZONTAL,
    decay = DecaySpec(1.0, 1.0)
)

val WAVE_PROFILES: List<LumiereProfile> = listOf(waveSlits, waveNewton, waveGrating)
