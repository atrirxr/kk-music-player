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

import java.text.BreakIterator
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

data class LyricWord(val text: String, val startTime: Double, val endTime: Double)

data class SonnetLine(
    val startTime: Double,
    val endTime: Double,
    val text: String,
    val words: List<LyricWord> = emptyList(),
    val isChorus: Boolean = false,
    val translation: String? = null,
    val romanization: String? = null
)

data class GraphemeTiming(val char: String, val startTime: Double, val endTime: Double)

data class SonnetSegment(
    val text: String,
    val startOffset: Int,
    val endOffset: Int,
    val startTime: Double,
    val endTime: Double,
    val graphemes: List<GraphemeTiming>,
    val isWordLike: Boolean
)

data class SonnetCompiledLine(
    val sourceIndex: Int,
    val line: SonnetLine,
    val renderEndTime: Double,
    val segments: List<SonnetSegment>
)

data class SonnetCue(val at: Double, val duration: Double)

data class SonnetShot(
    val id: String,
    val kind: SonnetMath.ShotKind,
    val startTime: Double,
    val endTime: Double,
    val lines: List<SonnetCompiledLine>,
    val cues: List<SonnetCue>,
    val cameraX: Double,
    val cameraY: Double,
    val cameraZoom: Double,
    val cameraRotation: Double
)

data class SonnetTransition(
    val kind: SonnetMath.TransitionKind,
    val startTime: Double,
    val endTime: Double
)

data class SonnetParagraph(
    val id: String,
    val kind: SonnetMath.ParagraphKind,
    val startTime: Double,
    val endTime: Double,
    val lines: List<SonnetCompiledLine>,
    val shots: List<SonnetShot>,
    val transitionOut: SonnetTransition?
)

data class SonnetProgram(
    val seed: String,
    val paragraphs: List<SonnetParagraph>
) {
    fun paragraphIndexAt(time: Double): Int {
        for (i in paragraphs.indices.reversed()) {
            if (time >= paragraphs[i].startTime) return i
        }
        return 0
    }

    private fun activeLineAt(time: Double): SonnetLine? {
        var current: SonnetLine? = null
        for (p in paragraphs) {
            for (c in p.lines) {
                if (time >= c.line.startTime) current = c.line else break
            }
        }
        return current
    }

    fun activeLineTextAt(time: Double): String? {
        val line = activeLineAt(time) ?: return null
        return if (time <= line.endTime) line.text else null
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

object LrcParser {
    private val lineTagRegex = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?\]""")
    private val inlineTagRegex = Regex("""<(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?>""")
    private val metaTagRegex = Regex("""^\[[a-zA-Z#][^\]]*\]""")
    private val offsetRegex = Regex("""\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)

    private fun tagSeconds(match: MatchResult): Double {
        val m = match.groupValues[1].toDouble()
        val s = match.groupValues[2].toDouble()
        val fracStr = match.groupValues[3]
        val frac = when {
            fracStr.isEmpty() -> 0.0
            fracStr.length == 3 -> fracStr.toDouble() / 1000.0
            fracStr.length == 2 -> fracStr.toDouble() / 100.0
            else -> fracStr.toDouble() / 10.0
        }
        return m * 60.0 + s + frac
    }

    private fun parseSingleLine(rawLine: String): Pair<List<Double>, Pair<String, List<LyricWord>>> {
        val lineMatches = lineTagRegex.findAll(rawLine).toList()
        val times = lineMatches.map(::tagSeconds)
        if (times.isEmpty()) return emptyList<Double>() to ("" to emptyList<LyricWord>())

        val firstTagEnd = lineMatches.last().range.last + 1
        val body = rawLine.substring(firstTagEnd)
        val inlineMatches = inlineTagRegex.findAll(body).toList()
        if (inlineMatches.isEmpty()) {
            return times to (body.trim() to emptyList<LyricWord>())
        }

        val plain = StringBuilder()
        val words = ArrayList<LyricWord>()
        var cursor = 0
        val pieces = ArrayList<Pair<String, Double>>()
        for (m in inlineMatches) {
            if (m.range.first > cursor) {
                pieces.add(body.substring(cursor, m.range.first) to Double.NaN)
            }
            pieces.add("" to tagSeconds(m))
            cursor = m.range.last + 1
        }
        if (cursor < body.length) pieces.add(body.substring(cursor) to Double.NaN)

        var pendingStart: Double? = null
        var pendingText = StringBuilder()
        for ((text, t) in pieces) {
            if (!t.isNaN()) {
                if (pendingStart != null) {
                    val chunk = pendingText.toString()
                    if (chunk.isNotBlank()) words.add(LyricWord(chunk, pendingStart, t))
                    plain.append(chunk)
                    pendingText = StringBuilder()
                }
                pendingStart = t
            } else {
                pendingText.append(text)
            }
        }
        if (pendingText.isNotEmpty()) {
            val chunk = pendingText.toString()
            if (chunk.isNotBlank()) {
                words.add(LyricWord(chunk, pendingStart ?: times.first(), (pendingStart ?: times.first()) + 1.0))
            }
            plain.append(chunk)
        }
        return times to (plain.toString().trim() to words)
    }

    fun parseLrc(raw: String, durationSec: Double = 0.0): List<SonnetLine> {
        val clean = raw.removePrefix("\uFEFF")
        val offsetMs = offsetRegex.find(clean)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
        val offsetSec = offsetMs / 1000.0

        data class Draft(val start: Double, val text: String, val words: List<LyricWord>, val endOverride: Double?)
        val drafts = ArrayList<Draft>()
        for (lineRaw in clean.lines()) {
            val (starts, bodyPair) = parseSingleLine(lineRaw)
            val (text, words) = bodyPair
            if (starts.isEmpty() || text.isBlank()) continue
            for (st in starts) {
                drafts.add(Draft(max(0.0, st + offsetSec), text, words, null))
            }
        }
        drafts.sortBy { it.start }
        val groups = ArrayList<MutableList<Draft>>()
        for (d in drafts) {
            val lastGroup = groups.lastOrNull()
            if (lastGroup != null && kotlin.math.abs(d.start - lastGroup.first().start) <= 0.001) {
                lastGroup.add(d)
            } else {
                groups.add(mutableListOf(d))
            }
        }

        val result = ArrayList<SonnetLine>(groups.size)
        for (i in groups.indices) {
            val group = groups[i]
            val first = group.first()
            val distinctTexts = group.map { it.text }.distinct()
            val text = distinctTexts.first()
            val translation = distinctTexts.drop(1).takeIf { it.isNotEmpty() }?.joinToString(" / ")
            val words = first.words
            val nextStart = groups.getOrNull(i + 1)?.first()?.start
            val readingCap = textLengthCap(text)
            val rawEnd = if (words.isNotEmpty()) {
                max(first.start, words.last().endTime + offsetSec)
            } else if (nextStart != null) {
                val gap = nextStart - first.start
                if (gap > readingCap && gap > 5.0) first.start + readingCap else nextStart
            } else {
                first.start + max(2.5, min(9.0, text.length * 0.3))
            }

            val endTime = when {
                nextStart == null -> {
                    val natural = max(rawEnd, first.start + 1.5)
                    if (durationSec > first.start + 0.5) min(natural, durationSec) else natural
                }
                rawEnd >= nextStart || nextStart - rawEnd <= 3.0 -> nextStart
                else -> rawEnd
            }
            val shiftedWords = if (offsetSec == 0.0) words else words.map {
                LyricWord(it.text, max(0.0, it.startTime + offsetSec), max(0.0, it.endTime + offsetSec))
            }
            result.add(SonnetLine(first.start, max(first.start + 0.08, endTime), text, shiftedWords, translation = translation))
        }
        return result
    }

    private fun textLengthCap(text: String) = text.length * 0.5 + 2.0

    fun fromPlainText(raw: String, durationSec: Double = 0.0): List<SonnetLine> {
        val lines = raw.lines().map { it.trim() }.filter { it.isNotEmpty() && !metaTagRegex.matches(it) }
        if (lines.isEmpty()) return emptyList()
        val span = if (durationSec > lines.size * 1.2) durationSec else lines.size * 4.0
        val step = span * 0.88 / lines.size
        return lines.mapIndexed { i, text ->
            SonnetLine(i * step, i * step + step * 0.86, text)
        }
    }

    fun looksLikeLrc(raw: String): Boolean = lineTagRegex.containsMatchIn(raw)
}

internal fun computeRenderEndTime(line: SonnetLine): Double {
    val lastWordEnd = line.words.lastOrNull()?.endTime ?: line.endTime
    val rawDuration = max(0.0, line.endTime - line.startTime)
    if (rawDuration < 0.10) return max(line.endTime, line.startTime + 0.067)
    if (rawDuration < 0.18) {
        val passStart = max(lastWordEnd, line.startTime) + 0.03
        val exitStart = max(max(line.startTime + 0.045 + 0.01, passStart), line.endTime - 0.04)
        return max(line.endTime, exitStart + 0.04)
    }
    val exitDuration = min(0.32, max(0.18, max(rawDuration, 0.12) * 0.18))
    val passStart = max(lastWordEnd, line.startTime) + 0.06
    val exitStart = max(passStart, line.endTime - exitDuration)
    return max(line.endTime, exitStart + exitDuration)
}

internal fun splitGraphemes(text: String): List<String> {
    if (text.isEmpty()) return emptyList()
    val out = ArrayList<String>()
    val it = BreakIterator.getCharacterInstance(Locale.ROOT)
    it.setText(text)
    var start = it.first()
    var end = it.next()
    while (end != BreakIterator.DONE) {
        out.add(text.substring(start, end))
        start = end
        end = it.next()
    }
    return out
}

private val PUNCT_ONLY = Regex("""^[\s\p{P}\p{S}]+$""")

private fun isWordLikeText(text: String): Boolean = !PUNCT_ONLY.matches(text)

internal fun buildLineGraphemeTimeline(line: SonnetLine): List<GraphemeTiming> {
    val chars = splitGraphemes(line.text)
    if (chars.isEmpty()) return emptyList()
    val lineEnd = max(line.startTime + 0.05, line.endTime)
    if (line.words.isEmpty()) {
        val unit = (lineEnd - line.startTime) / chars.size
        return chars.mapIndexed { i, c ->
            GraphemeTiming(c, line.startTime + unit * i, if (i == chars.lastIndex) lineEnd else line.startTime + unit * (i + 1))
        }
    }

    val timeline = arrayOfNulls<GraphemeTiming>(chars.size)
    var cursor = 0
    var lastResolved = line.startTime
    for (w in line.words) {
        val wChars = splitGraphemes(w.text)
        if (wChars.isEmpty()) continue
        var matched = -1
        var search = cursor
        while (search <= chars.size - wChars.size) {
            var ok = true
            for (k in wChars.indices) {
                if (chars[search + k] != wChars[k]) { ok = false; break }
            }
            if (ok) { matched = search; break }
            search++
        }
        val startIdx = if (matched >= 0) matched else cursor
        val endIdx = min(startIdx + wChars.size, chars.size)
        for (g in cursor until startIdx) {
            timeline[g] = GraphemeTiming(chars[g], w.startTime, w.startTime)
        }
        val unit = max(0.0, w.endTime - w.startTime) / wChars.size
        for (k in 0 until endIdx - startIdx) {
            val st = w.startTime + unit * k
            val en = if (k == wChars.lastIndex) max(st, w.endTime) else st + unit
            timeline[startIdx + k] = GraphemeTiming(chars[startIdx + k], st, en)
            lastResolved = max(lastResolved, en)
        }
        cursor = max(cursor, endIdx)
    }
    for (i in timeline.indices) {
        if (timeline[i] == null) timeline[i] = GraphemeTiming(chars[i], lastResolved, lastResolved)
    }
    return timeline.filterNotNull()
}

private fun segmentWordsRaw(text: String): List<Triple<String, Int, Boolean>> {
    val parts = ArrayList<Triple<String, Int, Boolean>>()
    val it = BreakIterator.getWordInstance(Locale.getDefault())
    it.setText(text)
    var start = it.first()
    var end = it.next()
    while (end != BreakIterator.DONE) {
        val piece = text.substring(start, end)
        if (piece.isNotBlank()) {
            parts.add(Triple(piece, start, isWordLikeText(piece)))
        }
        start = end
        end = it.next()
    }
    return parts
}

fun buildSonnetSemanticSegments(line: SonnetLine): List<SonnetSegment> {
    if (line.text.isBlank()) return emptyList()
    val timeline = buildLineGraphemeTimeline(line)
    val chars = splitGraphemes(line.text)
    val offsets = IntArray(chars.size + 1)
    for (i in chars.indices) offsets[i + 1] = offsets[i] + chars[i].length

    val parts = segmentWordsRaw(line.text)
    val rawSegments = parts.mapIndexed { index, (part, startOff, wordLike) ->
        val endOff = if (index + 1 < parts.size) parts[index + 1].second else line.text.length
        val indices = ArrayList<Int>()
        for (gi in chars.indices) {
            if (offsets[gi + 1] > startOff && offsets[gi] < endOff) indices.add(gi)
        }
        val gs = indices.mapNotNull { timeline.getOrNull(it) }
        SonnetSegment(
            text = part,
            startOffset = startOff,
            endOffset = endOff,
            startTime = gs.firstOrNull()?.startTime ?: line.startTime,
            endTime = gs.lastOrNull()?.endTime ?: line.endTime,
            graphemes = gs,
            isWordLike = wordLike
        )
    }

    val sticky = ArrayList<SonnetSegment>()
    for (seg in rawSegments) {
        val prev = sticky.lastOrNull()
        if (prev != null && !seg.isWordLike) {
            sticky[sticky.lastIndex] = prev.copy(
                text = prev.text + seg.text,
                endOffset = seg.endOffset,
                endTime = max(prev.endTime, seg.endTime),
                graphemes = prev.graphemes + seg.graphemes
            )
        } else {
            sticky.add(seg)
        }
    }
    return sticky
}

object SonnetProgramCompiler {
    private val SHOT_KINDS = SonnetMath.ShotKind.values()
    private val TRANSITION_KINDS = SonnetMath.TransitionKind.values()
    private val CJK_OR_WORD = Regex("""[\u4e00-\u9fff\u3040-\u30ff\uac00-\ud7af]""")
    private val PUNCT_STRONG = Regex("""[!?！？…]""")

    private fun <T> chooseWithoutRepeat(choices: List<T>, seed: String, previous: T?): T {
        val start = (SonnetMath.fnvHash(seed).toLong() and 0xffffffffL).mod(choices.size.toLong()).toInt()
        for (offset in choices.indices) {
            val candidate = choices[(start + offset) % choices.size]
            if (candidate != previous) return candidate
        }
        return choices[start]
    }

    private fun median(values: List<Double>): Double {
        if (values.isEmpty()) return 0.5
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 0) (sorted[mid - 1] + sorted[mid]) / 2.0 else sorted[mid]
    }

    private fun paragraphGapThreshold(lines: List<SonnetLine>): Double {
        val gaps = lines.drop(1).mapIndexed { i, l -> l.startTime - min(computeRenderEndTime(lines[i]), l.startTime) }.filter { it > 0 }
        return max(1.25, min(3.5, median(gaps) * 2.5))
    }

    private data class Draft(val lines: MutableList<SonnetCompiledLine>)

    private fun splitOversized(draft: List<SonnetCompiledLine>): List<List<SonnetCompiledLine>> {
        val out = ArrayList<List<SonnetCompiledLine>>()
        var remaining = draft
        var guard = 0
        while (remaining.size > 6 || (remaining.size > 1 && (remaining.last().renderEndTime - remaining.first().line.startTime) > 18.0)) {
            if (guard++ > 1000) break
            var bestIdx = min(4, remaining.size - 1)
            var bestGap = Double.NEGATIVE_INFINITY
            for (i in 2 until remaining.size - 1) {
                val gap = remaining[i].line.startTime - remaining[i - 1].renderEndTime
                if (!gap.isNaN() && gap > bestGap) { bestGap = gap; bestIdx = i }
            }
            val splitIndex = max(1, bestIdx)
            out.add(remaining.subList(0, splitIndex))
            remaining = remaining.subList(splitIndex, remaining.size)
        }
        if (remaining.isNotEmpty()) out.add(remaining)
        return out
    }

    private fun classifyParagraph(lines: List<SonnetCompiledLine>, index: Int, total: Int): SonnetMath.ParagraphKind {
        if (lines.any { it.line.isChorus }) return SonnetMath.ParagraphKind.CHORUS
        if (index == total - 1) return SonnetMath.ParagraphKind.OUTRO
        val duration = lines.last().renderEndTime - lines.first().line.startTime
        val segmentCount = lines.sumOf { l -> l.segments.count { it.isWordLike } }
        val punctCount = lines.sumOf { l -> PUNCT_STRONG.findAll(l.line.text).count() }
        if (duration <= 3.5 || segmentCount <= 3) return SonnetMath.ParagraphKind.BREATH
        if (punctCount >= 2 || segmentCount / max(duration, 1.0) > 2.5) return SonnetMath.ParagraphKind.LIFT
        return SonnetMath.ParagraphKind.VERSE
    }

    private fun groupShotLines(lines: List<SonnetCompiledLine>, maxLines: Int, maxSeconds: Double): List<List<SonnetCompiledLine>> {
        val groups = ArrayList<List<SonnetCompiledLine>>()
        var cur = ArrayList<SonnetCompiledLine>()
        var groupStart = 0.0
        for (line in lines) {
            if (cur.isEmpty()) {
                cur.add(line)
                groupStart = line.line.startTime
            } else {
                val dur = line.renderEndTime - groupStart
                if (cur.size < maxLines && dur <= maxSeconds) cur.add(line)
                else {
                    groups.add(cur)
                    cur = arrayListOf(line)
                    groupStart = line.line.startTime
                }
            }
        }
        if (cur.isNotEmpty()) groups.add(cur)
        return groups
    }

    fun compile(
        lines: List<SonnetLine>,
        seed: String = "sonnet",
        maxLinesPerShot: Int = 4,
        maxShotSeconds: Double = 6.0
    ): SonnetProgram {
        if (lines.isEmpty()) return SonnetProgram(seed, emptyList())
        val sorted = lines.filter { it.text.isNotBlank() }.sortedBy { it.startTime }
        if (sorted.isEmpty()) return SonnetProgram(seed, emptyList())

        val compiled = sorted.mapIndexed { idx, line ->
            SonnetCompiledLine(
                sourceIndex = idx,
                line = line,
                renderEndTime = max(line.startTime, min(computeRenderEndTime(line), sorted.getOrNull(idx + 1)?.startTime ?: Double.POSITIVE_INFINITY)),
                segments = buildSonnetSemanticSegments(line)
            )
        }

        val gapThreshold = paragraphGapThreshold(sorted)
        val drafts = ArrayList<List<SonnetCompiledLine>>()
        var current = ArrayList<SonnetCompiledLine>()
        compiled.forEachIndexed { i, c ->
            val prev = compiled.getOrNull(i - 1)
            val gap = prev?.let { c.line.startTime - it.renderEndTime } ?: 0.0
            val isBoundary = prev != null && gap >= gapThreshold
            if (isBoundary && current.isNotEmpty()) {
                drafts.addAll(splitOversized(current))
                current = ArrayList()
            }
            current.add(c)
        }
        if (current.isNotEmpty()) drafts.addAll(splitOversized(current))

        var previousShot: SonnetMath.ShotKind? = null
        var previousTransition: SonnetMath.TransitionKind? = null
        val paragraphs = drafts.mapIndexed { pIndex, dLines ->
            val pKind = classifyParagraph(dLines, pIndex, drafts.size)
            val groups = groupShotLines(dLines, maxLinesPerShot.coerceIn(1, 4), maxShotSeconds)
            var lastKind = previousShot
            val shots = groups.mapIndexed { sIndex, group ->
                val signature = group.joinToString("|") { it.line.text }
                var shotKind = chooseWithoutRepeat(SHOT_KINDS.toList(), "$seed:$pIndex:$sIndex:$signature", lastKind)
                val wordCount = group.sumOf { l -> l.segments.count { s -> s.isWordLike } }
                if (pKind == SonnetMath.ParagraphKind.BREATH && sIndex == 0 && wordCount <= 2) {
                    shotKind = SonnetMath.ShotKind.QUIET_TABLEAU
                }
                if (pKind == SonnetMath.ParagraphKind.CHORUS && shotKind == SonnetMath.ShotKind.QUIET_TABLEAU) {
                    shotKind = SonnetMath.ShotKind.TYPE_IMPACT
                }
                lastKind = shotKind

                val random = SonnetMath.fnvHash("$seed:$pIndex:$sIndex:camera")
                val ur = random.toLong() and 0xffffffffL
                val zoomBase = when (shotKind) {
                    SonnetMath.ShotKind.POSTER_BLOCKS -> 1.02
                    SonnetMath.ShotKind.QUIET_TABLEAU -> 1.12
                    else -> 1.22
                }
                val zoomSpan = when (shotKind) {
                    SonnetMath.ShotKind.POSTER_BLOCKS -> 0.16
                    SonnetMath.ShotKind.QUIET_TABLEAU -> 0.2
                    else -> 0.26
                }
                val cues = group.flatMap { it.segments }.filter { it.text.isNotEmpty() }.map { seg ->
                    SonnetCue(seg.startTime, max(0.08, seg.endTime - seg.startTime))
                }
                val startTime = group.first().line.startTime
                val endTime = max(startTime + 0.2, group.last().renderEndTime)
                SonnetShot(
                    id = "p$pIndex-s$sIndex",
                    kind = shotKind,
                    startTime = startTime,
                    endTime = endTime,
                    lines = group,
                    cues = cues,
                    cameraX = (((ur and 255) / 255.0) - 0.5) * 0.18,
                    cameraY = (((ur shr 8) and 255) / 255.0 - 0.5) * 0.14,
                    cameraZoom = zoomBase + (((ur shr 16) and 255) / 255.0) * zoomSpan,
                    cameraRotation = (((ur shr 24) and 255) / 255.0 - 0.5) * 0.08
                )
            }
            previousShot = shots.lastOrNull()?.kind ?: previousShot

            val next = drafts.getOrNull(pIndex + 1)
            val endTime = dLines.last().renderEndTime
            val transition = if (next != null) {
                val tKind = chooseWithoutRepeat(TRANSITION_KINDS.toList(), "$seed:$pIndex:transition", previousTransition)
                previousTransition = tKind
                val tDuration = min(0.3, max(0.16, if (next.first().line.startTime - endTime > 0) (next.first().line.startTime - endTime) * 0.5 else 0.2))
                val tEnd = next.first().line.startTime
                SonnetTransition(tKind, max(dLines.first().line.startTime, tEnd - tDuration), tEnd)
            } else null

            SonnetParagraph(
                id = "sonnet-p$pIndex",
                kind = pKind,
                startTime = dLines.first().line.startTime,
                endTime = endTime,
                lines = dLines,
                shots = shots,
                transitionOut = transition
            )
        }
        return SonnetProgram(seed, paragraphs)
    }

    fun virtualInstrumentalLines(count: Int = 60): List<SonnetLine> =
        (0 until count).map { i ->
            SonnetLine(i * 8.0, i * 8.0 + 6.0, "♪")
        }

    fun isCjk(text: String): Boolean = CJK_OR_WORD.containsMatchIn(text)
}
