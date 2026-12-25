/*
 * Adapted from Folia (https://github.com/chthollyphile/folia-major),
 * src/components/visualizer/lumiere/text/ (lyricWindow.ts, windowGeometry.ts, windowSlots.ts,
 * windowTiming.ts, lineClearance.ts, windowProtection.ts, wordStyle.ts, lineWrap.ts, reveal.ts).
 * Copyright (c) 2026 chthollyphile and Folia contributors.
 * Licensed under the GNU Affero General Public License v3.0 (AGPL-3.0).
 * See THIRD_PARTY_NOTICES.md and licenses/Folia-AGPL-3.0.txt.
 *
 * Ported to Kotlin/Android Canvas for kk player; 核心精简版：
 * 局部平铺窗口（当前行附近几行）、三种排版（横排 / 竖排 / 纵横交错）、逐字点亮、受光变亮、
 * 光晕与四芒闪点、崩解与聚拢、当前行保护框；不含径迹（云室粒子轨迹）。
 */

package com.ran.kk_music_player.ui.lumiere

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import com.ran.kk_music_player.ui.sonnet.SonnetLine
import com.ran.kk_music_player.ui.sonnet.SonnetMath
import com.ran.kk_music_player.ui.sonnet.buildLineGraphemeTimeline
import com.ran.kk_music_player.ui.sonnet.splitGraphemes
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// ---------------------------------------------------------------------------------------------
// 时间与缓动（windowTiming.ts）

internal object LumiereTiming {
    /** 换行：从新一行开始前 LEAD 秒起，各行依次用 SLIDE 秒滑到新位置。 */
    const val LEAD = 1.2
    const val SLIDE = 1.5

    /** 各行按落到的新位置错开起步（离场的先走）。 */
    private val SLIDE_LAG = doubleArrayOf(0.0, 0.15, 0.3, 0.5, 0.6)
    const val MAX_LAG = 0.6

    /** 每行的持续漂移：恒定速度（高度单位 / 秒）范围、绕行幅度（高度单位）。 */
    val DRIFT_SPEED = 0.013 to 0.022
    const val ORBIT = 0.03

    /** 逐字点亮的最短渐变时长。 */
    const val LIGHT_UP = 0.3

    /** 未唱的行从开始滑动前多久开始聚拢、聚拢多久。 */
    const val GATHER_LEAD = 1.6
    const val GATHER = 1.8

    /** 崩解到多远开始淡出、多远完全看不见（以字号为单位）。 */
    const val DISSOLVE_FROM = 1.0
    const val DISSOLVE_SPAN = 2.0

    fun clamp01(value: Double): Double = min(1.0, max(0.0, value))

    fun smooth(value: Double): Double {
        val t = clamp01(value)
        return t * t * (3.0 - 2.0 * t)
    }

    fun easeInOutCubic(value: Double): Double {
        val t = clamp01(value)
        return if (t < 0.5) 4.0 * t * t * t else 1.0 - Math.pow(-2.0 * t + 2.0, 3.0) / 2.0
    }

    /** 换位用更柔的正弦缓动。 */
    fun easeInOutSine(value: Double): Double = (1.0 - cos(PI * clamp01(value))) / 2.0

    fun lerp(a: Double, b: Double, k: Double): Double = a + (b - a) * k

    /** 时刻 t 的当前行序号（-1 = 第一行之前）与滑动的线性进度。 */
    fun resolveCursor(startTimes: DoubleArray, time: Double): Int {
        var current = -1
        for (i in startTimes.indices) {
            if (startTimes[i] - LEAD <= time) current = i else break
        }
        return current
    }

    /** 某一行在这次换行里的滑动进度：按它落到的新位置（relative）错开起步。 */
    fun resolveLinePhase(startTimes: DoubleArray, current: Int, relative: Int, time: Double): Double {
        if (current < 0) return 1.0
        val start = startTimes[current] - LEAD + SLIDE_LAG[max(-2, min(2, relative)) + 2]
        return clamp01((time - start) / SLIDE)
    }

    fun resolveLineStart(startTimes: DoubleArray, current: Int, relative: Int): Double {
        if (current < 0) return Double.NEGATIVE_INFINITY
        return startTimes[current] - LEAD + SLIDE_LAG[max(-2, min(2, relative)) + 2]
    }

    /** 崩解的漂离量（以字号为单位）：字点亮 delay 秒之后开始，按 age^1.5 缓慢加速。 */
    fun decayAmount(decay: DecaySpec, litAt: Double, time: Double): Double {
        val age = time - litAt - decay.delay
        return if (age > 0) decay.strength * 0.08 * Math.pow(age, 1.5) else 0.0
    }

    /** 逐字点亮的进度：0 = 还没唱到，1 = 已唱完。 */
    fun glyphProgress(start: Double, end: Double, time: Double): Double =
        clamp01((time - start) / max(end - start, 0.08))

    /** 点亮瞬间的闪点：attack 秒平滑升起，之后按 decay 秒指数衰减。 */
    fun flashEnvelope(start: Double, time: Double, decay: Double = 0.5, attack: Double = 0.15): Double {
        val age = time - start
        if (age <= 0) return 0.0
        if (age < attack) {
            val t = age / attack
            return t * t * (3.0 - 2.0 * t)
        }
        return exp(-(age - attack) / decay)
    }
}

// ---------------------------------------------------------------------------------------------
// 几何类型（windowTypes.ts / windowSlots.ts / lineClearance.ts）

internal data class LumierePoint(val x: Double, val y: Double)

internal data class LumiereSlot(
    val dx: Double,
    val dy: Double,
    val scale: Double,
    val alpha: Double,
    val orient: Double,
    val rotation: Double,
    val wrap: Double
)

internal data class LumiereMove(val toOrient: Double, val toWrap: Double, val phase: Double, val fly: Boolean)

internal data class LumiereLineTransform(
    val current: Int,
    val x: Double,
    val y: Double,
    val scale: Double,
    val rotation: Double,
    val alpha: Double,
    val wrap: Double,
    val orient: Double,
    val phase: Double,
    val fly: Boolean,
    val slideStart: Double,
    val restOrient: Double,
    val restWrap: Double,
    val moves: List<LumiereMove>
)

/** 一行在某种朝向、某种折法下的排版。 */
internal class FlowVariant(
    val points: List<LumierePoint>,
    val spots: List<LumierePoint>,
    /** 沿行方向的长度与垂直于行方向的厚度（逻辑像素，未缩放）。 */
    val along: Double,
    val across: Double,
    val lines: Int,
    val inkWidth: Double,
    val inkHeight: Double
)

private class GlyphFlight(
    val delay: Double,
    val duration: Double,
    val c1x: Double,
    val c1y: Double,
    val c2x: Double,
    val c2y: Double,
    val spin: Double,
    val wobble: Double
)

private class LineView(
    val index: Int,
    val line: SonnetLine,
    val chars: List<String>,
    val startTimes: DoubleArray,
    val endTimes: DoubleArray,
    /** 每个字的字号倍率、错落（逻辑像素）与竖排是否直立。 */
    val glyphScale: DoubleArray,
    val glyphJag: DoubleArray,
    val upright: BooleanArray,
    val blank: BooleanArray,
    val scatterX: DoubleArray,
    val scatterY: DoubleArray,
    val driftX: DoubleArray,
    val driftY: DoubleArray,
    val driftSpeed: DoubleArray,
    val driftSpin: DoubleArray,
    val phase: DoubleArray,
    val flights: List<GlyphFlight>,
    /** [朝向 0 横 / 1 竖][0 单行 / 1 折行]。 */
    val flow: Array<Array<FlowVariant>>,
    val jitter: Double,
    val vx: Double,
    val vy: Double,
    val motionPhase: Double,
    val placements: Map<Int, LumiereSlot>
)

/** 当前行的保护框：非当前行的字落进去就压暗。 */
private class ProtectBox {
    var line: Int = -1
    var x: Double = 0.0
    var y: Double = 0.0
    var cos: Double = 1.0
    var sin: Double = 0.0
    var halfW: Double = 0.0
    var halfH: Double = 0.0
    var margin: Double = 1.0
    var weight: Double = 0.0
}

private object LineClearance {
    /** 软绝对值的圆角（高度单位）。 */
    private const val AWAY_SOFTNESS = 0.005

    /** 当前行漂移绕的小圆半径（高度单位）。 */
    const val HOLD = 0.018

    /** 保护框里非当前行的字最暗压到原来的多少。 */
    const val PROTECT_FLOOR = 0.4

    /** 保护框外扩的渐变边宽（以当前行的字号为单位）。 */
    const val PROTECT_MARGIN = 0.5

    private fun softAbs(a: Double): Double =
        kotlin.math.sqrt(a * a + AWAY_SOFTNESS * AWAY_SOFTNESS) - AWAY_SOFTNESS

    /** 邻行一条轴上的漂移：朝当前行的那一份平滑地翻成背离。 */
    fun awayDrift(drift: Double, away: Double): Double {
        if (away == 0.0) return drift
        val sign = if (away > 0) 1.0 else -1.0
        val along = drift * sign
        return drift + abs(away) * (softAbs(along) - along) * sign
    }

    /** 当前行的匀速漂移：起步沿自己的方向，随即拐进半径 HOLD 的圆。 */
    fun heldDrift(vx: Double, vy: Double, age: Double, axis: Int): Double {
        val speed = kotlin.math.sqrt(vx * vx + vy * vy)
        if (speed < 1e-9) return 0.0
        val phi = (speed * age) / HOLD
        val along = HOLD * sin(phi)
        val turn = HOLD * (1.0 - cos(phi))
        val ux = vx / speed
        val uy = vy / speed
        return if (axis == 0) along * ux - turn * uy else along * uy + turn * ux
    }

    fun protectionAt(boxes: List<ProtectBox>, line: Int, x: Double, y: Double, half: Double): Double {
        var protect = 0.0
        for (box in boxes) {
            if (box.line == line || box.weight <= 0.0) continue
            val dx = x - box.x
            val dy = y - box.y
            val u = abs(dx * box.cos + dy * box.sin) - box.halfW - half
            val v = abs(dy * box.cos - dx * box.sin) - box.halfH - half
            val outside = if (u > 0 && v > 0) kotlin.math.sqrt(u * u + v * v) else max(u, max(v, 0.0))
            protect += box.weight * (1.0 - LumiereTiming.smooth(outside / box.margin))
        }
        return min(1.0, protect)
    }

    fun protectedAlpha(protect: Double): Double = 1.0 - (1.0 - PROTECT_FLOOR) * protect
}

/** 画框（放字的范围，高度单位）。 */
internal class FrameBand(val left: Double, val right: Double, val top: Double, val bottom: Double)

internal fun frameBand(width: Float, height: Float): FrameBand {
    val padX = max(30.0, width * 0.065)
    val padY = max(30.0, height * 0.085)
    val left = padX / height + 0.04
    val top = padY / height + 0.035
    return FrameBand(
        left = left,
        right = width / height - left,
        top = top,
        // 底部给共享字幕（小歌词）让出 0.2 高度。
        bottom = max(top + 0.2, 1.0 - 0.2)
    )
}

private const val SINGLE_MIN_FIT = 0.8
private const val ROW_PITCH = 1.6
private const val COLUMN_PITCH = 1.6

private fun fitScale(along: Double, budget: Double, scale: Double): Double =
    min(1.0, budget / max(scale * along, 1e-6))

private fun shouldWrap(flow: Array<FlowVariant>, budget: Double, scale: Double): Boolean =
    flow[1].lines > 1 && scale * flow[0].along * SINGLE_MIN_FIT > budget

private fun clampInto(center: Double, extent: Double, lo: Double, hi: Double): Double {
    if (extent >= hi - lo) return (lo + hi) / 2.0
    return min(hi - extent / 2.0, max(lo + extent / 2.0, center))
}

/** 纵横交错时邻行与当前行之间至少留的空隙（以字号为单位）。 */
private const val CROSSED_CLEARANCE = 0.5

private fun stackX(kind: Typography): Double = if (kind == Typography.VERTICAL) 1.0 else 0.0

private fun awayOf(index: Int, c: Int, kind: Typography): Double =
    (if (index == c) 0.0 else if (index < c) -1.0 else 1.0) * (if (kind == Typography.VERTICAL) -1.0 else 1.0)

private fun sameSlot(a: LumiereSlot, b: LumiereSlot): Boolean =
    a.dx == b.dx && a.dy == b.dy && a.scale == b.scale && a.alpha == b.alpha &&
        a.orient == b.orient && a.rotation == b.rotation && a.wrap == b.wrap

/** 固定槽位里邻行与当前行之间的空隙（以字号为单位）。 */
private val STACK_GAP_VERTICAL = doubleArrayOf(0.95, 0.88, 0.78, 0.7)
private val STACK_GAP_HORIZONTAL = doubleArrayOf(0.93, 0.735, 0.56, 0.56)

private fun fixedSlot(
    typography: Typography,
    relative: Int,
    region: Region,
    fontH: Double,
    nextAlpha: Double,
    across: (offset: Int, scale: Double) -> Double
): LumiereSlot {
    fun slot(dx: Double, dy: Double, scale: Double, alpha: Double, orient: Double) =
        LumiereSlot(dx, dy, scale, alpha, orient, 0.0, 0.0)
    val vertical = typography == Typography.VERTICAL
    val orient = if (vertical) 1.0 else 0.0
    if (relative == 0) return slot(0.0, 0.0, 1.0, 1.0, orient)
    val previous = relative < 0
    val far = abs(relative) > 1
    val nearScale = if (vertical) 0.58 else 0.52
    val scale = if (far) (if (vertical) 0.48 else 0.44) else nearScale
    val gap = if (vertical) STACK_GAP_VERTICAL else STACK_GAP_HORIZONTAL
    val sign = if (previous) -1.0 else 1.0
    var offset = across(0, 1.0) / 2.0 + (if (previous) gap[0] else gap[1]) * fontH
    if (far) offset += across(sign.toInt(), nearScale) + (if (previous) gap[2] else gap[3]) * fontH
    offset += across(relative, scale) / 2.0
    val alpha = if (previous) (if (far) 0.0 else 0.9) else (if (far) 0.0 else nextAlpha)
    return if (vertical) {
        // 竖排从右往左读：上一行在右、下一行在左。
        slot(-sign * offset, sign * (if (far) 0.07 else 0.03), scale, alpha, orient)
    } else {
        slot(sign * region.w * (if (far) 0.24 else 0.16), sign * offset, scale, alpha, orient)
    }
}

/** 纵横交错时一行的自由落点：上一行在上半圈、下一行在下半圈，角度与远近按种子。 */
private fun freePlacements(random: () -> Double, region: Region, nextAlpha: Double): Map<Int, LumiereSlot> {
    fun placement(upper: Boolean, alpha: Double): LumiereSlot {
        val angle = if (upper) PI * (1.12 + random() * 0.76) else PI * (0.12 + random() * 0.76)
        val rx = region.w * (0.24 + random() * 0.22)
        val ry = region.h * (0.3 + random() * 0.18)
        val vertical = random() < 0.5
        return LumiereSlot(
            dx = cos(angle) * rx,
            dy = sin(angle) * ry,
            scale = 0.5 + random() * 0.2,
            alpha = alpha,
            orient = if (vertical) 1.0 else 0.0,
            rotation = (random() - 0.5) * (if (vertical) 0.3 else 0.7),
            wrap = 0.0
        )
    }
    fun farther(slot: LumiereSlot) = slot.copy(dx = slot.dx * 1.45, dy = slot.dy * 1.45, scale = slot.scale * 0.85, alpha = 0.0)
    val previous = placement(true, 0.9)
    val next = placement(false, nextAlpha)
    return mapOf(-1 to previous, 1 to next, -2 to farther(previous), 2 to farther(next))
}

// ---------------------------------------------------------------------------------------------
// 歌词窗口

/**
 * 局部平铺窗口：只排当前行附近的几行。未来行是未点亮的刻字，过去行是余光，当前行最大。
 * 全部是 t 的纯函数（不做逐帧积分），所以拖进度、暂停、重建得到的画面一致。
 */
internal class LumiereWindow(
    private val width: Float,
    private val height: Float,
    private val lines: List<LumiereLine>,
    /** 文字区（高度单位）。 */
    private val region: Region,
    /** 当前行的字号（逻辑像素）。 */
    private val heroPx: Float,
    /** 第 lineIndex 行成为当前行时用哪种排版。 */
    private val typographyOf: (Int) -> Typography,
    private val decay: DecaySpec,
    seed: String,
    private val typeface: Typeface,
    /** 顶部被标题栏遮住的高度（逻辑像素）：文字区从这里往下算。 */
    private val topInsetPx: Float = 0f,
    /** 文本宽度测量（可在后台线程调用）。 */
    measure: (String, Float) -> Float
) {
    private val lineCount = lines.size
    private val startTimes = DoubleArray(lineCount) { lines[it].line.startTime }
    private val nextAlpha = 0.95
    private val band = frameBand(width, height).let { base ->
        if (topInsetPx > 0f) FrameBand(base.left, base.right, base.top + topInsetPx / height, base.bottom) else base
    }
    private val columnCap = (band.bottom - band.top) * height
    private val fontH = heroPx.toDouble() / height.toDouble()
    private val views: List<LineView>
    private val transforms = arrayOfNulls<LumiereLineTransform>(lineCount)
    private val protectBoxes = List(4) { ProtectBox() }
    private var protectCount = 0
    private val slotCache = HashMap<String, LumiereSlot>()

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.typeface = typeface
        textAlign = Paint.Align.LEFT
    }
    private val spritePaint = Paint(Paint.FILTER_BITMAP_FLAG)

    init {
        views = lines.mapIndexed { index, compiled -> buildLineView(index, compiled, seed, measure) }
    }

    // -----------------------------------------------------------------------------------------
    // 构建

    private fun buildLineView(index: Int, compiled: LumiereLine, seed: String, measure: (String, Float) -> Float): LineView {
        val line = compiled.line
        val chars = splitGraphemes(line.text)
        val timeline = buildLineGraphemeTimeline(line)
        val count = chars.size
        val startTimes = DoubleArray(count) { timeline.getOrNull(it)?.startTime ?: line.startTime }
        val endTimes = DoubleArray(count) { timeline.getOrNull(it)?.endTime ?: line.endTime }
        val blank = BooleanArray(count) { chars[it].isBlank() }
        val upright = BooleanArray(count) { isUpright(chars[it]) }

        // 词：来自商籁的分词（标点黏在前一个词上）。
        val words = segmentWords(line)
        val scales = wordScales(words, "$seed:$index:words")
        val jags = wordJags(words, scales, "$seed:$index:jags")
        val glyphScale = DoubleArray(count) { 1.0 }
        val glyphJag = DoubleArray(count) { 0.0 }
        for ((wordIndex, word) in words.withIndex()) {
            for (glyph in word.start until min(word.end, count)) {
                glyphScale[glyph] = scales[wordIndex]
                glyphJag[glyph] = jags[wordIndex] * heroPx * scales[wordIndex]
            }
        }

        val random = SonnetMath.Mulberry32(SonnetMath.fnvHash("$seed:$index:line"))
        val scatterX = DoubleArray(count)
        val scatterY = DoubleArray(count)
        val driftX = DoubleArray(count)
        val driftY = DoubleArray(count)
        val driftSpeed = DoubleArray(count)
        val driftSpin = DoubleArray(count)
        val phase = DoubleArray(count)
        val flights = ArrayList<GlyphFlight>(count)
        for (i in 0 until count) {
            val angle = random.next() * PI * 2.0
            val radius = 0.6 + random.next() * 1.1
            scatterX[i] = cos(angle) * radius
            scatterY[i] = sin(angle) * radius
            // 崩解：多数向上漂离。
            val up = random.next()
            val dirX = (random.next() - 0.5) * 1.2
            val dirY = -(0.4 + up * 0.9)
            val norm = kotlin.math.sqrt(dirX * dirX + dirY * dirY).coerceAtLeast(1e-3)
            driftX[i] = dirX / norm
            driftY[i] = dirY / norm
            driftSpeed[i] = 0.6 + random.next() * 0.8
            driftSpin[i] = (random.next() - 0.5) * 2.0
            phase[i] = random.next() * PI * 2.0
            val bend = 0.3 + random.next() * 0.7
            val bendAngle = random.next() * PI * 2.0
            flights.add(
                GlyphFlight(
                    delay = random.next() * 0.35,
                    duration = 0.55 + random.next() * 0.35,
                    c1x = cos(bendAngle) * heroPx * bend,
                    c1y = sin(bendAngle) * heroPx * bend,
                    c2x = -cos(bendAngle) * heroPx * bend * 0.6,
                    c2y = -sin(bendAngle) * heroPx * bend * 0.6,
                    spin = (random.next() - 0.5) * 1.2,
                    wobble = random.next() * PI * 2.0
                )
            )
        }

        val speed = LumiereTiming.DRIFT_SPEED.first +
            (LumiereTiming.DRIFT_SPEED.second - LumiereTiming.DRIFT_SPEED.first) * random.next()
        val driftAngle = random.next() * PI * 2.0
        val flow = buildFlow(chars, blank, upright, glyphScale, glyphJag, words, measure)

        return LineView(
            index = index,
            line = line,
            chars = chars,
            startTimes = startTimes,
            endTimes = endTimes,
            glyphScale = glyphScale,
            glyphJag = glyphJag,
            upright = upright,
            blank = blank,
            scatterX = scatterX,
            scatterY = scatterY,
            driftX = driftX,
            driftY = driftY,
            driftSpeed = driftSpeed,
            driftSpin = driftSpin,
            phase = phase,
            flights = flights,
            flow = flow,
            jitter = (random.next() - 0.5) * 1.0,
            vx = cos(driftAngle) * speed,
            vy = sin(driftAngle) * speed,
            motionPhase = random.next() * PI * 2.0,
            placements = freePlacements({ random.next() }, region, nextAlpha)
        )
    }

    private data class WordSpan(val start: Int, val end: Int, val text: String, val blank: Boolean)

    /** 把一行切成词：走商籁的分词（标点与符号不算词）。 */
    private fun segmentWords(line: SonnetLine): List<WordSpan> {
        val segments = com.ran.kk_music_player.ui.sonnet.buildSonnetSemanticSegments(line)
        if (segments.isEmpty()) return emptyList()
        val chars = splitGraphemes(line.text)
        val offsets = IntArray(chars.size + 1)
        for (i in chars.indices) offsets[i + 1] = offsets[i] + chars[i].length
        return segments.mapNotNull { segment ->
            val start = (0 until chars.size).firstOrNull { offsets[it + 1] > segment.startOffset } ?: return@mapNotNull null
            val end = (0 until chars.size).firstOrNull { offsets[it] >= segment.endOffset } ?: chars.size
            if (end <= start) return@mapNotNull null
            WordSpan(start, end, segment.text, !segment.isWordLike)
        }
    }

    private fun wordScales(words: List<WordSpan>, seed: String): DoubleArray {
        val random = SonnetMath.Mulberry32(SonnetMath.fnvHash(seed))
        fun lengthOf(word: WordSpan) = word.end - word.start
        fun minor(word: WordSpan) = word.blank ||
            (lengthOf(word) == 1 && FUNCTION_WORDS.contains(word.text)) ||
            MINOR_LATIN.contains(word.text.lowercase())
        // 重点词：最长的实词；一样长取靠后的。
        var key = -1
        words.forEachIndexed { index, word ->
            if (minor(word)) return@forEachIndexed
            if (key < 0 || lengthOf(word) >= lengthOf(words[key])) key = index
        }
        return DoubleArray(words.size) { index ->
            val jitter = random.next()
            val word = words[index]
            if (word.text.isBlank()) 1.0
            else if (index == key && words.size > 1) 1.45
            else if (minor(word)) 0.62
            else 0.85 + jitter * 0.35
        }
    }

    private fun wordJags(words: List<WordSpan>, scales: DoubleArray, seed: String): DoubleArray {
        val random = SonnetMath.Mulberry32(SonnetMath.fnvHash(seed))
        val keyScale = scales.maxOrNull() ?: 1.0
        return DoubleArray(words.size) { index ->
            val offset = (random.next() - 0.5) * 2.0
            val scale = scales[index]
            if (scale == keyScale && words.size > 1) 0.0
            else offset * (if (scale < 0.7) 0.32 else 0.2)
        }
    }

    private fun buildFlow(
        chars: List<String>,
        blank: BooleanArray,
        upright: BooleanArray,
        glyphScale: DoubleArray,
        glyphJag: DoubleArray,
        words: List<WordSpan>,
        measure: (String, Float) -> Float
    ): Array<Array<FlowVariant>> {
        val count = chars.size
        val horizontal = DoubleArray(count)
        for (i in 0 until count) {
            val scale = glyphScale[i]
            horizontal[i] = measure(chars[i], (heroPx * scale).toFloat()).toDouble() + 0.04 * heroPx * scale
        }
        val vertical = DoubleArray(count) { i ->
            if (upright[i]) heroPx * glyphScale[i] * 1.04 else horizontal[i]
        }
        // 断行单位：一个词（连同黏着的标点）；词太长时按字拆。
        val units = ArrayList<IntRange>()
        if (words.isEmpty()) {
            if (count > 0) units.add(0 until count)
        } else {
            for (word in words) units.add(word.start until min(word.end, count))
        }
        return arrayOf(
            arrayOf(variant(0, 1, chars, blank, glyphScale, glyphJag, horizontal, units), variant(0, 2, chars, blank, glyphScale, glyphJag, horizontal, units)),
            arrayOf(variant(1, 1, chars, blank, glyphScale, glyphJag, vertical, units), variant(1, 2, chars, blank, glyphScale, glyphJag, vertical, units))
        )
    }

    private fun variant(
        orient: Int,
        rowCount: Int,
        chars: List<String>,
        blank: BooleanArray,
        glyphScale: DoubleArray,
        glyphJag: DoubleArray,
        advances: DoubleArray,
        units: List<IntRange>
    ): FlowVariant {
        val count = chars.size
        if (count == 0) return FlowVariant(emptyList(), emptyList(), 0.0, heroPx.toDouble(), 1, 0.0, heroPx.toDouble())

        // 把字分到各行（列）：尽量在词边界上断，行长接近一半。
        val rows = ArrayList<MutableList<Int>>()
        if (rowCount <= 1 || units.size < 2) {
            rows.add((0 until count).toMutableList())
        } else {
            val total = (0 until count).sumOf { advances[it] }
            val target = total / rowCount
            var current = ArrayList<Int>()
            var accumulated = 0.0
            for (unit in units) {
                val unitWidth = (unit.first until min(unit.last + 1, count)).sumOf { advances[it] }
                if (rows.size < rowCount - 1 && current.isNotEmpty() && accumulated + unitWidth / 2.0 > target) {
                    rows.add(current)
                    current = ArrayList()
                    accumulated = 0.0
                }
                for (index in unit) if (index < count) current.add(index)
                accumulated += unitWidth
            }
            if (current.isNotEmpty()) rows.add(current)
            while (rows.size > rowCount) {
                val tail = rows.removeAt(rows.lastIndex)
                rows.last().addAll(tail)
            }
        }

        val lengths = rows.map { row -> row.sumOf { advances[it] } }
        val actualRows = rows.size
        val along = lengths.maxOrNull() ?: 0.0
        val pitch = (if (orient == 0) ROW_PITCH else COLUMN_PITCH) * heroPx
        val points = ArrayList<LumierePoint>(count)
        val spots = ArrayList<LumierePoint>(count)
        val rowOf = IntArray(count) { -1 }
        val offsetOf = DoubleArray(count)
        rows.forEachIndexed { rowIndex, row ->
            var cursor = 0.0
            for (index in row) {
                rowOf[index] = rowIndex
                offsetOf[index] = cursor + advances[index] / 2.0
                cursor += advances[index]
            }
        }
        // 断行单位没覆盖到的字（分词与字形不一致时）跟到最后一个字后面。
        var lastIndex = -1
        for (index in 0 until count) {
            if (rowOf[index] >= 0) {
                lastIndex = index
                continue
            }
            val rowIndex = if (lastIndex >= 0) rowOf[lastIndex] else 0
            rowOf[index] = rowIndex
            offsetOf[index] = if (lastIndex >= 0) offsetOf[lastIndex] + advances[lastIndex] / 2.0 + advances[index] / 2.0 else 0.0
            lastIndex = index
        }
        var inkX = 0.0
        var inkY = 0.0
        for (index in 0 until count) {
            val rowIndex = rowOf[index]
            val size = heroPx * glyphScale[index]
            val point: LumierePoint
            if (orient == 0) {
                val x = offsetOf[index] - lengths[rowIndex] / 2.0
                val rowY = (rowIndex - (actualRows - 1) / 2.0) * pitch
                point = LumierePoint(x, rowY + (1.0 - glyphScale[index]) * heroPx * 0.32 + glyphJag[index])
                spots.add(LumierePoint(x, rowY))
                if (!blank[index]) {
                    inkX = max(inkX, abs(point.x) + advances[index] / 2.0)
                    inkY = max(inkY, abs(point.y) + size / 2.0)
                }
            } else {
                val columnX = ((actualRows - 1) / 2.0 - rowIndex) * pitch
                val y = offsetOf[index] - lengths[rowIndex] / 2.0
                point = LumierePoint(columnX + glyphJag[index] * 0.8, y)
                spots.add(LumierePoint(columnX, y))
                if (!blank[index]) {
                    inkX = max(inkX, abs(point.x) + size / 2.0)
                    inkY = max(inkY, abs(point.y) + advances[index] / 2.0)
                }
            }
            points.add(point)
        }
        return FlowVariant(
            points = points,
            spots = spots,
            along = along,
            across = (actualRows - 1) * pitch + heroPx,
            lines = actualRows,
            inkWidth = inkX * 2.0,
            inkHeight = inkY * 2.0
        )
    }

    // -----------------------------------------------------------------------------------------
    // 槽位与行变换

    private fun maxWidthOf(kind: Typography): Double =
        (band.right - band.left) * height * (if (kind == Typography.CROSSED) 0.9 else 1.0)

    private fun typographyAt(c: Int): Typography =
        typographyOf(max(0, min(lineCount - 1, c)))

    private data class Settled(val wrap: Int, val variant: FlowVariant, val scale: Double)

    /** 第 index 行在槽位缩放 scale、朝向下落定的样子：单行放不下才折，折了还放不下再整体缩小。 */
    private fun settle(index: Int, kind: Typography, orient: Int, scale: Double): Settled {
        val flow = views[index].flow[orient]
        val budget = if (orient == 1) columnCap else maxWidthOf(kind)
        val wrap = if (shouldWrap(flow, budget, scale)) 1 else 0
        val variant = flow[wrap]
        return Settled(wrap, variant, scale * fitScale(variant.along, budget, scale))
    }

    /** 第 index 行垂直于行方向的厚度（高度单位，已缩放）。 */
    private fun acrossOf(index: Int, kind: Typography, orient: Int, scale: Double): Double {
        if (index < 0 || index >= lineCount) return fontH * scale
        val settled = settle(index, kind, orient, scale)
        return (settled.variant.across / height) * settled.scale
    }

    /** 把当前行整块放进画框的偏移（高度单位）。 */
    private fun windowShift(current: Int, kind: Typography): LumierePoint {
        if (current < 0 || current >= lineCount) return LumierePoint(0.0, 0.0)
        val orient = if (kind == Typography.VERTICAL) 1 else 0
        val settled = settle(current, kind, orient, 1.0)
        val w = (settled.variant.inkWidth / height) * settled.scale
        val h = (settled.variant.inkHeight / height) * settled.scale
        return LumierePoint(
            x = clampInto(region.cx, w, band.left, band.right) - region.cx,
            y = clampInto(region.cy, h, band.top, band.bottom) - region.cy
        )
    }

    /** 当前行为 current、排版为 kind 时第 index 行的槽位。 */
    private fun slotOf(index: Int, current: Int, kind: Typography): LumiereSlot {
        val key = "$index|$current|$kind"
        slotCache[key]?.let { return it }
        val view = views[index]
        val clamped = max(-2, min(2, index - current))
        val shift = windowShift(current, kind)
        var slot: LumiereSlot
        var wrap: Double? = null
        if (kind == Typography.CROSSED && clamped != 0) {
            // 纵横交错：自由落点在当前行的上半圈 / 下半圈，但要让开当前行。
            val base = view.placements[clamped]!!
            val baseOrient = if (base.orient >= 0.5) 1 else 0
            val sign = if (base.dy < 0) -1.0 else 1.0
            val currentHalf = if (current in 0 until lineCount) {
                val settled = settle(current, kind, 0, 1.0)
                (settled.variant.inkHeight / height) * settled.scale / 2.0
            } else fontH / 2.0
            val gap = fontH * CROSSED_CLEARANCE
            val centerY = region.cy + shift.y
            val room = if (sign < 0) centerY - currentHalf - gap - band.top else band.bottom - (centerY + currentHalf + gap)
            val flow = view.flow[baseOrient]
            val budget = if (baseOrient == 1) columnCap else maxWidthOf(kind)
            val tilt = abs(base.rotation) + 0.03
            fun heightOf(w: Int, s: Double): Double =
                ((flow[w].inkHeight * cos(tilt) + flow[w].inkWidth * sin(tilt)) / height) * s * fitScale(flow[w].along, budget, s)
            var scale = base.scale
            var w = if (settle(index, kind, baseOrient, scale).wrap == 1) 1 else 0
            if (baseOrient == 1 && room > 0) {
                if (w == 0 && flow[1].lines > 1 && heightOf(0, scale) > room) w = 1
                val tall = heightOf(w, scale)
                if (tall > room) scale = max(base.scale * 0.5, scale * (room / tall))
            }
            wrap = w.toDouble()
            val clearance = currentHalf + gap + heightOf(w, scale) / 2.0
            val dy = sign * max(abs(base.dy), clearance)
            val wider = if (baseOrient == 1) max(0.0, acrossOf(index, kind, 1, scale) - fontH * scale) / 2.0 else 0.0
            slot = base.copy(scale = scale, dy = dy, dx = base.dx + (if (base.dx >= 0) 1.0 else -1.0) * wider)
        } else {
            val orient = if (kind == Typography.VERTICAL) 1 else 0
            slot = fixedSlot(
                if (kind == Typography.CROSSED) Typography.HORIZONTAL else kind,
                clamped, region, fontH, nextAlpha
            ) { offset, scale ->
                acrossOf(if (offset == clamped) index else current + offset, kind, orient, scale)
            }
        }
        val result = slot.copy(
            dx = slot.dx + shift.x,
            dy = slot.dy + shift.y,
            wrap = wrap ?: settle(index, kind, if (slot.orient >= 0.5) 1 else 0, slot.scale).wrap.toDouble()
        )
        slotCache[key] = result
        return result
    }

    /** 时刻 time 起还没「走完多时」的第一次换行。 */
    private fun firstLiveChange(time: Double, current: Int): Int {
        var c = current
        while (c >= 0 && startTimes[c] - LumiereTiming.LEAD + LumiereTiming.MAX_LAG + LumiereTiming.SLIDE + 0.45 > time) c -= 1
        return c + 1
    }

    /** 第 index 行在时刻 time 的位置（逻辑像素）、缩放、转角、透明度与槽位切换信息。 */
    private fun lineTransform(index: Int, time: Double): LumiereLineTransform {
        val view = views[index]
        val current = LumiereTiming.resolveCursor(startTimes, time)
        val first = firstLiveChange(time, current)
        val base = first - 1
        val initialKind = typographyAt(base)
        val initial = slotOf(index, base, initialKind)
        var dx = initial.dx
        var dy = initial.dy
        var scale = initial.scale
        var rotation = initial.rotation
        var alpha = initial.alpha
        var orient = initial.orient
        var wrap = initial.wrap
        var restOrient = initial.orient
        var restWrap = initial.wrap
        var latestBefore: LumiereSlot? = null
        var latestAfter: LumiereSlot? = null
        var latestPhase = 1.0
        var latestStart = Double.NEGATIVE_INFINITY
        var latestKind: Typography? = null
        val moves = ArrayList<LumiereMove>()
        var widthCap = maxWidthOf(initialKind)
        var jitterOn = if (initialKind == Typography.CROSSED) 0.0 else 1.0
        var awayX = stackX(initialKind) * awayOf(index, base, initialKind)
        var awayY = (1.0 - stackX(initialKind)) * awayOf(index, base, initialKind)
        var hero = if (index == base) 1.0 else 0.0
        val last = min(lineCount - 1, current)
        for (c in first..last) {
            val beforeKind = typographyAt(c - 1)
            val afterKind = typographyAt(c)
            val before = slotOf(index, c - 1, beforeKind)
            val after = slotOf(index, c, afterKind)
            val kindChanged = beforeKind != afterKind
            if (sameSlot(before, after) && !kindChanged) continue
            val phase = LumiereTiming.resolveLinePhase(startTimes, c, index - c, time)
            val k = LumiereTiming.easeInOutSine(phase)
            if (kindChanged) {
                widthCap += (maxWidthOf(afterKind) - maxWidthOf(beforeKind)) * k
                jitterOn += ((if (afterKind == Typography.CROSSED) 0.0 else 1.0) - (if (beforeKind == Typography.CROSSED) 0.0 else 1.0)) * k
            }
            val awayBefore = awayOf(index, c - 1, beforeKind)
            val awayAfter = awayOf(index, c, afterKind)
            awayX += (stackX(afterKind) * awayAfter - stackX(beforeKind) * awayBefore) * k
            awayY += ((1.0 - stackX(afterKind)) * awayAfter - (1.0 - stackX(beforeKind)) * awayBefore) * k
            hero += ((if (index == c) 1.0 else 0.0) - (if (index == c - 1) 1.0 else 0.0)) * k
            // 透明度不跟位移同一条曲线：要淡出的先走（前 60%），要淡入的后到（后 60%）。
            val fade = when {
                after.alpha < before.alpha -> LumiereTiming.easeInOutCubic(phase / 0.6)
                after.alpha > before.alpha -> LumiereTiming.easeInOutCubic((phase - 0.4) / 0.6)
                else -> k
            }
            dx += (after.dx - before.dx) * k
            dy += (after.dy - before.dy) * k
            scale += (after.scale - before.scale) * k
            rotation += (after.rotation - before.rotation) * k
            alpha += (after.alpha - before.alpha) * fade
            orient += (after.orient - before.orient) * phase
            wrap += (after.wrap - before.wrap) * k
            if (phase > 0.0) {
                latestBefore = before
                latestAfter = after
                latestPhase = phase
                latestStart = LumiereTiming.resolveLineStart(startTimes, c, index - c)
                latestKind = afterKind
            }
            if (phase >= 1.0) {
                restOrient = after.orient
                restWrap = after.wrap
                moves.clear()
            } else if (phase > 0.0) {
                moves.add(
                    LumiereMove(
                        toOrient = after.orient,
                        toWrap = after.wrap,
                        phase = phase,
                        fly = afterKind == Typography.CROSSED || before.orient != after.orient
                    )
                )
            }
        }
        // 太长时整体缩小，不出画框。
        val o = LumiereTiming.clamp01(orient)
        val w = LumiereTiming.clamp01(wrap)
        val hSingle = view.flow[0][0]
        val hWrapped = view.flow[0][1]
        val vSingle = view.flow[1][0]
        val vWrapped = view.flow[1][1]
        val fitH = LumiereTiming.lerp(fitScale(hSingle.along, widthCap, scale), fitScale(hWrapped.along, widthCap, scale), w)
        val fitV = LumiereTiming.lerp(fitScale(vSingle.along, columnCap, scale), fitScale(vWrapped.along, columnCap, scale), w)
        val fitted = scale * LumiereTiming.lerp(fitH, fitV, o)
        val jitter = jitterOn * view.jitter * region.w * LumiereTiming.clamp01((1.0 - scale) / 0.5)
        val baseX = region.cx + dx + jitter * (1.0 - orient)
        val baseY = region.cy + dy + jitter * 0.5 * orient
        val alongH = (LumiereTiming.lerp(hSingle.inkWidth, hWrapped.inkWidth, w) / height) * fitted
        val alongV = (LumiereTiming.lerp(vSingle.inkHeight, vWrapped.inkHeight, w) / height) * fitted
        val x = baseX + (clampInto(baseX, alongH, band.left, band.right) - baseX) * (1.0 - o) * jitterOn
        val y = baseY + (clampInto(baseY, alongV, band.top, band.bottom) - baseY) * o * jitterOn
        // 永不停止的漂移：以这一行开始唱的时刻为零点匀速漂，再叠一点绕行、摆动与呼吸。
        val age = time - view.line.startTime
        val m = view.motionPhase
        val orbitX = sin(time * 0.52 + m) * LumiereTiming.ORBIT
        val orbitY = cos(time * 0.41 + m * 1.3) * LumiereTiming.ORBIT * 0.7
        val held = LumiereTiming.clamp01(hero)
        val driftX = LumiereTiming.lerp(
            LineClearance.awayDrift(view.vx * age + orbitX, awayX),
            LineClearance.heldDrift(view.vx, view.vy, age, 0) + orbitX,
            held
        )
        val driftY = LumiereTiming.lerp(
            LineClearance.awayDrift(view.vy * age + orbitY, awayY),
            LineClearance.heldDrift(view.vx, view.vy, age, 1) + orbitY,
            held
        )
        val settledOrient = latestAfter?.orient ?: initial.orient
        val settledWrap = latestAfter?.wrap ?: initial.wrap
        return LumiereLineTransform(
            current = current,
            x = (x + driftX) * height,
            y = (y + driftY) * height,
            scale = fitted * (1.0 + 0.025 * sin(time * 0.43 + m)),
            rotation = rotation + 0.03 * sin(time * 0.23 + m * 0.7),
            alpha = LumiereTiming.clamp01(alpha),
            wrap = w,
            orient = o,
            phase = latestPhase,
            fly = latestBefore != null && latestPhase < 1.0 &&
                (latestKind == Typography.CROSSED || latestBefore!!.orient != latestAfter!!.orient),
            slideStart = latestStart,
            restOrient = restOrient,
            restWrap = restWrap,
            moves = moves
        )
    }

    private data class GlyphLocal(
        val x: Double,
        val y: Double,
        val rotation: Double,
        val gather: Double,
        val flying: Double,
        val scale: Double
    )

    private fun glyphLocal(view: LineView, glyph: Int, time: Double, transform: LumiereLineTransform): GlyphLocal {
        fun at(orient: Double, wrap: Double): LumierePoint =
            view.flow[if (orient >= 0.5) 1 else 0][if (wrap >= 0.5) 1 else 0].points[glyph]
        var point = at(transform.restOrient, transform.restWrap)
        var orientation = transform.restOrient
        var flying = 0.0
        val flight = view.flights[glyph]
        for (move in transform.moves) {
            val target = at(move.toOrient, move.toWrap)
            if (move.fly) {
                val t = LumiereTiming.clamp01((move.phase - flight.delay) / flight.duration)
                val s = if (t < 0.5) 4.0 * t * t * t else 1.0 - Math.pow(-2.0 * t + 2.0, 3.0) / 2.0
                val u = 1.0 - s
                val a = u * u * u
                val b = 3.0 * u * u * s
                val c = 3.0 * u * s * s
                val d = s * s * s
                point = LumierePoint(
                    x = a * point.x + b * (point.x + flight.c1x) + c * (target.x + flight.c2x) + d * target.x,
                    y = a * point.y + b * (point.y + flight.c1y) + c * (target.y + flight.c2y) + d * target.y
                )
                orientation = LumiereTiming.lerp(orientation, move.toOrient, s)
                flying = max(flying, sin(PI * s))
            } else {
                val k = LumiereTiming.easeInOutSine(move.phase)
                point = LumierePoint(
                    LumiereTiming.lerp(point.x, target.x, k),
                    LumiereTiming.lerp(point.y, target.y, k)
                )
                orientation = LumiereTiming.lerp(orientation, move.toOrient, k)
            }
        }
        var x = point.x
        var y = point.y
        var rotation = (if (view.upright[glyph]) 0.0 else PI / 2.0) * orientation + flight.spin * flying
        val pulse = 1.0 - 0.28 * flying
        // 聚合：未唱的行从散开的位置逐渐收拢。
        val gather = LumiereTiming.smooth((time - (view.line.startTime - LumiereTiming.LEAD - LumiereTiming.GATHER_LEAD)) / LumiereTiming.GATHER)
        val scatter = (1.0 - gather) * (1.0 - gather) * decay.strength
        x += view.scatterX[glyph] * heroPx * scatter
        y += view.scatterY[glyph] * heroPx * scatter
        // 崩解：点亮一会儿之后沿各自的方向漂离、转动。
        val amount = LumiereTiming.decayAmount(decay, view.startTimes[glyph], time) * view.driftSpeed[glyph]
        x += view.driftX[glyph] * heroPx * amount
        y += view.driftY[glyph] * heroPx * amount
        rotation += view.driftSpin[glyph] * amount * 0.18
        // 呼吸：一直有一点轻微晃动。
        val breath = heroPx * 0.022 * min(1.0, decay.strength + 0.3)
        x += sin(time * 0.9 + view.phase[glyph]) * breath
        y += cos(time * 1.13 + view.phase[glyph] * 1.7) * breath
        return GlyphLocal(x, y, rotation, gather, flying, view.glyphScale[glyph] * pulse)
    }

    private fun toWorld(transform: LumiereLineTransform, x: Double, y: Double): LumierePoint {
        val cos = cos(transform.rotation)
        val sin = sin(transform.rotation)
        return LumierePoint(
            transform.x + (x * cos - y * sin) * transform.scale,
            transform.y + (x * sin + y * cos) * transform.scale
        )
    }

    /** 这一帧要画的行：当前行前后各 WINDOW_REACH 行。 */
    private fun activeRange(time: Double): Triple<Int, Int, Int> {
        val current = LumiereTiming.resolveCursor(startTimes, time)
        val first = firstLiveChange(time, current)
        return Triple(
            current,
            max(0, min(current, first) - WINDOW_REACH),
            min(lineCount - 1, max(current, 0) + WINDOW_REACH)
        )
    }

    private fun buildProtectBoxes(time: Double, current: Int, low: Int) {
        protectCount = 0
        var later = 0.0
        var j = current
        while (j >= low && protectCount < protectBoxes.size) {
            val eased = LumiereTiming.easeInOutSine((time - (startTimes[j] - LumiereTiming.LEAD)) / LumiereTiming.SLIDE)
            val transform = transforms[j] ?: break
            val o = LumiereTiming.clamp01(transform.orient)
            val weight = (eased - later) * LumiereTiming.clamp01(transform.alpha) * (1.0 - 4.0 * o * (1.0 - o))
            later = eased
            if (weight > 1e-4) {
                val view = views[j]
                val w = transform.wrap
                val inkW = LumiereTiming.lerp(
                    LumiereTiming.lerp(view.flow[0][0].inkWidth, view.flow[0][1].inkWidth, w),
                    LumiereTiming.lerp(view.flow[1][0].inkWidth, view.flow[1][1].inkWidth, w),
                    transform.orient
                )
                val inkH = LumiereTiming.lerp(
                    LumiereTiming.lerp(view.flow[0][0].inkHeight, view.flow[0][1].inkHeight, w),
                    LumiereTiming.lerp(view.flow[1][0].inkHeight, view.flow[1][1].inkHeight, w),
                    transform.orient
                )
                val box = protectBoxes[protectCount]
                box.line = j
                box.x = transform.x
                box.y = transform.y
                box.cos = cos(transform.rotation)
                box.sin = sin(transform.rotation)
                box.halfW = (inkW / 2.0) * transform.scale
                box.halfH = (inkH / 2.0) * transform.scale
                box.margin = LineClearance.PROTECT_MARGIN * heroPx * transform.scale
                box.weight = weight
                protectCount += 1
            }
            if (eased >= 1.0) break
            j -= 1
        }
    }

    private fun shield(index: Int, x: Double, y: Double, radius: Double, flying: Double): Double =
        if (protectCount > 0) {
            LineClearance.protectedAlpha(
                LineClearance.protectionAt(protectBoxes.subList(0, protectCount), index, x, y, radius) * (1.0 - flying)
            )
        } else 1.0

    // -----------------------------------------------------------------------------------------
    // 每帧

    /**
     * 画这一帧的歌词窗口。[beams] 用来算每个字位置的光场强度，[intensity] 是整体亮度（进退场）。
     * [halo] / [star] / [spot] 是白色柔光点、四芒星与大光斑贴图。
     */
    fun draw(
        canvas: Canvas,
        time: Double,
        beams: List<ResolvedBeam>,
        litColor: Rgb,
        unlitColor: Rgb,
        unlitAlpha: Double,
        intensity: Double,
        halo: android.graphics.Bitmap,
        star: android.graphics.Bitmap,
        spot: android.graphics.Bitmap
    ) {
        if (lineCount == 0) return
        val (current, low, high) = activeRange(time)
        for (index in low..high) transforms[index] = lineTransform(index, time)
        buildProtectBoxes(time, current, low)
        val starColor = litColor.mix(WHITE_RGB, 0.5).toColorInt()

        for (index in low..high) {
            val view = views[index]
            val transform = transforms[index] ?: continue
            val lineAlpha = transform.alpha * intensity
            if (lineAlpha <= 0.003) continue
            val passed = index < current || (index == current && time > view.line.endTime)
            val passedAge = if (passed) time - view.line.endTime else 0.0
            val passedDim = if (passed) LumiereTiming.lerp(1.0, 0.75, LumiereTiming.clamp01(passedAge / 2.5)) else 1.0
            val lineFontPx = heroPx * transform.scale

            for (glyph in view.chars.indices) {
                if (view.blank[glyph]) continue
                val local = glyphLocal(view, glyph, time, transform)
                val fontPx = lineFontPx * local.scale
                val world = toWorld(transform, local.x, local.y)
                val lit = LumiereTiming.smooth(
                    (time - view.startTimes[glyph]) / max(view.endTimes[glyph] - view.startTimes[glyph], LumiereTiming.LIGHT_UP)
                )
                val flash = LumiereTiming.flashEnvelope(view.startTimes[glyph], time, 0.45)
                val illumination = LumiereLight.compressLight(LumiereLight.lightAt(beams, world.x / height, world.y / height))
                val heat = LumiereTiming.clamp01(illumination * 1.3 + flash * 0.2)
                val dissolve = 1.0 - LumiereTiming.clamp01(
                    (LumiereTiming.decayAmount(decay, view.startTimes[glyph], time) * view.driftSpeed[glyph] - LumiereTiming.DISSOLVE_FROM) /
                        LumiereTiming.DISSOLVE_SPAN
                )
                val protection = shield(index, world.x, world.y, fontPx / 2.0, local.flying)
                val glyphAlpha = lineAlpha * passedDim * dissolve * (0.35 + 0.65 * local.gather) * protection
                if (glyphAlpha <= 0.003) continue

                // 没唱到的字也会被光柱照出来（冷色、半亮），唱到之后才是暖金色并带辉光。
                val revealed = min(1.0, unlitAlpha + illumination * 0.45 + local.flying * 0.4)
                val alpha = glyphAlpha * (revealed * (1.0 - lit) + lit * min(1.0, 0.55 + 0.4 * heat + 0.3 * local.flying))
                val hot = litColor.mix(WHITE_RGB, LumiereTiming.clamp01(0.08 * illumination + 0.1 * flash + 0.25 * local.flying))
                val cold = unlitColor.mix(litColor, illumination * 0.35)
                val color = cold.mix(hot, lit)

                // 光晕：受光强的字下面垫一层柔光。
                val haloAlpha = glyphAlpha * lit * (0.03 + 0.14 * illumination + 0.08 * flash)
                if (haloAlpha > 0.003) {
                    val size = fontPx * (2.2 + 0.8 * illumination)
                    drawSprite(canvas, halo, world.x, world.y, size, size * 0.9, 0.0, haloAlpha, litColor.toColorInt())
                }

                textPaint.textSize = fontPx.toFloat()
                textPaint.color = withAlpha(color.toColorInt(), alpha)
                val width = textPaint.measureText(view.chars[glyph])
                val metrics = textPaint.fontMetrics
                val baseline = -(metrics.ascent + metrics.descent) / 2.0f
                canvas.save()
                canvas.translate(world.x.toFloat(), world.y.toFloat())
                canvas.rotate(Math.toDegrees(transform.rotation + local.rotation).toFloat())
                canvas.drawText(view.chars[glyph], -width / 2.0f, baseline, textPaint)
                canvas.restore()

                // 四芒闪点：唱到的一瞬。
                val starAlpha = lineAlpha * flash * 0.55 * protection
                if (starAlpha > 0.003) {
                    val dx = ((view.phase[glyph] * 7.13) % 1.0 - 0.5) * 0.9
                    val dy = ((view.phase[glyph] * 3.71) % 1.0 - 0.5) * 1.1
                    val size = fontPx * (0.9 + 0.6 * flash)
                    drawSprite(canvas, star, world.x + fontPx * dx, world.y + fontPx * dy, size, size, view.phase[glyph] * 57.0, starAlpha, starColor)
                }
            }

            // 追字光斑：沿行内连续移动，唱前 0.3s 淡入，唱完 0.6s 淡出。
            val spotAlpha = lineAlpha *
                LumiereTiming.smooth((time - view.line.startTime + 0.3) / 0.3) *
                (1.0 - LumiereTiming.smooth((time - view.line.endTime) / 0.6))
            if (spotAlpha > 0.003) {
                val vertical = transform.orient >= 0.5
                val flowIndex = if (vertical) 1 else 0
                val wrapIndex = if (transform.wrap >= 0.5) 1 else 0
                val variant = view.flow[flowIndex][wrapIndex]
                val x = resolveSpotX(view, variant.spots, time, true)
                val y = resolveSpotX(view, variant.spots, time, false)
                val position = toWorld(transform, x, y)
                val size = lineFontPx * 5.0
                drawSprite(
                    canvas, spot, position.x, position.y,
                    size * (if (vertical) 1.0 else 1.6), size * (if (vertical) 1.6 else 1.0),
                    Math.toDegrees(transform.rotation), 0.07 * spotAlpha, litColor.toColorInt()
                )
            }
        }
    }

    /** 追字光斑在行内的坐标：对过去 0.3 秒里的位置取平均（仍只由 t 决定）。 */
    private fun resolveSpotX(view: LineView, spots: List<LumierePoint>, time: Double, useX: Boolean): Double {
        if (spots.isEmpty()) return 0.0
        fun positionTo(position: Double): Double {
            val n = spots.size
            val index = min(n - 1.0, max(0.0, position - 0.5))
            val lower = index.toInt()
            val upper = min(n - 1, lower + 1)
            val a = if (useX) spots[lower].x else spots[lower].y
            val b = if (useX) spots[upper].x else spots[upper].y
            return a + (b - a) * (index - lower)
        }
        fun singing(at: Double): Double {
            var position = 0.0
            for (glyph in view.startTimes.indices) {
                position += LumiereTiming.glyphProgress(view.startTimes[glyph], view.endTimes[glyph], at)
            }
            return position
        }
        var sum = 0.0
        val samples = 8
        for (s in 0 until samples) {
            sum += positionTo(singing(time - (0.3 * s) / (samples - 1)))
        }
        return sum / samples
    }

    private fun drawSprite(
        canvas: Canvas,
        bitmap: android.graphics.Bitmap,
        x: Double,
        y: Double,
        width: Double,
        height: Double,
        rotationDeg: Double,
        alpha: Double,
        color: Int
    ) {
        spritePaint.alpha = (LumiereTiming.clamp01(alpha) * 255.0 + 0.5).toInt()
        spritePaint.colorFilter = android.graphics.PorterDuffColorFilter(color, android.graphics.PorterDuff.Mode.SRC_IN)
        canvas.save()
        canvas.translate(x.toFloat(), y.toFloat())
        if (rotationDeg != 0.0) canvas.rotate(rotationDeg.toFloat())
        canvas.drawBitmap(
            bitmap,
            android.graphics.Rect(0, 0, bitmap.width, bitmap.height),
            android.graphics.RectF((-width / 2.0).toFloat(), (-height / 2.0).toFloat(), (width / 2.0).toFloat(), (height / 2.0).toFloat()),
            spritePaint
        )
        canvas.restore()
    }

    private fun withAlpha(color: Int, alpha: Double): Int {
        val a = (LumiereTiming.clamp01(alpha) * 255.0 + 0.5).toInt()
        return (color and 0x00ffffff) or (a shl 24)
    }

    companion object {
        private const val WINDOW_REACH = 3

        /** 常见的虚词、代词与助词：单字时小一号。 */
        private val FUNCTION_WORDS = "的了在把是我你他她它们和与也就都着过吗呢吧啊呀哦被让给从向到这那之而又很"
            .map { it.toString() }
            .toSet()
        private val MINOR_LATIN = setOf(
            "a", "an", "the", "of", "to", "in", "on", "at", "me", "my", "with", "and", "or", "is", "i", "you", "it", "by", "for"
        )

        /** 竖排时直立（中日韩字、全角符号），否则侧转 90°。 */
        private fun isUpright(char: String): Boolean {
            val code = char.codePointAt(0)
            return (code in 0x2E80..0x9FFF) || (code in 0xAC00..0xD7AF) || (code in 0xF900..0xFAFF) ||
                (code in 0xFF00..0xFF60) || (code in 0x3000..0x303F)
        }
    }
}
