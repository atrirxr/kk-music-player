/*
 * Adapted from Folia (https://github.com/chthollyphile/folia-major),
 * src/components/visualizer/lumiere/rigs/lattice.ts (TypeScript / PixiJS / GLSL).
 * Copyright (c) 2026 chthollyphile and Folia contributors.
 * Licensed under the GNU Affero General Public License v3.0 (AGPL-3.0).
 * See THIRD_PARTY_NOTICES.md and licenses/Folia-AGPL-3.0.txt.
 *
 * Ported to Kotlin/Android (Canvas + AGSL) for kk player as a core subset:
 * light field, light rigs, motes, lyric window, shots and paragraph transitions.
 */

package com.ran.kk_music_player.ui.lumiere

// 窗隙族（窗光与窗影）：光从窗、门缝斜射进来，窗影把光束切成图样。

/** 族默认值：文字区略偏右下，浮尘横向漂得更快。 */
private val LATTICE_REGION = Region(0.56, 0.58, 0.66, 0.5)
private val LATTICE_MOTES = LUMIERE_MOTES.copy(driftX = 0.008, driftY = -0.006)

/** 从左上的窗斜射进来的宽光（窗光的公共形状）。 */
private fun latticeWindowBeam(
    x: Double = 0.1,
    y: Double = 0.06,
    angle: Double = 0.62,
    spread: Double = 0.1,
    width: Double = 0.34,
    length: Double = 1.3,
    softness: Double = 0.35,
    intensity: Double = 1.0,
    streaks: Double = 0.25,
    streakFreq: Double = 4.0,
    core: Double = 0.3,
    sway: Osc? = Osc(0.01, 17.0, 0.0),
    gobo: GoboSpec? = null
): BeamSpec = shaft(
    x = x,
    y = y,
    angle = angle,
    spread = spread,
    width = width,
    length = length,
    softness = softness,
    intensity = intensity,
    streaks = streaks,
    streakFreq = streakFreq,
    core = core,
    sway = sway,
    gobo = gobo
)

/** 百叶（n）：左上的窗透进一道宽斜光，百叶把它切成一条条平行的光带。 */
val latticeBlinds = profile(
    kind = "lattice-blinds",
    label = "百叶",
    family = "lattice",
    mood = Mood.NEUTRAL,
    light = rig(
        listOf(latticeWindowBeam(gobo = GoboSpec(GoboPattern.BLINDS, 13.0, 0.52, 0.02))),
        fog = LUMIERE_FOG.copy(driftX = 0.012, driftY = -0.02),
        glare = LUMIERE_GLARE.copy(x = 0.1, y = 0.06, radius = 0.16, intensity = 0.8)
    ),
    motes = LATTICE_MOTES,
    region = LATTICE_REGION,
    typography = Typography.HORIZONTAL,
    decay = DecaySpec(1.0, 1.0)
)

/** 拱窗（l）：高高的拱窗斜照下一道长长的丁达尔光束。 */
val latticeArch = profile(
    kind = "lattice-arch",
    label = "拱窗",
    family = "lattice",
    mood = Mood.LOUD,
    light = rig(
        listOf(
            latticeWindowBeam(
                x = 0.14, y = -0.02, angle = 0.95, width = 0.14, spread = 0.06, length = 1.6,
                intensity = 1.3, streaks = 0.55, streakFreq = 8.0, core = 0.6
            ),
            latticeWindowBeam(
                x = 0.14, y = -0.02, angle = 0.95, width = 0.3, spread = 0.2, length = 0.9,
                softness = 0.9, intensity = 0.3, streaks = 0.8, streakFreq = 22.0
            )
        ),
        fog = LUMIERE_FOG.copy(density = 1.1),
        glare = LUMIERE_GLARE.copy(x = 0.14, y = 0.0, radius = 0.18, intensity = 1.1, streak = 0.6)
    ),
    motes = LATTICE_MOTES,
    region = LATTICE_REGION,
    typography = Typography.CROSSED,
    decay = DecaySpec(1.2, 0.8)
)

/** 门缝（q）：左边一道门缝，极窄的光横着划过画面。 */
val latticeSlit = profile(
    kind = "lattice-slit",
    label = "门缝",
    family = "lattice",
    mood = Mood.QUIET,
    light = rig(
        listOf(
            shaft(
                x = 0.1, y = 0.42, angle = 0.06, spread = 0.02, width = 0.012, length = 2.4,
                intensity = 1.0, streaks = 0.3, streakFreq = 3.0, core = 0.8,
                sway = Osc(0.01, 15.0, 0.0)
            )
        ),
        fog = LUMIERE_FOG.copy(density = 0.8, ambient = 0.015),
        glare = LUMIERE_GLARE.copy(x = 0.1, y = 0.42, radius = 0.08, intensity = 0.8, streak = 0.9)
    ),
    motes = LATTICE_MOTES,
    region = Region(0.55, 0.5, 0.6, 0.64),
    typography = Typography.VERTICAL,
    decay = DecaySpec(0.6, 1.6)
)

val LATTICE_PROFILES: List<LumiereProfile> = listOf(latticeBlinds, latticeArch, latticeSlit)
