/*
 * Adapted from Folia (https://github.com/chthollyphile/folia-major),
 * src/components/visualizer/lumiere/rigs/optics.ts (TypeScript / PixiJS / GLSL).
 * Copyright (c) 2026 chthollyphile and Folia contributors.
 * Licensed under the GNU Affero General Public License v3.0 (AGPL-3.0).
 * See THIRD_PARTY_NOTICES.md and licenses/Folia-AGPL-3.0.txt.
 *
 * Ported to Kotlin/Android (Canvas + AGSL) for kk player as a core subset:
 * light field, light rigs, motes, lyric window, shots and paragraph transitions.
 */

package com.ran.kk_music_player.ui.lumiere

import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.sqrt

// 光路族（光学图解）：光路图里的每一段光线是一条带射程的细光束。蓝图式，字多排在图解下方。

/** 族默认值：文字区压在图解下方，字号略小，浮尘少一些。 */
private val OPTICS_REGION = Region(0.5, 0.74, 0.72, 0.3)
private val OPTICS_MOTES = LUMIERE_MOTES.copy(count = 180)
private val OPTICS_FOG = LUMIERE_FOG.copy(density = 0.9, tyndallBase = 0.2, ambient = 0.02)

/** 光轴（画面比例）。 */
private const val OPTICS_AXIS = 0.4

/**
 * 从 (ax, ay) 到 (bx, by)（画面比例）的一段光线：细光束，射程正好到 b；
 * [open] 为真时不给射程，一直延伸。
 */
private fun opticsRay(
    aspect: Double,
    ax: Double,
    ay: Double,
    bx: Double,
    by: Double,
    intensity: Double = 0.9,
    width: Double = 0.008,
    spread: Double = 0.004,
    open: Boolean = false
): BeamSpec {
    val dx = (bx - ax) * aspect
    val dy = by - ay
    return BeamSpec(
        x = ax,
        y = ay,
        angle = atan2(dy, dx),
        spread = spread,
        width = width,
        length = 3.0,
        softness = 0.6,
        intensity = intensity,
        streaks = 0.1,
        streakFreq = 3.0,
        streakSpeed = 0.05,
        core = 0.8,
        sway = null,
        reach = if (open) 0.0 else sqrt(dx * dx + dy * dy) + 0.02
    )
}

/** 会聚（n）：平行光经凸透镜会聚到焦点。 */
val opticsConvex = profile(
    kind = "optics-convex",
    label = "会聚",
    family = "optics",
    mood = Mood.NEUTRAL,
    light = { aspect ->
        LightRig(
            beams = listOf(0.3, 0.4, 0.5).flatMap { y ->
                listOf(
                    opticsRay(aspect, -0.02, y, 0.42, y),
                    opticsRay(aspect, 0.42, y, 0.7, OPTICS_AXIS, open = true)
                )
            },
            fog = OPTICS_FOG,
            glare = GlareSpec(x = 0.7, y = OPTICS_AXIS, radius = 0.05, intensity = 0.9, streak = 0.6)
        )
    },
    motes = OPTICS_MOTES,
    region = OPTICS_REGION,
    heroSize = 0.075,
    typography = Typography.HORIZONTAL,
    decay = DecaySpec(1.0, 1.0)
)

/** 暗箱（q）：一道光经小孔穿进暗箱（过孔会聚再散开），背面是倒立的像。 */
val opticsPinhole = profile(
    kind = "optics-pinhole",
    label = "暗箱",
    family = "optics",
    mood = Mood.QUIET,
    light = { aspect ->
        val distance = (0.45 + 0.02) * aspect
        LightRig(
            beams = listOf(
                BeamSpec(
                    x = -0.02,
                    y = OPTICS_AXIS,
                    angle = 0.0,
                    spread = -atan(0.15 / distance),
                    width = 0.3,
                    length = 3.0,
                    softness = 0.4,
                    intensity = 0.8,
                    streaks = 0.3,
                    streakFreq = 6.0,
                    streakSpeed = 0.05,
                    core = 0.3,
                    reach = distance + 0.3
                )
            ),
            fog = OPTICS_FOG,
            glare = GlareSpec(x = 0.45, y = OPTICS_AXIS, radius = 0.03, intensity = 1.0, streak = 0.3)
        )
    },
    motes = OPTICS_MOTES,
    region = Region(0.2, 0.52, 0.3, 0.7),
    heroSize = 0.07,
    typography = Typography.VERTICAL,
    decay = DecaySpec(0.6, 1.6)
)

val OPTICS_PROFILES: List<LumiereProfile> = listOf(opticsConvex, opticsPinhole)
