/*
 * Adapted from Folia (https://github.com/chthollyphile/folia-major),
 * src/components/visualizer/sonnet/ (TypeScript / PixiJS).
 * Copyright (c) chthollyphile and Folia contributors.
 * Licensed under the GNU Affero General Public License v3.0 (AGPL-3.0).
 * See THIRD_PARTY_NOTICES.md and licenses/Folia-AGPL-3.0.txt.
 *
 * Ported to Kotlin/Android Canvas for kk player; modified for native rendering,
 * LRC parsing, WebDAV embedded lyrics and bilingual original/translation separation.
 */

package com.ran.kk_music_player.ui.sonnet

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

fun interface SonnetTextMeasurer {
    fun measure(text: String, fontSizePx: Float, weight: Int): Float
}

enum class SonnetRole { HERO, SEMI_HERO, SUPPORT, DECORATION }

internal fun isEmphasisRole(role: SonnetRole) = role == SonnetRole.HERO || role == SonnetRole.SEMI_HERO

internal fun roleWeight(role: SonnetRole): Int = when (role) {
    SonnetRole.HERO, SonnetRole.SEMI_HERO -> 900
    SonnetRole.DECORATION -> 300
    SonnetRole.SUPPORT -> 700
}

internal fun scoreHero(seg: SonnetSegment): Double {
    val visible = seg.graphemes.count { it.char.isNotBlank() }
    val lengthScore = min(visible, 8) * 14.0
    val durationScore = min(2.5, max(0.0, seg.endTime - seg.startTime)) * 18.0
    return lengthScore + durationScore
}

private fun visibleLen(seg: SonnetSegment) = seg.graphemes.count { it.char.isNotBlank() }

private fun findHeroIndex(segments: List<SonnetSegment>): Int {
    var bestIndex = segments.indexOfFirst { it.isWordLike }.coerceAtLeast(0)
    var bestScore = Double.NEGATIVE_INFINITY
    segments.forEachIndexed { index, seg ->
        if (!seg.isWordLike || visibleLen(seg) == 0) return@forEachIndexed
        val score = scoreHero(seg)
        if (score > bestScore) { bestScore = score; bestIndex = index }
    }
    return bestIndex
}

private fun findSemiHeroIndices(segments: List<SonnetSegment>, heroIndex: Int): List<Int> {
    val hero = segments.getOrNull(heroIndex) ?: return emptyList()
    val wordCount = segments.count { it.isWordLike && visibleLen(it) > 0 }
    if (wordCount < 4) return emptyList()
    val threshold = scoreHero(hero) * 0.35
    val candidates = segments.mapIndexedNotNull { index, seg ->
        if (index != heroIndex && seg.isWordLike && visibleLen(seg) >= 2 &&
            abs(index - heroIndex) >= 2 && scoreHero(seg) >= threshold
        ) index to scoreHero(seg) else null
    }
    if (candidates.isEmpty()) return emptyList()
    val bestOf = { list: List<Pair<Int, Double>> -> list.maxByOrNull { it.second }?.first }
    val heroLeansEarly = heroIndex <= (segments.size - 1) / 2.0
    val primarySide = candidates.filter { if (heroLeansEarly) it.first > heroIndex else it.first < heroIndex }
    val secondarySide = candidates.filter { if (heroLeansEarly) it.first < heroIndex else it.first > heroIndex }
    val picks = ArrayList<Int>()
    val primary = bestOf(primarySide) ?: bestOf(secondarySide)
    if (primary != null) picks.add(primary)
    if (wordCount >= 9 && primary != null) {
        val secondary = bestOf(secondarySide.filter { abs(it.first - primary) >= 2 })
        if (secondary != null) picks.add(secondary)
    }
    return picks.sorted()
}

internal class Placement(
    val segmentIndex: Int,
    val role: SonnetRole,
    val fontScale: Float,
    val measuredWidth: Float,
    val measuredHeight: Float,
    val x: Float,
    val y: Float,
    val rotation: Double,
    val enterX: Float,
    val enterY: Float,
    val vertical: Boolean,
    val layoutDirectionVertical: Boolean,
    val timingPhase: Float
)

private class Box(
    val index: Int,
    val isHero: Boolean,
    val isSemiHero: Boolean,
    var fontScale: Float,
    var measuredWidth: Float,
    var measuredHeight: Float,
    var vertical: Boolean,
    var layoutDirectionVertical: Boolean,
    val timingPhase: Float,
    var x: Float = 0f,
    var y: Float = 0f,
    var rotation: Double = 0.0,
    var enterX: Float = 0f,
    var enterY: Float = 0f,
    var roleOverride: SonnetRole? = null,
    val pVertW: Float? = null,
    val pVertH: Float? = null,
    val pVertScale: Float? = null
)

private fun placeWithGlobalFit(boxes: List<Box>, width: Float, height: Float, place: (Float) -> Unit) {
    val snap = boxes.map { Triple(it.fontScale, it.measuredWidth, it.measuredHeight) }
    val safeHalfW = width * 0.48f
    val safeHalfH = height * 0.46f
    for (gs in floatArrayOf(1f, 0.92f, 0.84f, 0.76f, 0.68f, 0.6f, 0.52f, 0.44f, 0.36f)) {
        boxes.forEachIndexed { i, box ->
            box.fontScale = snap[i].first * gs
            box.measuredWidth = snap[i].second * gs
            box.measuredHeight = snap[i].third * gs
        }
        place(gs)
        val fits = boxes.all { abs(it.x) + it.measuredWidth / 2 <= safeHalfW + 0.5f && abs(it.y) + it.measuredHeight / 2 <= safeHalfH + 0.5f }
        if (fits) return
    }
    val extentX = boxes.maxOfOrNull { abs(it.x) + it.measuredWidth / 2 } ?: 0f
    val extentY = boxes.maxOfOrNull { abs(it.y) + it.measuredHeight / 2 } ?: 0f
    val emergency = min(1f, min(if (extentX > safeHalfW) safeHalfW / extentX else 1f, if (extentY > safeHalfH) safeHalfH / extentY else 1f))
    if (emergency < 1f) {
        for (box in boxes) {
            box.fontScale *= emergency
            box.measuredWidth *= emergency
            box.measuredHeight *= emergency
            box.x *= emergency
            box.y *= emergency
        }
    }
}

private fun flowGaps(baseFontSize: Float): Pair<Float, Float> {
    val flowGap = (baseFontSize * 0.35f).coerceIn(16f, 40f)
    return flowGap to max(24f, flowGap * 1.35f)
}

private fun layoutQuietTableau(boxes: List<Box>, heroIndex: Int, width: Float, height: Float, stackGap: Float, flowGap: Float, variant: Int) {
    val heroBox = boxes[heroIndex]
    val horizontalCard = variant == 2 || variant == 3
    boxes.forEach { it.layoutDirectionVertical = !horizontalCard }
    val safeHalfH = height * 0.46f
    placeWithGlobalFit(boxes, width, height) {
        heroBox.x = 0f
        heroBox.y = if (horizontalCard) 0f else -height * 0.1f
        val stagger = if (variant == 3) 70f else 0f
        val columnStep = boxes.maxOf { it.measuredWidth } + stackGap + stagger
        fun xFor(box: Box, i: Int): Float = when (variant) {
            1 -> heroBox.x - heroBox.measuredWidth / 2 + box.measuredWidth / 2
            3 -> heroBox.x + (if (i % 2 == 0) 1f else -1f) * 35f
            else -> heroBox.x
        }
        var column = 0
        var currentY = heroBox.y - heroBox.measuredHeight / 2 - stackGap
        for (i in heroIndex - 1 downTo 0) {
            val box = boxes[i]
            if (currentY - box.measuredHeight < -safeHalfH) { column++; currentY = safeHalfH }
            box.x = xFor(box, i) + column * columnStep
            box.y = currentY - box.measuredHeight / 2
            currentY -= box.measuredHeight + stackGap
            if (variant == 1) { box.enterX = 20f; box.enterY = 0f }
            else if (variant == 3) { box.enterX = if (box.x > heroBox.x) 30f else -30f; box.enterY = 0f }
            else { box.enterX = 0f; box.enterY = 20f }
        }
        column = 0
        currentY = heroBox.y + heroBox.measuredHeight / 2 + stackGap
        for (i in heroIndex + 1 until boxes.size) {
            val box = boxes[i]
            if (currentY + box.measuredHeight > safeHalfH) { column++; currentY = -safeHalfH }
            box.x = xFor(box, i) - column * columnStep
            box.y = currentY + box.measuredHeight / 2
            currentY += box.measuredHeight + stackGap
            if (variant == 1) { box.enterX = -20f; box.enterY = 0f }
            else if (variant == 3) { box.enterX = if (box.x > heroBox.x) 30f else -30f; box.enterY = 0f }
            else { box.enterX = 0f; box.enterY = -20f }
        }
    }
}

private fun layoutTrackingRibbon(boxes: List<Box>, heroIndex: Int, width: Float, height: Float, flowGap: Float, variant: Int) {
    val heroBox = boxes[heroIndex]
    boxes.forEach { it.layoutDirectionVertical = false }
    placeWithGlobalFit(boxes, width, height) {
        heroBox.x = 0f; heroBox.y = 0f
        fun alignY(box: Box, i: Int): Float = when (variant) {
            1 -> heroBox.y + heroBox.measuredHeight / 2 - box.measuredHeight / 2
            2 -> heroBox.y - heroBox.measuredHeight / 2 + box.measuredHeight / 2
            else -> heroBox.y + (if (i % 2 == 0) 10f else -10f)
        }
        val enter = if (variant == 2) 20f else 30f
        var currentX = heroBox.x - heroBox.measuredWidth / 2 - flowGap
        for (i in heroIndex - 1 downTo 0) {
            val box = boxes[i]
            box.x = currentX - box.measuredWidth / 2
            box.y = alignY(box, i)
            currentX -= box.measuredWidth + flowGap
            box.enterX = enter; box.enterY = 0f
        }
        currentX = heroBox.x + heroBox.measuredWidth / 2 + flowGap
        for (i in heroIndex + 1 until boxes.size) {
            val box = boxes[i]
            box.x = currentX + box.measuredWidth / 2
            box.y = alignY(box, i)
            currentX += box.measuredWidth + flowGap
            box.enterX = -enter; box.enterY = 0f
        }
    }
}

private fun layoutEditorialColumn(boxes: List<Box>, heroIndex: Int, secondaryHeroIndex: Int, width: Float, height: Float, flowGap: Float, stackGap: Float, variant: Int) {
    val heroBox = boxes[heroIndex]
    when (variant) {
        0 -> {
            placeWithGlobalFit(boxes, width, height) {
                heroBox.x = -width * 0.15f; heroBox.y = 0f
                var currentY = heroBox.y - heroBox.measuredHeight / 2 + stackGap * 0.5f
                for (i in 0 until heroIndex) {
                    val box = boxes[i]
                    box.x = heroBox.x + heroBox.measuredWidth / 2 + flowGap + box.measuredWidth / 2
                    box.y = currentY + box.measuredHeight / 2
                    currentY += box.measuredHeight + stackGap
                    box.enterX = -20f; box.enterY = 0f
                }
                currentY = heroBox.y - heroBox.measuredHeight / 2 + stackGap * 0.5f
                for (i in heroIndex + 1 until boxes.size) {
                    val box = boxes[i]
                    box.x = heroBox.x - heroBox.measuredWidth / 2 - flowGap - box.measuredWidth / 2
                    box.y = currentY + box.measuredHeight / 2
                    currentY += box.measuredHeight + stackGap
                    box.enterX = 20f; box.enterY = 0f
                }
            }
        }
        1 -> {
            placeWithGlobalFit(boxes, width, height) {
                val rightEdge = width * 0.28f
                val safeHalfH = height * 0.46f
                val railStep = boxes.maxOf { it.measuredWidth } + stackGap
                val totalHeight = boxes.sumOf { it.measuredHeight.toDouble() }.toFloat() + stackGap * (boxes.size - 1)
                val fitsSingle = boxes.sumOf { it.measuredHeight.toDouble() }.toFloat() * 0.52f + stackGap * (boxes.size - 1) <= safeHalfH * 2
                if (fitsSingle) {
                    var currentY = -totalHeight / 2
                    for (box in boxes) {
                        box.x = rightEdge - box.measuredWidth / 2
                        box.y = currentY + box.measuredHeight / 2
                        currentY += box.measuredHeight + stackGap
                        box.enterX = 20f; box.enterY = 0f
                    }
                } else {
                    var rail = 0
                    var currentY = -safeHalfH
                    for (box in boxes) {
                        if (currentY + box.measuredHeight > safeHalfH) { rail++; currentY = -safeHalfH }
                        box.x = (rightEdge - rail * railStep) - box.measuredWidth / 2
                        box.y = currentY + box.measuredHeight / 2
                        currentY += box.measuredHeight + stackGap
                        box.enterX = 20f; box.enterY = 0f
                    }
                }
            }
        }
        2 -> {
            placeWithGlobalFit(boxes, width, height) {
                heroBox.x = 0f; heroBox.y = -height * 0.25f
                val before = boxes.subList(0, heroIndex)
                val after = boxes.subList(heroIndex + 1, boxes.size)
                if (before.isNotEmpty()) {
                    val kickerHeight = before.maxOf { it.measuredHeight }
                    val kickerWidth = before.sumOf { it.measuredWidth.toDouble() }.toFloat() + flowGap * (before.size - 1)
                    val kickerY = heroBox.y - heroBox.measuredHeight / 2 - stackGap - kickerHeight / 2
                    var currentX = heroBox.x - kickerWidth / 2
                    for (box in before) {
                        box.x = currentX + box.measuredWidth / 2
                        box.y = kickerY
                        currentX += box.measuredWidth + flowGap
                        box.enterX = 0f; box.enterY = -20f
                    }
                }
                val leftAnchor = heroBox.x - heroBox.measuredWidth * 0.25f - flowGap
                val rightAnchor = heroBox.x + heroBox.measuredWidth * 0.25f + flowGap
                var currentY = heroBox.y + heroBox.measuredHeight / 2 + stackGap
                var pair = 0
                while (pair < after.size) {
                    val left = after[pair]
                    val right = after.getOrNull(pair + 1)
                    val rowHeight = max(left.measuredHeight, right?.measuredHeight ?: 0f)
                    left.x = leftAnchor - left.measuredWidth / 2
                    left.y = currentY + left.measuredHeight / 2
                    left.enterX = -20f; left.enterY = 0f
                    if (right != null) {
                        right.x = rightAnchor + right.measuredWidth / 2
                        right.y = currentY + right.measuredHeight / 2
                        right.enterX = 20f; right.enterY = 0f
                    }
                    currentY += rowHeight + stackGap
                    pair += 2
                }
            }
        }
        3 -> {
            placeWithGlobalFit(boxes, width, height) {
                heroBox.x = 0f; heroBox.y = 0f
                val firstHero = min(heroIndex, if (secondaryHeroIndex >= 0) secondaryHeroIndex else heroIndex)
                val line1 = boxes.subList(0, firstHero + 1)
                val line2 = boxes.subList(firstHero + 1, boxes.size)
                val line1Height = line1.maxOf { it.measuredHeight }
                val line2Height = if (line2.isEmpty()) 0f else line2.maxOf { it.measuredHeight }
                val totalHeight = line1Height + stackGap + line2Height
                val line1Y = heroBox.y - totalHeight / 2 + line1Height / 2
                val line2Y = line1Y + line1Height / 2 + stackGap + line2Height / 2
                fun layLine(line: List<Box>, lineY: Float, enterX: Float): Float {
                    val lineWidth = line.sumOf { it.measuredWidth.toDouble() }.toFloat() + flowGap * (line.size - 1)
                    var currentX = -lineWidth / 2
                    for (box in line) {
                        box.x = currentX + box.measuredWidth / 2
                        box.y = lineY
                        currentX += box.measuredWidth + flowGap
                        box.enterX = enterX; box.enterY = 0f
                    }
                    return lineWidth
                }
                val line1Width = layLine(line1, line1Y, 30f)
                val line2Width = if (line2.isEmpty()) 0f else layLine(line2, line2Y, -30f)
                val offsetAmount = max(line1Width, line2Width) * 0.12f
                line1.forEach { it.x -= offsetAmount }
                line2.forEach { it.x += offsetAmount }
            }
        }
        else -> {
            placeWithGlobalFit(boxes, width, height) {
                val heroOnRight = heroIndex == boxes.size - 1
                val blockLeft = -width * 0.40f
                val blockRight = width * 0.40f
                var currentY = -height * 0.34f
                var pillarLeft = 0f
                var pillarBottom = 0f

                fun regionFor(rowTop: Float, pBottom: Float): Pair<Float, Float> =
                    if (rowTop < pBottom - 0.5f) {
                        if (heroOnRight) Pair(blockLeft, pillarLeft - flowGap) else Pair(pillarLeft + heroBox.measuredWidth + flowGap, blockRight)
                    } else blockLeft to blockRight

                fun flowWords(indices: List<Int>, isBeside: Boolean) {
                    var (left, right) = if (!isBeside) blockLeft to blockRight else regionFor(currentY, pillarBottom)
                    var currentX = left
                    var rowHeight = 0f
                    for (idx in indices) {
                        val box = boxes[idx]
                        if (currentX > left && currentX + box.measuredWidth > right) {
                            currentY += rowHeight + stackGap
                            if (isBeside) {
                                val (nl, nr) = regionFor(currentY, pillarBottom)
                                left = nl; right = nr
                            }
                            currentX = left
                            rowHeight = 0f
                        }
                        box.x = currentX + box.measuredWidth / 2
                        box.y = currentY + box.measuredHeight / 2
                        box.enterX = if (heroOnRight) -25f else 25f
                        box.enterY = 0f
                        currentX += box.measuredWidth + flowGap
                        rowHeight = max(rowHeight, box.measuredHeight)
                    }
                    if (indices.isNotEmpty()) currentY += rowHeight
                }

                flowWords((0 until heroIndex).toList(), false)
                currentY += stackGap
                pillarLeft = if (heroOnRight) blockRight - heroBox.measuredWidth else blockLeft
                heroBox.x = pillarLeft + heroBox.measuredWidth / 2
                heroBox.y = currentY + heroBox.measuredHeight / 2
                pillarBottom = currentY + heroBox.measuredHeight + stackGap
                flowWords(((heroIndex + 1) until boxes.size).toList(), true)
            }
        }
    }
}

private fun layoutFragmentCollage(boxes: List<Box>, heroIndex: Int, width: Float, height: Float, flowGap: Float, stackGap: Float, variant: Int) {
    val heroBox = boxes[heroIndex]
    for (i in boxes.indices) {
        if (i == heroIndex) continue
        val box = boxes[i]
        if (abs(round(box.rotation / (Math.PI / 2)) % 2).toInt() == 1) {
            val rw = box.measuredHeight
            box.measuredHeight = box.measuredWidth
            box.measuredWidth = rw
        }
        box.rotation = 0.0
    }
    data class Rect(val l: Float, val r: Float, val t: Float, val b: Float)
    fun separation(a: Rect, b: Rect) = max(max(a.l - b.r, b.l - a.r), max(a.t - b.b, b.t - a.b))

    placeWithGlobalFit(boxes, width, height) { gs ->
        heroBox.x = 0f; heroBox.y = 0f
        val baseRadius = hypot(heroBox.measuredWidth, heroBox.measuredHeight) / 2 + stackGap
        val count = max(1, boxes.size - 1)
        val squash = 0.65f
        val placed = ArrayList<Rect>()
        placed.add(Rect(heroBox.x - heroBox.measuredWidth / 2, heroBox.x + heroBox.measuredWidth / 2, heroBox.y - heroBox.measuredHeight / 2, heroBox.y + heroBox.measuredHeight / 2))
        var angle = (Math.PI / 4).toFloat()
        var supportIndex = 0
        for (i in boxes.indices) {
            if (i == heroIndex) continue
            val box = boxes[i]
            var radius = baseRadius
            when (variant) {
                1 -> radius += (35f + (supportIndex.toFloat() / count) * 150f) * gs
                2 -> radius += (if (supportIndex % 2 == 1) 140f else 50f) * gs
                else -> radius += (45f + ((supportIndex * 23) % 90)) * gs
            }
            supportIndex++
            var candidate = angle
            var rect = Rect(0f, 0f, 0f, 0f)
            var resolvedRadius = radius
            var placedClear = false
            for (ring in 0 until 14) {
                if (placedClear) break
                for (attempt in 0 until 400) {
                    rect = Rect(
                        cos(candidate) * resolvedRadius - box.measuredWidth / 2,
                        cos(candidate) * resolvedRadius + box.measuredWidth / 2,
                        sin(candidate) * resolvedRadius * squash - box.measuredHeight / 2,
                        sin(candidate) * resolvedRadius * squash + box.measuredHeight / 2
                    )
                    if (placed.all { separation(it, rect) >= flowGap }) { placedClear = true; break }
                    candidate += 0.07f
                }
                if (!placedClear) resolvedRadius += (36f + ring * 12) * gs
            }
            angle = candidate + 0.02f
            placed.add(rect)
            box.x = heroBox.x + cos(candidate) * resolvedRadius
            box.y = heroBox.y + sin(candidate) * resolvedRadius * squash
            box.layoutDirectionVertical = abs(cos(candidate)) >= abs(sin(candidate))
            box.enterX = cos(candidate) * -60f
            box.enterY = sin(candidate) * -60f
        }
    }
}

private fun layoutCrossStack(boxes: List<Box>, heroIndex: Int, width: Float, height: Float, flowGap: Float, stackGap: Float) {
    val heroBox = boxes[heroIndex]
    val topCount = floor(heroIndex / 2.0).toInt()
    val afterCount = boxes.size - 1 - heroIndex
    val rightCount = ceil(afterCount / 2.0).toInt()

    fun fillColumn(column: List<Box>): Float {
        if (column.isEmpty()) return 0f
        val available = max(0f, height * 0.46f - heroBox.measuredHeight / 2 - stackGap)
        if (available <= 0) return 0f
        val gaps = stackGap * (column.size - 1)
        val contentHeight = column.sumOf { it.measuredHeight.toDouble() }.toFloat()
        val target = available * 0.72f
        if (contentHeight + gaps < target) {
            val boost = min(2.2f, (target - gaps) / max(1f, contentHeight))
            for (box in column) {
                val capped = min(boost, (heroBox.fontScale * 0.6f) / box.fontScale)
                if (capped > 1.05f) {
                    box.fontScale *= capped
                    box.measuredWidth *= capped
                    box.measuredHeight *= capped
                }
            }
        }
        if (column.size < 2) return 0f
        val grown = column.sumOf { it.measuredHeight.toDouble() }.toFloat()
        val pitch = (available * 0.95f - grown) / (column.size - 1)
        return max(0f, min(stackGap * 2, pitch - stackGap))
    }

    placeWithGlobalFit(boxes, width, height) {
        heroBox.x = 0f; heroBox.y = 0f
        val topStretch = fillColumn(boxes.subList(0, topCount))
        val bottomStretch = fillColumn(boxes.subList(min(boxes.size, heroIndex + rightCount + 1), boxes.size))

        var currentX = heroBox.x - heroBox.measuredWidth / 2 - stackGap
        for (i in heroIndex - 1 downTo topCount) {
            val box = boxes[i]
            box.layoutDirectionVertical = false
            box.x = currentX - box.measuredWidth / 2
            box.y = heroBox.y + (if (i % 2 == 0) 10f else -10f)
            currentX -= box.measuredWidth + flowGap
            box.enterX = -30f; box.enterY = 0f
        }

        var currentY = heroBox.y - heroBox.measuredHeight / 2 - stackGap
        for (i in topCount - 1 downTo 0) {
            val box = boxes[i]
            box.layoutDirectionVertical = true
            box.x = heroBox.x + (if (i % 2 == 0) 15f else -15f)
            box.y = currentY - box.measuredHeight / 2
            currentY -= box.measuredHeight + stackGap + topStretch
            box.enterX = 0f; box.enterY = -30f
        }

        currentX = heroBox.x + heroBox.measuredWidth / 2 + stackGap
        for (i in heroIndex + 1..min(boxes.lastIndex, heroIndex + rightCount)) {
            val box = boxes[i]
            box.layoutDirectionVertical = false
            box.x = currentX + box.measuredWidth / 2
            box.y = heroBox.y + (if (i % 2 == 0) 10f else -10f)
            currentX += box.measuredWidth + flowGap
            box.enterX = 30f; box.enterY = 0f
        }

        currentY = heroBox.y + heroBox.measuredHeight / 2 + stackGap
        for (i in heroIndex + rightCount + 1 until boxes.size) {
            val box = boxes[i]
            box.layoutDirectionVertical = true
            box.x = heroBox.x + (if (i % 2 == 0) 15f else -15f)
            box.y = currentY + box.measuredHeight / 2
            currentY += box.measuredHeight + stackGap + bottomStretch
            box.enterX = 0f; box.enterY = 30f
        }
    }
}

private fun layoutPosterBlocks(boxes: MutableList<Box>, width: Float, height: Float, baseFontSize: Float, seed: Int, measurer: SonnetTextMeasurer) {
    val gap = (baseFontSize * 0.35f).coerceIn(16f, 40f)
    val chipGap = gap
    val lineGap = gap * 1.15f
    val canvasX = -width * 0.42f
    val canvasY = -height * 0.40f
    val canvasW = width * 0.84f
    val canvasH = height * 0.80f
    val isVertical = seed % 2 == 0 // horizontal flow when even, vertical when odd (folia: seed%2===0 horizontal -> inverted below matches folia's `%2===0 ? 'horizontal' : 'vertical'`)
    val orientationVertical = !isVertical
    val spaceU = if (!orientationVertical) canvasW else canvasH
    val spaceV = if (!orientationVertical) canvasH else canvasW

    data class Item(val zone: Box?, val group: List<Box>?)
    data class Placed(val box: Box, val u: Float, val v: Float, val uSize: Float, val vSize: Float, val scale: Float, val vertical: Boolean, var x: Float, var y: Float, var w: Float, var h: Float)

    fun attempt(globalScale: Float): Pair<List<Placed>, Float> {
        val items = ArrayList<Item>()
        val grp = ArrayList<Box>()
        for (b in boxes) {
            if (b.isHero || b.isSemiHero) {
                if (grp.isNotEmpty()) { items.add(Item(null, grp.toList())); grp.clear() }
                items.add(Item(b, null))
            } else grp.add(b)
        }
        if (grp.isNotEmpty()) items.add(Item(null, grp.toList()))

        val placements = ArrayList<Placed>()
        val floats = ArrayList<Pair<Float, Float>>()
        var vCursor = 0f
        var ownBandOnEndSide = ((seed shr 1) and 1) == 1

        fun dims(b: Box, applyGlobal: Float): FloatArray {
            val useVertical = orientationVertical && b.pVertW != null
            val w = (if (useVertical) b.pVertW!! else b.measuredWidth) * globalScale
            val h = (if (useVertical) b.pVertH!! else b.measuredHeight) * globalScale
            return floatArrayOf(w, h, (if (useVertical) b.pVertScale!! else b.fontScale))
        }

        fun prune() {
            floats.removeAll { it.second <= vCursor }
        }

        items.forEachIndexed { itemIdx, item ->
            prune()
            val group = item.group
            if (group != null) {
                val reservedU = floats.sumOf { it.first.toDouble() }.toFloat()
                val capacity = max(chipGap * 2, spaceU - reservedU)
                val uStart = reservedU
                data class Chip(val box: Box, val uSize: Float, val vSize: Float, val scale: Float, val vertical: Boolean, var shrink: Float = 1f)
                val chips = group.map { b ->
                    val d = dims(b, globalScale)
                    val fu = if (!orientationVertical) d[0] else d[1]
                    val fv = if (!orientationVertical) d[1] else d[0]
                    Chip(b, fu, fv, d[2], orientationVertical && b.pVertW != null)
                }
                val line = ArrayList<Chip>()
                var lineUsedU = 0f
                fun flush() {
                    if (line.isEmpty()) return
                    val lineV = line.maxOf { it.vSize * it.shrink }
                    val leftover = capacity - lineUsedU
                    val spread = if (line.size > 1 && leftover > 0) min(leftover / (line.size - 1), chipGap * 2.5f) else 0f
                    var uCur = uStart
                    for (chip in line) {
                        placements.add(
                            Placed(
                                chip.box, uCur, vCursor, chip.uSize * chip.shrink, chip.vSize * chip.shrink,
                                chip.scale * chip.shrink, chip.vertical, 0f, 0f, 0f, 0f
                            )
                        )
                        uCur += chip.uSize * chip.shrink + chipGap + spread
                    }
                    vCursor += lineV + lineGap
                    prune()
                    line.clear()
                    lineUsedU = 0f
                }
                for (chip in chips) {
                    val needed = lineUsedU + (if (line.isNotEmpty()) chipGap else 0f) + chip.uSize
                    if (needed > capacity && line.isNotEmpty()) flush()
                    if (chip.uSize > capacity) {
                        chip.shrink = max(0.5f, capacity / chip.uSize)
                        lineUsedU = 0f
                        line.add(chip)
                        flush()
                        continue
                    }
                    lineUsedU += (if (line.isNotEmpty()) chipGap else 0f) + chip.uSize
                    line.add(chip)
                }
                flush()
                return@forEachIndexed
            }

            val zone = item.zone!!
            vCursor = max(vCursor, max(0f, floats.maxOfOrNull { it.second } ?: 0f))
            floats.clear()
            val d = dims(zone, globalScale)
            val fu = if (!orientationVertical) d[0] else d[1]
            val fv = if (!orientationVertical) d[1] else d[0]
            val followedByGroup = items.getOrNull(itemIdx + 1)?.group != null
            val zoneShrink = min(1f, min((spaceU * (if (followedByGroup) 0.62f else 0.9f)) / fu, (spaceV * 0.66f) / fv))
            val uSize = fu * zoneShrink
            val vSize = fv * zoneShrink
            val u = when {
                items.size == 1 -> (spaceU - uSize) / 2
                followedByGroup -> 0f
                ownBandOnEndSide -> spaceU - uSize
                else -> 0f
            }
            placements.add(Placed(zone, u, vCursor, uSize, vSize, d[2] * globalScale * zoneShrink, orientationVertical && zone.pVertW != null, 0f, 0f, 0f, 0f))
            if (followedByGroup) {
                floats.add(uSize + chipGap to vCursor + vSize + lineGap)
            } else {
                vCursor += vSize + lineGap
                ownBandOnEndSide = !ownBandOnEndSide
            }
        }
        val vTotal = placements.maxOfOrNull { it.v + it.vSize } ?: 0f
        return placements to vTotal
    }

    var attemptResult = attempt(1f)
    for (gs in floatArrayOf(0.92f, 0.84f, 0.76f, 0.68f, 0.6f, 0.52f)) {
        if (attemptResult.second <= spaceV + 0.5f) break
        attemptResult = attempt(gs)
    }
    if (attemptResult.second > spaceV) {
        val fit = spaceV / attemptResult.second
        val shrunk = attemptResult.first.map { Placed(it.box, it.u * fit, it.v * fit, it.uSize * fit, it.vSize * fit, it.scale * fit, it.vertical, 0f, 0f, 0f, 0f) }
        attemptResult = shrunk to spaceV
    }
    val vShift = max(0f, (spaceV - attemptResult.second) / 2f)
    for (p in attemptResult.first) {
        val v = p.v + vShift
        val sx: Float
        val sy: Float
        val sw: Float
        val sh: Float
        if (!orientationVertical) {
            sx = canvasX + p.u; sy = canvasY + v; sw = p.uSize; sh = p.vSize
        } else {
            sx = canvasX + canvasW - v - p.vSize; sy = canvasY + p.u; sw = p.vSize; sh = p.uSize
        }
        val box = p.box
        // Write scaled fontScale; measured footprint stored on box for final placement output.
        box.fontScale = p.scale
        box.measuredWidth = sw
        box.measuredHeight = sh
        box.x = sx + sw / 2
        box.y = sy + sh / 2
        box.rotation = 0.0
        box.layoutDirectionVertical = orientationVertical
        box.enterX = if (!orientationVertical) {
            (if (box.x < 0) -1f else 1f) * min(28f, baseFontSize * 0.45f)
        } else min(18f, baseFontSize * 0.25f)
        box.enterY = if (!orientationVertical) {
            min(18f, baseFontSize * 0.25f)
        } else (if (box.y < 0) -1f else 1f) * min(28f, baseFontSize * 0.45f)
        if (p.vertical) box.vertical = true
    }
}

internal fun resolvePlacements(
    linesSegments: List<List<SonnetSegment>>,
    shotKind: SonnetMath.ShotKind,
    width: Float,
    height: Float,
    baseFontSize: Float,
    measurer: SonnetTextMeasurer
): List<Placement> {
    val segments = linesSegments.flatten()
    if (segments.isEmpty()) return emptyList()

    var offset = 0
    val heroIndices = HashSet<Int>()
    val semiHeroIndices = HashSet<Int>()
    for (lineSegs in linesSegments) {
        val localHero = findHeroIndex(lineSegs)
        heroIndices.add(offset + localHero)
        findSemiHeroIndices(lineSegs, localHero).forEach { semiHeroIndices.add(offset + it) }
        offset += lineSegs.size
    }

    val heroIndex = findHeroIndex(segments)
    val midpoints = segments.map { (it.startTime + it.endTime) / 2.0 }
    val timelineStart = midpoints.minOrNull() ?: 0.0
    val timelineEnd = midpoints.maxOrNull() ?: 1.0
    val timelineDuration = timelineEnd - timelineStart
    val phases = midpoints.mapIndexed { i, mid -> if (timelineDuration > 0.001) ((mid - timelineStart) / timelineDuration).toFloat() else (i.toFloat() / max(1, segments.size - 1)) }
    val heroPhase = phases[heroIndex]

    val layoutVariantSeed = segments.sumOf { (it.text.trim().length).coerceAtLeast(1) } + segments.size
    val posterLayoutSeed = SonnetMath.fnvHash(segments.joinToString("␟") { it.text })
    var editorialVariant = layoutVariantSeed % 5
    val ribbonVariant = layoutVariantSeed % 3
    val tableauVariant = layoutVariantSeed % 4
    val collageVariant = layoutVariantSeed % 3

    var secondaryHeroIndex = -1
    if (editorialVariant == 3 && segments.size > 2) {
        var bestScore = Double.NEGATIVE_INFINITY
        segments.forEachIndexed { index, seg ->
            if (index == heroIndex || !seg.isWordLike || visibleLen(seg) == 0) return@forEachIndexed
            val bonus = if (abs(index - heroIndex) > 1) 50 else 0
            val score = scoreHero(seg) + bonus
            if (score > bestScore) { bestScore = score; secondaryHeroIndex = index }
        }
        if (secondaryHeroIndex == -1) editorialVariant = 0
    } else if (editorialVariant == 3) {
        editorialVariant = 0
    } else if (editorialVariant == 4 && segments.size < 2) {
        editorialVariant = 2
    }

    val boxes = segments.mapIndexed { index, seg ->
        val isHero = heroIndices.contains(index) || (index == secondaryHeroIndex && shotKind == SonnetMath.ShotKind.EDITORIAL_COLUMN && editorialVariant == 3)
        val isSemiHero = semiHeroIndices.contains(index) && !isHero
        val isEmphasized = isHero || isSemiHero
        var heroFontScale = 1.0f
        var supportFontScale = 1.0f
        var vertical = false
        var rotation = 0.0

        when (shotKind) {
            SonnetMath.ShotKind.EDITORIAL_COLUMN -> {
                when (editorialVariant) {
                    3 -> { heroFontScale = 3.8f; supportFontScale = 1.3f }
                    4 -> { heroFontScale = 4.2f; supportFontScale = 1.25f; vertical = isEmphasized }
                    else -> {
                        heroFontScale = if (editorialVariant == 2) 3.2f else 4.0f
                        supportFontScale = 1.2f
                        vertical = isEmphasized && editorialVariant != 2
                    }
                }
            }
            SonnetMath.ShotKind.TYPE_IMPACT -> { heroFontScale = 5.5f; supportFontScale = 1.5f }
            SonnetMath.ShotKind.FRAGMENT_COLLAGE -> {
                heroFontScale = 3.2f; supportFontScale = 1.35f
                vertical = isSemiHero || index % 4 == 0
            }
            SonnetMath.ShotKind.TRACKING_RIBBON -> { heroFontScale = 3.5f; supportFontScale = 1.5f }
            SonnetMath.ShotKind.MASK_REVEAL -> { heroFontScale = 4.5f; supportFontScale = 1.6f; vertical = isEmphasized }
            SonnetMath.ShotKind.POSTER_BLOCKS -> { heroFontScale = 4.4f; supportFontScale = 1.15f }
            SonnetMath.ShotKind.QUIET_TABLEAU -> {
                heroFontScale = 3.0f; supportFontScale = 1.15f
                vertical = isEmphasized && (tableauVariant == 0 || tableauVariant == 1)
            }
        }

        var fontScale = if (isHero) heroFontScale else if (isSemiHero) max(supportFontScale * 1.35f, heroFontScale * 0.72f) else supportFontScale
        val chars = if (seg.graphemes.isNotEmpty()) seg.graphemes.map { it.char } else seg.text.map { it.toString() }
        val nonSpaceChars = chars.filter { it.isNotBlank() }
        if (vertical && nonSpaceChars.size > 1 && !SonnetProgramCompiler.isCjk(seg.text)) {
            vertical = false
            rotation += Math.PI / 2
        }

        var targetFontSize = baseFontSize * fontScale
        val weight = if (isEmphasized) 900 else 700
        val horizontalAdvance = chars.sumOf { max(targetFontSize * 0.2f, measurer.measure(it, targetFontSize, weight)).toDouble() }.toFloat()
        var measuredWidth = horizontalAdvance
        var measuredHeight = targetFontSize * 1.2f
        if (vertical) {
            measuredWidth = nonSpaceChars.maxOfOrNull { max(targetFontSize * 0.2f, measurer.measure(it, targetFontSize, weight)) } ?: targetFontSize
            measuredHeight = max(1, chars.size) * targetFontSize * 0.9f
        } else if (rotation != 0.0) {
            measuredWidth = targetFontSize * 1.2f
            measuredHeight = horizontalAdvance
        }

        val maxW = width * 0.82f
        val maxH = height * 0.82f
        var fitScale = 1.0f
        if (measuredWidth > maxW) fitScale = min(fitScale, maxW / measuredWidth)
        if (measuredHeight > maxH) fitScale = min(fitScale, maxH / measuredHeight)
        if (fitScale < 1.0f) {
            targetFontSize *= fitScale
            fontScale *= fitScale
            measuredWidth *= fitScale
            measuredHeight *= fitScale
        }

        var pVertW: Float? = null
        var pVertH: Float? = null
        var pVertScale: Float? = null
        if (shotKind == SonnetMath.ShotKind.POSTER_BLOCKS && SonnetProgramCompiler.isCjk(seg.text)) {
            val colAdv = nonSpaceChars.map { max(targetFontSize * 0.2f, measurer.measure(it, targetFontSize, weight)) }
            var cw = colAdv.maxOrNull() ?: targetFontSize
            var ch = max(1, chars.size) * targetFontSize * 0.9f
            val vf = min(1f, min(maxW / cw, maxH / ch))
            cw *= vf; ch *= vf
            pVertW = cw; pVertH = ch; pVertScale = fontScale * vf
        }

        Box(
            index = index,
            isHero = isHero,
            isSemiHero = isSemiHero,
            fontScale = fontScale,
            measuredWidth = measuredWidth,
            measuredHeight = measuredHeight,
            vertical = vertical,
            layoutDirectionVertical = vertical,
            timingPhase = phases[index],
            rotation = rotation,
            pVertW = pVertW, pVertH = pVertH, pVertScale = pVertScale
        )
    }

    val mutableBoxes = boxes.toMutableList()
    val heroBox = mutableBoxes.getOrNull(heroIndex)
    if (heroBox != null) {
        val (flowGap, stackGap) = flowGaps(baseFontSize)
        when (shotKind) {
            SonnetMath.ShotKind.POSTER_BLOCKS -> layoutPosterBlocks(mutableBoxes, width, height, baseFontSize, posterLayoutSeed, measurer)
            SonnetMath.ShotKind.QUIET_TABLEAU -> layoutQuietTableau(mutableBoxes, heroIndex, width, height, stackGap, flowGap, tableauVariant)
            SonnetMath.ShotKind.TRACKING_RIBBON -> layoutTrackingRibbon(mutableBoxes, heroIndex, width, height, flowGap, ribbonVariant)
            SonnetMath.ShotKind.EDITORIAL_COLUMN -> layoutEditorialColumn(mutableBoxes, heroIndex, secondaryHeroIndex, width, height, flowGap, stackGap, editorialVariant)
            SonnetMath.ShotKind.FRAGMENT_COLLAGE -> layoutFragmentCollage(mutableBoxes, heroIndex, width, height, flowGap, stackGap, collageVariant)
            else -> layoutCrossStack(mutableBoxes, heroIndex, width, height, flowGap, stackGap)
        }

        heroBox.enterX = 0f
        heroBox.enterY = height * 0.15f

        val decorations = ArrayList<Box>()
        if (shotKind != SonnetMath.ShotKind.QUIET_TABLEAU && shotKind != SonnetMath.ShotKind.POSTER_BLOCKS) {
            val allHeroes = mutableBoxes.filter { it.isHero }
            allHeroes.forEachIndexed { idx, hBox ->
                decorations.add(
                    hBox.copyAsDecoration(
                        fontScale = max(2.8f, min(hBox.fontScale * 3.5f, 5.5f)),
                        x = hBox.x - width * (0.1f - idx * 0.03f),
                        y = hBox.y - height * (0.05f - idx * 0.02f),
                        rotation = -0.15 + (if (idx % 2 == 0) 0.0 else 0.05),
                        enterX = -width * 0.05f,
                        enterY = -height * 0.05f
                    )
                )
            }
            if (mutableBoxes.size > 1 && allHeroes.isNotEmpty()) {
                val decSrc = if (mutableBoxes.last().isHero) mutableBoxes.first() else mutableBoxes.last()
                decorations.add(
                    decSrc.copyAsDecoration(
                        fontScale = max(1.8f, min(allHeroes[0].fontScale * 2.2f, 3.5f)),
                        x = allHeroes[0].x + width * 0.25f,
                        y = allHeroes[0].y + height * 0.15f,
                        rotation = 0.08,
                        enterX = width * 0.05f,
                        enterY = height * 0.05f
                    )
                )
            }
        }
        mutableBoxes.addAll(0, decorations)
    }

    return mutableBoxes.map { box ->
        val seg = segments[box.index]
        val role = box.roleOverride ?: when {
            box.isHero -> SonnetRole.HERO
            box.isSemiHero -> SonnetRole.SEMI_HERO
            else -> SonnetRole.SUPPORT
        }
        val fontSize = baseFontSize * box.fontScale
        val weight = roleWeight(role)
        val useVertical = box.vertical && role != SonnetRole.DECORATION && seg.text != "♪"
        val displayW: Float
        val displayH: Float
        if (box.roleOverride == SonnetRole.DECORATION || useVertical || box.rotation != 0.0) {
            if (useVertical) {
                val chars = seg.text.map { it.toString() }.filter { it.isNotBlank() }
                val advs = chars.map { max(fontSize * 0.2f, measurer.measure(it, fontSize, weight)) }
                displayW = advs.maxOrNull() ?: fontSize
                displayH = max(1, chars.size) * fontSize * 0.9f
            } else {
                val adv = seg.text.map { max(fontSize * 0.2f, measurer.measure(it.toString(), fontSize, weight)) }.sum()
                displayW = if (box.rotation != 0.0) fontSize * 1.2f else adv
                displayH = if (box.rotation != 0.0) adv else fontSize * 1.2f
            }
        } else {
            displayW = box.measuredWidth
            displayH = box.measuredHeight
        }

        Placement(
            segmentIndex = box.index,
            role = role,
            fontScale = box.fontScale,
            measuredWidth = displayW,
            measuredHeight = displayH,
            x = box.x,
            y = box.y,
            rotation = box.rotation,
            enterX = box.enterX,
            enterY = box.enterY,
            vertical = useVertical,
            layoutDirectionVertical = box.layoutDirectionVertical,
            timingPhase = box.timingPhase - heroPhase
        )
    }
}

private fun Box.copyAsDecoration(
    fontScale: Float, x: Float, y: Float, rotation: Double, enterX: Float, enterY: Float
) = Box(
    index = index, isHero = false, isSemiHero = false,
    fontScale = fontScale, measuredWidth = measuredWidth, measuredHeight = measuredHeight,
    vertical = false, layoutDirectionVertical = false, timingPhase = timingPhase,
    x = x, y = y, rotation = rotation, enterX = enterX, enterY = enterY,
    roleOverride = SonnetRole.DECORATION
)

internal class GlyphPlacement(
    val char: String,
    val baseX: Float,
    val baseY: Float,
    val enterX: Float,
    val enterY: Float,
    val entryRotation: Float,
    val startTime: Double,
    val settleTime: Double,
    val advance: Float
)

internal fun resolveGlyphMotionDuration(shotStart: Double, shotEnd: Double): Double {
    val shotDuration = max(0.001, shotEnd - shotStart)
    val preferred = min(1.8, max(0.65, shotDuration * 0.42))
    return min(preferred, shotDuration * 0.72)
}

internal fun buildGlyphPlacements(
    segment: SonnetSegment,
    placement: Placement,
    fontSize: Float,
    weight: Int,
    shotStart: Double,
    shotEnd: Double,
    measurer: SonnetTextMeasurer
): List<GlyphPlacement> {
    val fallbackChars = segment.text.map { it.toString() }
    val gs: List<GraphemeTiming> = if (segment.graphemes.isNotEmpty()) segment.graphemes else {
        val unit = (segment.endTime - segment.startTime) / max(1, fallbackChars.size)
        fallbackChars.mapIndexed { i, c -> GraphemeTiming(c, segment.startTime + unit * i, segment.startTime + unit * (i + 1)) }
    }
    val advances = gs.map {
        if (placement.vertical) fontSize * 0.9f
        else max(fontSize * 0.2f, measurer.measure(it.char, fontSize, weight))
    }
    val totalAdvance = advances.sum()
    val motionDuration = resolveGlyphMotionDuration(shotStart, shotEnd)
    var cursor = -totalAdvance / 2f
    val cosR = cos(placement.rotation)
    val sinR = sin(placement.rotation)
    return gs.mapIndexed { index, g ->
        val advance = advances[index]
        val localX = if (placement.vertical) 0f else cursor + advance / 2f
        val localY = if (placement.vertical) cursor + advance / 2f else 0f
        cursor += advance
        val stagger = if (index % 2 == 0) -1f else 1f
        val enterX = placement.enterX + (if (placement.vertical) stagger * fontSize * 0.28f else 0f)
        val enterY = placement.enterY + (if (placement.vertical) 0f else stagger * fontSize * 0.24f)
        GlyphPlacement(
            char = g.char,
            baseX = placement.x + (localX * cosR - localY * sinR).toFloat(),
            baseY = placement.y + (localX * sinR + localY * cosR).toFloat(),
            enterX = enterX,
            enterY = enterY,
            entryRotation = stagger * (if (isEmphasisRole(placement.role)) 0.055f else 0.035f),
            startTime = g.startTime,
            settleTime = max(g.startTime, g.startTime + motionDuration),
            advance = advance
        )
    }
}
