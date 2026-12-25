/*
 * Adapted from Folia (https://github.com/chthollyphile/folia-major),
 * src/components/visualizer/lumiere/catalog.ts and rigs/zenith.ts (TypeScript / PixiJS).
 * Copyright (c) 2026 chthollyphile and Folia contributors.
 * Licensed under the GNU Affero General Public License v3.0 (AGPL-3.0).
 * See THIRD_PARTY_NOTICES.md and licenses/Folia-AGPL-3.0.txt.
 *
 * Ported to Kotlin/Android for kk player; 核心精简版：每族 2–4 个光位，
 * 不含线稿、星空开场、十字爆闪与背景歌词碎片。
 */

package com.ran.kk_music_player.ui.lumiere

import kotlin.math.abs

/** 各族的画面，一句话。 */
val LUMIERE_FAMILY_LABELS: Map<String, String> = mapOf(
    "zenith" to "天光",
    "lattice" to "窗隙",
    "prism" to "棱镜",
    "caustic" to "焦散",
    "optics" to "光路",
    "wave" to "衍射",
    "botany" to "叶脉",
    "astral" to "星象",
    "stage" to "追光",
    "motes" to "萤尘"
)

// ---------------------------------------------------------------------------------------------
// 天光族（顶光，参考图的主调）

/** 天井（n）：顶部单柱光，光内烟雾上升。参考图。 */
private val zenithShaft = profile(
    kind = "zenith-shaft",
    label = "天井",
    family = "zenith",
    mood = Mood.NEUTRAL,
    light = rig(
        listOf(
            shaft(),
            fan(),
            fan(
                spread = 0.55, length = 0.42, softness = 1.0, intensity = 0.16,
                streaks = 0.9, streakFreq = 40.0, streakSpeed = -0.03, core = 0.2, sway = null
            )
        )
    ),
    typography = Typography.CROSSED,
    decay = DecaySpec(1.0, 1.0)
)

/** 扇光（l）：顶部光源散出五道扇形放射细光束，缓慢张合。 */
private val zenithFan = profile(
    kind = "zenith-fan",
    label = "扇光",
    family = "zenith",
    mood = Mood.LOUD,
    light = rig(
        (-2..2).map { k ->
            shaft(
                angle = LUMIERE_DOWN + k * 0.24, spread = 0.035, width = 0.012, length = 0.9,
                intensity = 0.7 - abs(k) * 0.08, streaks = 0.4, streakFreq = 5.0,
                sway = Osc(0.05, 11.0, k * 0.1)
            )
        }
    ),
    typography = Typography.HORIZONTAL,
    decay = DecaySpec(1.2, 0.8)
)

/** 游光（q）：一道光柱左右大幅摆动，扫过字行。 */
private val zenithDrift = profile(
    kind = "zenith-drift",
    label = "游光",
    family = "zenith",
    mood = Mood.QUIET,
    light = rig(
        listOf(
            shaft(sway = Osc(0.2, 9.0, 0.0), intensity = 0.85),
            fan(intensity = 0.2, sway = Osc(0.2, 9.0, 0.0))
        ),
        fog = LUMIERE_FOG.copy(density = 0.9)
    ),
    typography = Typography.HORIZONTAL,
    decay = DecaySpec(0.7, 1.4),
    camera = CameraSpec(0.02, 0.01, 0.0)
)

/** 双柱（n）：两道平行顶光，字在两柱之间，光柱缓慢相向摆动。 */
private val zenithTwin = profile(
    kind = "zenith-twin",
    label = "双柱",
    family = "zenith",
    mood = Mood.NEUTRAL,
    light = rig(
        listOf(
            shaft(x = 0.33, spread = 0.06, sway = Osc(0.06, 12.0, 0.0)),
            shaft(x = 0.67, spread = 0.06, sway = Osc(0.06, 12.0, 0.5))
        ),
        glare = null
    ),
    typography = Typography.CROSSED,
    decay = DecaySpec(1.0, 1.0)
)

val ZENITH_PROFILES: List<LumiereProfile> = listOf(zenithShaft, zenithFan, zenithDrift, zenithTwin)

// ---------------------------------------------------------------------------------------------
// 光位目录：按文档的族序排列。

val LUMIERE_PROFILES: List<LumiereProfile> = buildList {
    addAll(ZENITH_PROFILES)
    addAll(LATTICE_PROFILES)
    addAll(PRISM_PROFILES)
    addAll(CAUSTIC_PROFILES)
    addAll(OPTICS_PROFILES)
    addAll(WAVE_PROFILES)
    addAll(BOTANY_PROFILES)
    addAll(ASTRAL_PROFILES)
    addAll(STAGE_PROFILES)
    addAll(MOTES_PROFILES)
}

private val PROFILES_BY_KIND: Map<String, LumiereProfile> = LUMIERE_PROFILES.associateBy { it.kind }

val LUMIERE_KINDS: List<String> = LUMIERE_PROFILES.map { it.kind }

/** 未知的 kind 退回天井。 */
fun profileOf(kind: String): LumiereProfile = PROFILES_BY_KIND[kind] ?: LUMIERE_PROFILES.first()
