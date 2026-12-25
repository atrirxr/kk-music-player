/*
 * Adapted from Folia (https://github.com/chthollyphile/folia-major),
 * src/components/visualizer/lumiere/program.ts, lumiereProgram.ts and lumiereTransitions.ts (TypeScript).
 * Copyright (c) 2026 chthollyphile and Folia contributors.
 * Licensed under the GNU Affero General Public License v3.0 (AGPL-3.0).
 * See THIRD_PARTY_NOTICES.md and licenses/Folia-AGPL-3.0.txt.
 *
 * Ported to Kotlin for kk player; 整首歌按「轨迹过渡」编成一个场景单元：
 * 段落只决定光位编排、运镜往返与段落转场，镜头与光位照常切块、选光位。
 */

package com.ran.kk_music_player.ui.lumiere

import com.ran.kk_music_player.ui.sonnet.SonnetLine
import com.ran.kk_music_player.ui.sonnet.SonnetMath
import com.ran.kk_music_player.ui.sonnet.computeRenderEndTime
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class LumiereLine(
    val sourceIndex: Int,
    val line: SonnetLine,
    /** 视觉上的结束时刻（不超过下一行开始）。 */
    val renderEndTime: Double
)

data class LumiereShot(
    val id: String,
    val kind: String,
    /** 覆盖的歌词行（全曲行序号）；间奏镜头为空。 */
    val lineIndices: List<Int>,
    val startTime: Double,
    val endTime: Double,
    val lyricEndTime: Double,
    val isBridge: Boolean,
    val paragraphIndex: Int
)

enum class LumiereTransitionKind { LIGHTS_OUT, FLARE_CUT, FOCUS_PULL }

data class LumiereTransition(val kind: LumiereTransitionKind, val startTime: Double, val endTime: Double)

data class LumiereParagraph(
    val id: String,
    val index: Int,
    val kind: SonnetMath.ParagraphKind,
    val startTime: Double,
    val endTime: Double,
    val lyricEndTime: Double,
    val lineIndices: List<Int>,
    val transitionOut: LumiereTransition?,
    /** 这个单元是段落的开头（与上一段唱完之间有明显空隙）。 */
    val opening: Boolean
)

data class LumiereProgram(
    val seed: String,
    /** 没有歌词，整首都是间奏镜头。 */
    val instrumental: Boolean,
    /** 整个程序覆盖 [0, duration]。 */
    val duration: Double,
    /** 最后一行唱完的时刻；纯音乐为 0。 */
    val lyricEndTime: Double,
    val lines: List<LumiereLine>,
    val shots: List<LumiereShot>,
    val paragraphs: List<LumiereParagraph>
) {
    fun paragraphIndexAt(time: Double): Int {
        for (index in paragraphs.indices.reversed()) {
            if (time >= paragraphs[index].startTime) return index
        }
        return 0
    }

    fun shotIndexAt(time: Double): Int {
        var index = 0
        for (i in shots.indices) if (shots[i].startTime <= time) index = i
        return index
    }

    /** 当前行（与商籁一致：最近一行已开始；唱完之前才算「当前」）。 */
    private fun activeLineAt(time: Double): SonnetLine? {
        var current: SonnetLine? = null
        for (compiled in lines) {
            if (time >= compiled.line.startTime) current = compiled.line else break
        }
        return current
    }

    fun activeTranslationAt(time: Double, fallbackOriginal: Boolean = false): String? {
        val line = activeLineAt(time) ?: return null
        if (time > line.endTime) return null
        line.translation?.takeIf { it.isNotBlank() }?.let { return it }
        line.romanization?.takeIf { it.isNotBlank() }?.let { return it }
        if (!fallbackOriginal) return null
        val text = line.text.trim()
        if (text.isEmpty() || text == "......") return null
        return text
    }
}

/** 段落转场：熄灯、闪白、拉焦。 */
object LumiereTransitions {
    /** 段落边界处的转场时长；gap 为两段之间的空隙（下一段开始 − 这一段最后一行唱完）。 */
    fun duration(kind: LumiereTransitionKind, gap: Double): Double = when (kind) {
        LumiereTransitionKind.FOCUS_PULL -> min(0.6, max(0.35, if (gap > 0) gap * 0.5 else 0.45))
        else -> min(1.1, max(0.5, if (gap > 0) gap * 0.6 else 0.8))
    }

    private fun enterClamp(kind: LumiereTransitionKind): Pair<Double, Double> = when (kind) {
        LumiereTransitionKind.FOCUS_PULL -> 0.3 to 0.6
        else -> 0.4 to 0.9
    }

    /** 选转场：不与上一次选的相同，按 (seed, 段落序号) 散列确定。 */
    fun choose(seed: String, paragraphIndex: Int, previous: LumiereTransitionKind?): LumiereTransitionKind {
        val choices = LumiereTransitionKind.values().filter { it != previous }
        val hash = SonnetMath.fnvHash("$seed:$paragraphIndex:transition")
        return choices[(hash.toLong() and 0xffffffffL).mod(choices.size.toLong()).toInt()]
    }

    /** 进入阶段的时长：上一段转场窗口的长度钳在转场的 enterClamp 里。 */
    fun enterDuration(transition: LumiereTransition): Double {
        val (low, high) = enterClamp(transition.kind)
        return max(low, min(high, transition.endTime - transition.startTime))
    }

    /**
     * 段落边界处的整体包络（单场景单元用）：[intensity] 是光与字的整体亮度，[flash] 是闪白的白场，
     * [scale] 是轻微放大。离开边界越远越接近常态。
     */
    data class Envelope(val intensity: Double, val flash: Double, val scale: Double)

    fun envelope(transition: LumiereTransition, time: Double): Envelope {
        val near = when {
            time < transition.startTime -> return Envelope(1.0, 0.0, 1.0)
            time <= transition.endTime -> LumiereLight.smooth(
                (time - transition.startTime) / max(transition.endTime - transition.startTime, 1e-3)
            )
            else -> {
                val progress = (time - transition.endTime) / max(enterDuration(transition), 1e-3)
                if (progress >= 1.0) return Envelope(1.0, 0.0, 1.0)
                1.0 - LumiereLight.smooth(progress)
            }
        }
        return when (transition.kind) {
            LumiereTransitionKind.LIGHTS_OUT -> Envelope(1.0 - near, 0.0, 1.0)
            LumiereTransitionKind.FLARE_CUT -> Envelope(1.0, 0.5 * near * near, 1.0 + 0.03 * near)
            LumiereTransitionKind.FOCUS_PULL -> Envelope(1.0 - 0.65 * near, 0.0, 1.0 + 0.015 * near)
        }
    }
}

object LumiereProgramCompiler {
    /** 一个镜头最长多少秒（两行合成一个镜头时的上限）。 */
    private const val MAX_SHOT_DURATION = 7.0

    /** 一个镜头最多几行。 */
    private const val MAX_LINES_PER_SHOT = 2

    /** 一行本身长于这么多秒就单独成镜头。 */
    private const val LONG_LINE = 3.6

    /** 行与行之间空隙超过这么多秒出间奏镜头。 */
    private const val BRIDGE_GAP = 4.0

    /** 最近用过的几个光位不马上再用。 */
    private const val RECENT = 3

    /** 间奏镜头偏向的族。 */
    private val BRIDGE_FAMILIES = setOf("motes", "astral", "zenith")

    /** 与上一段之间空隙超过这么多秒，才重新播放开场。 */
    private const val REOPEN_GAP = 2.5

    private const val INSTRUMENTAL_DURATION = 480.0
    private const val INSTRUMENTAL_PARAGRAPH = 32.0
    private const val BRIDGE_SHOT = 10.0

    /** 间奏镜头长于这么多秒就切成几个（一个光位挂太久会显得停住）。 */
    private const val BRIDGE_SPLIT = 16.0

    private val MOODS_BY_KIND: Map<SonnetMath.ParagraphKind, List<Mood>?> = mapOf(
        SonnetMath.ParagraphKind.CHORUS to listOf(Mood.LOUD, Mood.NEUTRAL),
        SonnetMath.ParagraphKind.LIFT to listOf(Mood.LOUD, Mood.NEUTRAL),
        SonnetMath.ParagraphKind.VERSE to listOf(Mood.QUIET, Mood.NEUTRAL),
        SonnetMath.ParagraphKind.BREATH to listOf(Mood.QUIET, Mood.NEUTRAL),
        SonnetMath.ParagraphKind.OUTRO to listOf(Mood.QUIET),
        SonnetMath.ParagraphKind.BREAK to null
    )

    private class Chain(val recent: MutableList<String> = ArrayList(), var family: String? = null)

    private data class PlannedShot(
        val lines: List<LumiereLine>,
        val startTime: Double,
        val endTime: Double,
        val lyricEndTime: Double,
        val isBridge: Boolean
    )

    private data class ParagraphPlan(
        val lines: List<LumiereLine>,
        val kind: SonnetMath.ParagraphKind,
        val startTime: Double,
        val endTime: Double,
        val lyricEndTime: Double
    )

    private fun median(values: List<Double>): Double {
        if (values.isEmpty()) return 0.5
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 0) (sorted[mid - 1] + sorted[mid]) / 2.0 else sorted[mid]
    }

    private fun paragraphGapThreshold(lines: List<LumiereLine>): Double {
        val gaps = lines.drop(1).mapIndexed { i, line ->
            line.line.startTime - min(lines[i].renderEndTime, line.line.startTime)
        }.filter { it > 0 }
        return max(1.25, min(3.5, median(gaps) * 2.5))
    }

    private fun splitOversized(draft: List<LumiereLine>): List<List<LumiereLine>> {
        val out = ArrayList<List<LumiereLine>>()
        var remaining = draft
        var guard = 0
        while (remaining.size > 6 || (remaining.size > 1 && (remaining.last().renderEndTime - remaining.first().line.startTime) > 18.0)) {
            if (guard++ > 1000) break
            var bestIdx = min(4, remaining.size - 1)
            var bestGap = Double.NEGATIVE_INFINITY
            for (i in 2 until remaining.size - 1) {
                val gap = remaining[i].line.startTime - remaining[i - 1].renderEndTime
                if (!gap.isNaN() && gap > bestGap) {
                    bestGap = gap
                    bestIdx = i
                }
            }
            val splitIndex = max(1, bestIdx)
            out.add(remaining.subList(0, splitIndex))
            remaining = remaining.subList(splitIndex, remaining.size)
        }
        if (remaining.isNotEmpty()) out.add(remaining)
        return out
    }

    private fun classify(lines: List<LumiereLine>, index: Int, total: Int): SonnetMath.ParagraphKind {
        if (lines.any { it.line.isChorus }) return SonnetMath.ParagraphKind.CHORUS
        if (index == total - 1) return SonnetMath.ParagraphKind.OUTRO
        val duration = lines.last().renderEndTime - lines.first().line.startTime
        val charCount = lines.sumOf { it.line.text.count { c -> !c.isWhitespace() } }
        val punctCount = lines.sumOf { line -> line.line.text.count { c -> c in "!?！？…" } }
        if (duration <= 3.5 || charCount <= 4) return SonnetMath.ParagraphKind.BREATH
        if (punctCount >= 2 || charCount / max(duration, 1.0) > 5.0) return SonnetMath.ParagraphKind.LIFT
        return SonnetMath.ParagraphKind.VERSE
    }

    /** 切块：短行两两合成一个镜头（不超过时长上限），长行单独成镜头。 */
    private fun groupLines(lines: List<LumiereLine>): List<List<LumiereLine>> {
        val groups = ArrayList<MutableList<LumiereLine>>()
        for (line in lines) {
            val duration = line.renderEndTime - line.line.startTime
            val last = groups.lastOrNull()
            val lastStart = last?.first()?.line?.startTime ?: 0.0
            val lastLong = if (last != null) {
                last.size == 1 && (last[0].renderEndTime - lastStart) >= LONG_LINE
            } else true
            if (last != null && !lastLong && duration < LONG_LINE && last.size < MAX_LINES_PER_SHOT &&
                line.renderEndTime - lastStart <= MAX_SHOT_DURATION
            ) {
                last.add(line)
            } else {
                groups.add(arrayListOf(line))
            }
        }
        return groups
    }

    /**
     * 镜头的时间：每个镜头从它的第一行开始（段首镜头从段落开始），到下一个镜头开始为止；
     * 行后的空隙超过 BRIDGE_GAP 时，镜头在行唱完后 0.6 秒收住，空隙交给间奏镜头。
     */
    private fun planShots(lines: List<LumiereLine>, paragraphStart: Double, paragraphEnd: Double): List<PlannedShot> {
        val groups = groupLines(lines)
        val shots = ArrayList<PlannedShot>()
        groups.forEachIndexed { index, group ->
            val start = if (index == 0) min(paragraphStart, group.first().line.startTime) else group.first().line.startTime
            val lyricEnd = group.maxOf { it.renderEndTime }
            val nextStart = groups.getOrNull(index + 1)?.first()?.line?.startTime ?: paragraphEnd
            if (nextStart - lyricEnd >= BRIDGE_GAP) {
                val end = lyricEnd + 0.6
                shots.add(PlannedShot(group, start, end, lyricEnd, false))
                shots.add(PlannedShot(emptyList(), end, nextStart, nextStart, true))
            } else {
                shots.add(PlannedShot(group, start, max(nextStart, lyricEnd), min(lyricEnd, nextStart), false))
            }
        }
        if (groups.isEmpty() && paragraphEnd > paragraphStart) {
            shots.add(PlannedShot(emptyList(), paragraphStart, paragraphEnd, paragraphEnd, true))
        }
        return shots
    }

    /** 把过长的间奏镜头等分成约 BRIDGE_SHOT 秒的几段。 */
    private fun splitLongBridges(shots: List<PlannedShot>): List<PlannedShot> = shots.flatMap { shot ->
        val length = shot.endTime - shot.startTime
        if (!shot.isBridge || length <= BRIDGE_SPLIT) {
            listOf(shot)
        } else {
            val count = max(2, Math.round(length / BRIDGE_SHOT).toInt())
            (0 until count).map { index ->
                PlannedShot(
                    lines = emptyList(),
                    startTime = shot.startTime + (length * index) / count,
                    endTime = if (index == count - 1) shot.endTime else shot.startTime + (length * (index + 1)) / count,
                    lyricEndTime = shot.endTime,
                    isBridge = true
                )
            }
        }
    }

    /** 选光位：全部光位 → 间奏限定族 → mood → 避开最近用过的与上一个的族，每一步筛空了就退回上一步。 */
    private fun castShot(
        seed: String,
        paragraphIndex: Int,
        shotIndex: Int,
        kind: SonnetMath.ParagraphKind,
        isBridge: Boolean,
        chain: Chain
    ): String {
        var candidates: List<String> = LUMIERE_KINDS
        fun narrow(keep: (String) -> Boolean, atLeast: Int = 1) {
            val next = candidates.filter(keep)
            if (next.size >= atLeast) candidates = next
        }
        if (isBridge) narrow({ kind -> BRIDGE_FAMILIES.contains(profileOf(kind).family) && profileOf(kind).mood != Mood.LOUD })
        MOODS_BY_KIND[kind]?.let { moods -> narrow({ moods.contains(profileOf(it).mood) }) }
        narrow({ !chain.recent.contains(it) })
        chain.family?.let { family -> narrow({ profileOf(it).family != family }, 3) }
        val random = SonnetMath.Mulberry32(SonnetMath.fnvHash("$seed:$paragraphIndex:$shotIndex:cast"))
        return candidates[(random.next() * candidates.size).toInt().coerceIn(0, candidates.lastIndex)]
    }

    private fun advanceChain(chain: Chain, kind: String) {
        chain.recent.add(kind)
        while (chain.recent.size > RECENT) chain.recent.removeAt(0)
        chain.family = profileOf(kind).family
    }

    private fun planLyricParagraphs(lines: List<LumiereLine>, duration: Double): Pair<List<ParagraphPlan>, Double> {
        val gapThreshold = paragraphGapThreshold(lines)
        val drafts = ArrayList<List<LumiereLine>>()
        var current = ArrayList<LumiereLine>()
        lines.forEachIndexed { i, line ->
            val previous = lines.getOrNull(i - 1)
            val gap = if (previous != null) line.line.startTime - previous.renderEndTime else 0.0
            if (previous != null && gap >= gapThreshold && current.isNotEmpty()) {
                drafts.addAll(splitOversized(current))
                current = ArrayList()
            }
            current.add(line)
        }
        if (current.isNotEmpty()) drafts.addAll(splitOversized(current))

        val lyricEndTime = lines.maxOf { it.renderEndTime }
        val programEnd = max(lyricEndTime, duration)
        val firstStart = lines.first().line.startTime
        val plans = ArrayList<ParagraphPlan>()
        // 前奏够长时单独成一个间奏段：前奏里有光，第一句不再从全黑开始。
        val intro = firstStart >= BRIDGE_GAP
        if (intro) {
            plans.add(ParagraphPlan(emptyList(), SonnetMath.ParagraphKind.BREAK, 0.0, firstStart, firstStart))
        }
        drafts.forEachIndexed { index, draft ->
            val next = drafts.getOrNull(index + 1)
            plans.add(
                ParagraphPlan(
                    lines = draft,
                    kind = classify(draft, index, drafts.size),
                    startTime = if (index == 0 && !intro) min(0.0, firstStart) else draft.first().line.startTime,
                    endTime = next?.first()?.line?.startTime ?: programEnd,
                    lyricEndTime = draft.last().renderEndTime
                )
            )
        }
        return plans to lyricEndTime
    }

    private fun planInstrumentalParagraphs(duration: Double): List<ParagraphPlan> {
        val count = max(1, Math.round(duration / INSTRUMENTAL_PARAGRAPH).toInt())
        return (0 until count).map { index ->
            val startTime = (duration * index) / count
            val endTime = if (index == count - 1) duration else (duration * (index + 1)) / count
            ParagraphPlan(emptyList(), SonnetMath.ParagraphKind.BREAK, startTime, endTime, endTime)
        }
    }

    /**
     * 编译整首歌。lines 是统一歌词（按时间排序）。纯函数：同样的输入得到逐字段相同的程序。
     * [durationSec] 为歌曲总时长：有歌词时最后一段延伸到这里，没有歌词时按它铺纯间奏的程序。
     */
    fun compile(lines: List<SonnetLine>, seed: String, durationSec: Double): LumiereProgram {
        val sorted = lines.filter { it.text.isNotBlank() }.sortedBy { it.startTime }
        val instrumental = sorted.isEmpty()
        val compiled = sorted.mapIndexed { index, line ->
            LumiereLine(
                sourceIndex = index,
                line = line,
                renderEndTime = max(
                    line.startTime,
                    min(computeRenderEndTime(line), sorted.getOrNull(index + 1)?.startTime ?: Double.POSITIVE_INFINITY)
                )
            )
        }
        val instrumentalDuration = if (durationSec > 0) durationSec else INSTRUMENTAL_DURATION
        val (plans, lyricEndTime) = if (instrumental) {
            planInstrumentalParagraphs(instrumentalDuration) to 0.0
        } else {
            planLyricParagraphs(compiled, durationSec)
        }

        val chain = Chain()
        var previousTransition: LumiereTransitionKind? = null
        val shots = ArrayList<LumiereShot>()
        val paragraphs = plans.mapIndexed { index, plan ->
            val planned = splitLongBridges(planShots(plan.lines, plan.startTime, plan.endTime))
            planned.forEachIndexed { shotIndex, shot ->
                val kind = castShot(seed, index, shotIndex, plan.kind, shot.isBridge, chain)
                advanceChain(chain, kind)
                shots.add(
                    LumiereShot(
                        id = "p$index-lu$shotIndex",
                        kind = kind,
                        lineIndices = shot.lines.map { it.sourceIndex },
                        startTime = shot.startTime,
                        endTime = shot.endTime,
                        lyricEndTime = shot.lyricEndTime,
                        isBridge = shot.isBridge,
                        paragraphIndex = index
                    )
                )
            }

            val next = plans.getOrNull(index + 1)
            val transitionOut = if (next != null) {
                val gap = next.startTime - plan.lyricEndTime
                val kind = LumiereTransitions.choose(seed, index, previousTransition)
                previousTransition = kind
                LumiereTransition(
                    kind = kind,
                    startTime = max(plan.startTime, plan.endTime - LumiereTransitions.duration(kind, gap)),
                    endTime = plan.endTime
                )
            } else null

            val previous = plans.getOrNull(index - 1)
            LumiereParagraph(
                id = "lumiere-p$index",
                index = index,
                kind = plan.kind,
                startTime = plan.startTime,
                endTime = plan.endTime,
                lyricEndTime = plan.lyricEndTime,
                lineIndices = plan.lines.map { it.sourceIndex },
                transitionOut = transitionOut,
                opening = previous == null || plan.startTime - previous.lyricEndTime >= REOPEN_GAP
            )
        }

        return LumiereProgram(
            seed = seed,
            instrumental = instrumental,
            duration = if (instrumental) instrumentalDuration else max(lyricEndTime, durationSec),
            lyricEndTime = lyricEndTime,
            lines = compiled,
            shots = shots,
            paragraphs = paragraphs
        )
    }
}
