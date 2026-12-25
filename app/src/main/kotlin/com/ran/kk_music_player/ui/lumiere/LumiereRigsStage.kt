/*
 * Adapted from Folia (https://github.com/chthollyphile/folia-major),
 * src/components/visualizer/lumiere/rigs/stage.ts (TypeScript / PixiJS / GLSL).
 * Copyright (c) 2026 chthollyphile and Folia contributors.
 * Licensed under the GNU Affero General Public License v3.0 (AGPL-3.0).
 * See THIRD_PARTY_NOTICES.md and licenses/Folia-AGPL-3.0.txt.
 *
 * Ported to Kotlin/Android (Canvas + AGSL) for kk player as a core subset:
 * light field, light rigs, motes, lyric window, shots and paragraph transitions.
 */

package com.ran.kk_music_player.ui.lumiere

import kotlin.math.PI
import kotlin.math.atan2

// 追光族（舞台）：聚光灯、探照、脚光、逆光、频闪、激光、放映机。烟机的烟更浓。

/** 族默认值：浮尘少一些；烟机的烟更浓、丁达尔更弱。 */
private val STAGE_MOTES = LUMIERE_MOTES.copy(count = 200)
private val STAGE_HAZE = LUMIERE_FOG.copy(
    density = 1.25,
    tyndallBase = 0.08,
    scale = 2.0,
    driftX = 0.01,
    driftY = -0.015,
    warp = 1.1,
    ambient = 0.035
)

/** 追光打向的台心（画面比例）。 */
private const val STAGE_CENTER_X = 0.5
private const val STAGE_CENTER_Y = 0.56

/** 从 a 指向 b（画面比例）的一盏灯。 */
private fun stageLamp(
    aspect: Double,
    ax: Double,
    ay: Double,
    bx: Double,
    by: Double,
    spread: Double = 0.08,
    width: Double = 0.03,
    intensity: Double = 1.0,
    core: Double = 0.6,
    sway: Osc? = null
): BeamSpec = shaft(
    x = ax,
    y = ay,
    angle = atan2(by - ay, (bx - ax) * aspect),
    spread = spread,
    width = width,
    length = 1.3,
    softness = 0.55,
    intensity = intensity,
    streaks = 0.4,
    streakFreq = 6.0,
    core = core,
    sway = sway
)

/** 独光（n）：一束追光从左上斜打在字上。 */
val stageSpot = profile(
    kind = "stage-spot",
    label = "独光",
    family = "stage",
    mood = Mood.NEUTRAL,
    light = { aspect ->
        LightRig(
            beams = listOf(
                stageLamp(
                    aspect, 0.14, 0.02, STAGE_CENTER_X, STAGE_CENTER_Y,
                    sway = Osc(0.02, 12.0, 0.0)
                )
            ),
            fog = STAGE_HAZE,
            glare = GlareSpec(x = 0.14, y = 0.02, radius = 0.08, intensity = 0.9, streak = 0.5)
        )
    },
    motes = STAGE_MOTES,
    typography = Typography.HORIZONTAL,
    decay = DecaySpec(1.0, 1.0)
)

/** 探照（l）：底下几盏探照灯在烟里来回扫。 */
val stageSearch = profile(
    kind = "stage-search",
    label = "探照",
    family = "stage",
    mood = Mood.LOUD,
    light = rig(
        listOf(0.15, 0.38, 0.62, 0.85).mapIndexed { i, x ->
            shaft(
                x = x, y = 1.02, angle = -PI / 2, spread = 0.035, width = 0.03, length = 1.4,
                softness = 0.5, intensity = 0.8, streaks = 0.3, streakFreq = 5.0, core = 0.6,
                sway = Osc(0.45, 7.0 + i * 1.3, i * 0.27)
            )
        },
        fog = STAGE_HAZE,
        glare = null
    ),
    motes = STAGE_MOTES,
    region = Region(0.5, 0.44, 0.72, 0.46),
    typography = Typography.HORIZONTAL,
    decay = DecaySpec(1.3, 0.7)
)

/** 脚光（q）：台口的一排暖光自下而上。 */
val stageFootlight = profile(
    kind = "stage-footlight",
    label = "脚光",
    family = "stage",
    mood = Mood.QUIET,
    light = rig(
        listOf(0.25, 0.5, 0.75).map { x ->
            shaft(
                x = x, y = 1.03, angle = -PI / 2, spread = 0.22, width = 0.08, length = 0.7,
                softness = 0.9, intensity = 0.6, streaks = 0.4, streakFreq = 10.0, core = 0.3,
                tint = Rgb(1.0, 0.8, 0.6), sway = null
            )
        },
        fog = STAGE_HAZE.copy(driftY = -0.03),
        glare = null
    ),
    motes = STAGE_MOTES,
    region = Region(0.5, 0.46, 0.5, 0.62),
    typography = Typography.VERTICAL,
    decay = DecaySpec(0.6, 1.6)
)

val STAGE_PROFILES: List<LumiereProfile> = listOf(stageSpot, stageSearch, stageFootlight)
