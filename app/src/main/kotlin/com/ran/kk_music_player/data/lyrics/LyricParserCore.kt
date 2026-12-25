/*
 * Portions adapted from Folia (https://github.com/chthollyphile/folia-major),
 * src/utils/lyrics/ and src/services/localMusicService.ts (TypeScript).
 * Copyright (c) chthollyphile and Folia contributors.
 * Licensed under the GNU Affero General Public License v3.0 (AGPL-3.0).
 * See THIRD_PARTY_NOTICES.md and licenses/Folia-AGPL-3.0.txt.
 *
 * Ported to Kotlin for kk player's local/embedded song lyric parsing.
 */

package com.ran.kk_music_player.data.lyrics

import com.ran.kk_music_player.ui.sonnet.LyricWord
import com.ran.kk_music_player.ui.sonnet.SonnetLine
import java.text.BreakIterator
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class TimedTextEntry(val startTime: Double, val text: String, val endTime: Double? = null)

private data class DraftWord(val text: String, val startTime: Double, val endTime: Double?)

private data class DraftLine(
    val words: List<DraftWord>,
    val startTime: Double,
    val endTime: Double?,
    val fullText: String
)

data class CombinedTimeline(val main: String, val trans: String, val romanization: String)

/** 移植自 Folia parserCore：LRC / 增强 LRC / VTT / TTML / QRC / YRC / KRC / AWLRC 解析。 */
object LyricParserCore {
    const val INTERLUDE_FULL_TEXT = "......"
    private const val ALTERNATE_TRACK_MATCH_WINDOW = 1.0

    private val GLOBAL_LRC_TIME_REGEX = Regex("\\[(\\d{2,3}):(\\d{2})[.:](\\d{2,3})]")
    private val GLOBAL_ANGLE_TIME_REGEX = Regex("<(\\d{2,3}):(\\d{2})[.:](\\d{2,3})>")
    private val LRC_LINE_TIME_REGEX = Regex("^\\[(\\d{2,3}):(\\d{2})[.:](\\d{2,3})]")
    private val LRC_TIME_TAG_REGEX = Regex("\\[(\\d{2,3}):(\\d{2})[.:](\\d{2,3})]")
    private val LEADING_LRC_TAGS_REGEX = Regex("^((?:\\[\\d{2,3}:\\d{2}[.:]\\d{2,3}])+)(.*)$")
    private val LRC_METADATA_REGEX = Regex("^\\[(ti|ar):([^]]*)]$", RegexOption.IGNORE_CASE)
    private val OFFSET_REGEX = Regex("\\[offset:\\s*([+-]?\\d+)\\s*]", RegexOption.IGNORE_CASE)
    private val AWLRC_LINE_REGEX = Regex("^\\[(\\d{1,3}(?::\\d{1,3}){0,2})\\.(\\d{1,3})](.*)$")
    private val AWLRC_WORD_REGEX = Regex("<(\\d+),(\\d+)(?:,\\d+)?>([^<]*)")
    private val LINE_HEAD_TAGS_REGEX = Regex(
        "^[ \\t]*(?:(?:\\[\\[\\d{2,3}:\\d{2}(?:[.:]\\d{2,3})?]\\]|\\[\\d{2,3}:\\d{2}(?:[.:]\\d{2,3})?])(?!]))+",
        RegexOption.MULTILINE
    )
    private val HEAD_TAG_REGEX = Regex("\\[\\[?(\\d{2,3}:\\d{2})([.:]\\d{2,3})?]\\]?")
    private val COMBINED_TIME_REGEX = Regex("\\[(\\d{2,3}):(\\d{2})[.:](\\d{2,3})]")
    private val ENHANCED_ANGLE_REGEX = Regex("<\\d{2,3}:\\d{2}[.:]\\d{2,3}>")
    private val ENHANCED_ANGLE_TIMESTAMP_REGEX = Regex("<(\\d{2,3}):(\\d{2})[.:](\\d{2,3})>")
    private val ENHANCED_BRACKET_REGEX = Regex(
        "^\\s*\\[\\d{2,3}:\\d{2}[.:]\\d{2,3}][^\\[\\]\\n]+(?:\\[\\d{2,3}:\\d{2}[.:]\\d{2,3}][^\\[\\]\\n]*)+$"
    )
    private val CJK_SCRIPT_REGEX = Regex("[\\u3400-\\u9fff\\uf900-\\ufaff\\u3040-\\u30ff\\uac00-\\ud7af]")
    private val STRIP_TAGS_REGEX = Regex("\\[[^\\]]*]|<[^>]*>")

    fun normalizeLrcLineHeads(text: String): String = LINE_HEAD_TAGS_REGEX.replace(text) { headMatch ->
        headMatch.value.trim().let { head ->
            HEAD_TAG_REGEX.replace(head) { tag ->
                val clock = tag.groupValues[1]
                val fraction = tag.groupValues[2].ifEmpty { ".00" }
                "[$clock$fraction]"
            }
        }
    }

    private fun parseTimestamp(minute: String, second: String, fraction: String): Double =
        minute.toInt() * 60.0 + second.toInt() + ("0.$fraction").toDouble()

    private fun parseMetadataLine(line: String, metadata: MutableMap<String, String>): Boolean {
        val match = LRC_METADATA_REGEX.matchEntire(line) ?: return false
        val key = match.groupValues[1].lowercase(Locale.ROOT)
        val value = match.groupValues[2].trim()
        if (key == "ti" && value.isNotEmpty()) metadata["title"] = value
        if (key == "ar" && value.isNotEmpty()) metadata["artist"] = value
        return true
    }

    private data class TimestampMarker(val time: Double, val index: Int, val endIndex: Int)

    private fun collectTimestampMarkers(content: String, regex: Regex): List<TimestampMarker> =
        regex.findAll(content).map { match ->
            TimestampMarker(
                time = parseTimestamp(match.groupValues[1], match.groupValues[2], match.groupValues[3]),
                index = match.range.first,
                endIndex = match.range.last + 1
            )
        }.toList()

    private fun buildPreciseLineDraft(content: String, markers: List<TimestampMarker>): DraftLine? {
        if (markers.size < 2) return null
        val words = ArrayList<DraftWord>()
        val fullText = StringBuilder()
        for (index in 0 until markers.size - 1) {
            val current = markers[index]
            val next = markers[index + 1]
            val segment = content.substring(current.endIndex, next.index).replace("\r", "")
            fullText.append(segment)
            if (segment.isBlank()) continue
            words.add(DraftWord(segment, current.time, next.time))
        }
        val trailingText = content.substring(markers.last().endIndex).replace("\r", "")
        fullText.append(trailingText)
        if (trailingText.isNotBlank()) {
            words.add(DraftWord(trailingText, markers.last().time, null))
        }
        if (fullText.isBlank()) return null
        return DraftLine(
            words = words,
            startTime = words.firstOrNull()?.startTime ?: markers[0].time,
            endTime = words.lastOrNull()?.endTime,
            fullText = fullText.toString()
        )
    }

    private fun maybeBuildPreciseLineDraft(content: String, regex: Regex, enabled: Boolean): DraftLine? {
        if (!enabled) return null
        return buildPreciseLineDraft(content, collectTimestampMarkers(content, regex))
    }

    private fun parseSimpleTimedTextEntries(line: String): List<TimedTextEntry> {
        val match = LEADING_LRC_TAGS_REGEX.matchEntire(line) ?: return emptyList()
        val text = match.groupValues[2].trim()
        if (text.isEmpty()) return emptyList()
        val head = match.groupValues[1]
        return LRC_TIME_TAG_REGEX.findAll(head).mapNotNull { tag ->
            val m = tag.groupValues
            if (m.size < 4) return@mapNotNull null
            TimedTextEntry(parseTimestamp(m[1], m[2], m[3]), text)
        }.toList()
    }

    private fun parseSimpleTimedTextEntry(line: String): TimedTextEntry? =
        parseSimpleTimedTextEntries(line).firstOrNull()

    private fun parseTimedTextEntries(content: String): List<TimedTextEntry> {
        val metadata = HashMap<String, String>()
        val entries = ArrayList<TimedTextEntry>()
        for (rawLine in content.removePrefix("\uFEFF").split(Regex("\\r?\\n"))) {
            val line = normalizeLrcLineHeads(rawLine.trim())
            if (line.isEmpty()) continue
            if (parseMetadataLine(line, metadata)) continue

            val lineTag = LRC_LINE_TIME_REGEX.find(line)
            val body = if (lineTag != null) line.substring(lineTag.range.last + 1) else line
            val angleDraft = maybeBuildPreciseLineDraft(body, GLOBAL_ANGLE_TIME_REGEX, body.contains('<'))
            val bracketDraft = if (angleDraft != null) {
                null
            } else {
                maybeBuildPreciseLineDraft(line, GLOBAL_LRC_TIME_REGEX, line.indexOf('[', 1) != -1)
            }
            when {
                angleDraft != null -> entries.add(TimedTextEntry(angleDraft.startTime, angleDraft.fullText, angleDraft.endTime))
                bracketDraft != null -> entries.add(TimedTextEntry(bracketDraft.startTime, bracketDraft.fullText, bracketDraft.endTime))
                else -> entries.addAll(parseSimpleTimedTextEntries(line))
            }
        }
        return entries.sortedBy { it.startTime }
    }

    private fun lowerBoundByStartTime(entries: List<TimedTextEntry>, time: Double): Int {
        var low = 0
        var high = entries.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (entries[middle].startTime < time) low = middle + 1 else high = middle
        }
        return low
    }

    fun findTranslationsForSortedStartTimes(
        startTimes: List<Double>,
        entries: List<TimedTextEntry>
    ): List<String?> {
        val translations = MutableList<String?>(startTimes.size) { null }
        if (startTimes.isEmpty() || entries.isEmpty()) return translations
        data class Candidate(val line: Int, val entry: Int, val diff: Double)

        val candidates = ArrayList<Candidate>()
        startTimes.forEachIndexed { line, startTime ->
            var entry = lowerBoundByStartTime(entries, startTime - ALTERNATE_TRACK_MATCH_WINDOW)
            while (entry < entries.size && entries[entry].startTime < startTime + ALTERNATE_TRACK_MATCH_WINDOW) {
                val diff = abs(entries[entry].startTime - startTime)
                if (diff < ALTERNATE_TRACK_MATCH_WINDOW) candidates.add(Candidate(line, entry, diff))
                entry++
            }
        }
        candidates.sortWith(compareBy<Candidate>({ it.diff }, { it.line }, { it.entry }))
        val lineTaken = BooleanArray(startTimes.size)
        val entryTaken = BooleanArray(entries.size)
        for (candidate in candidates) {
            if (lineTaken[candidate.line] || entryTaken[candidate.entry]) continue
            lineTaken[candidate.line] = true
            entryTaken[candidate.entry] = true
            translations[candidate.line] = entries[candidate.entry].text
        }
        return translations
    }

    fun buildTimedWords(text: String, startTime: Double, endTime: Double): List<LyricWord> {
        val duration = max(endTime - startTime, 0.1)
        val rawTokens = text.split(Regex("\\s+")).filter { it.isNotEmpty() }
        data class Token(val text: String, val weight: Double)

        val tokens = ArrayList<Token>()
        var totalWeight = 0.0
        for (token in rawTokens) {
            if (CJK_SCRIPT_REGEX.containsMatchIn(token)) {
                for (char in splitGraphemes(token)) {
                    val isPunctuation = Regex("[，。！？、：；\"'）]").matches(char)
                    val weight = if (isPunctuation) 0.0 else 1.0
                    tokens.add(Token(char, weight))
                    totalWeight += weight
                }
            } else {
                val weight = 1.0 + token.length * 0.15
                tokens.add(Token(token, weight))
                totalWeight += weight
            }
        }
        if (totalWeight == 0.0) totalWeight = 1.0
        val activeDuration = duration * 0.9
        val timePerWeight = activeDuration / totalWeight
        var currentWordStart = startTime
        val words = ArrayList<LyricWord>(tokens.size)
        for (token in tokens) {
            val wordDuration = token.weight * timePerWeight
            val finalDuration = max(wordDuration, 0.05)
            words.add(LyricWord(token.text, currentWordStart, currentWordStart + finalDuration))
            currentWordStart += if (token.weight > 0.0) wordDuration else 0.05
        }
        if (words.isNotEmpty()) {
            val lastWord = words.last()
            if (lastWord.endTime > endTime) {
                val span = lastWord.endTime - startTime
                val scale = if (span > 0.0) (endTime - startTime) / span else 1.0
                for (i in words.indices) {
                    val word = words[i]
                    words[i] = LyricWord(
                        word.text,
                        startTime + (word.startTime - startTime) * scale,
                        startTime + (word.endTime - startTime) * scale
                    )
                }
            }
        }
        return words
    }

    fun estimateLrcLineEndTime(text: String, startTime: Double, nextStartTime: Double?): Double {
        var duration = if (nextStartTime != null) nextStartTime - startTime else 5.0
        val estimatedReadingTime = text.length * 0.5
        if (duration > estimatedReadingTime + 2 && duration > 5) {
            duration = min(duration, estimatedReadingTime + 2)
        }
        return startTime + duration
    }

    private fun splitGraphemes(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        val iterator = BreakIterator.getCharacterInstance(Locale.ROOT)
        iterator.setText(text)
        var start = iterator.first()
        var end = iterator.next()
        while (end != BreakIterator.DONE) {
            out.add(text.substring(start, end))
            start = end
            end = iterator.next()
        }
        return out
    }

    private fun attachInterludes(lines: List<SonnetLine>): List<SonnetLine> {
        fun createInterlude(start: Double, end: Double): SonnetLine {
            val duration = end - start
            val wordDuration = duration / 6.0
            val words = (0 until 6).map { index ->
                LyricWord(".", start + index * wordDuration, start + (index + 1) * wordDuration)
            }
            return SonnetLine(start, end, INTERLUDE_FULL_TEXT, words)
        }

        val finalLines = ArrayList<SonnetLine>()
        if (lines.isNotEmpty() && lines[0].startTime > 3) {
            finalLines.add(createInterlude(0.5, lines[0].startTime - 0.5))
        }
        for (index in lines.indices) {
            val current = lines[index]
            finalLines.add(current)
            val next = lines.getOrNull(index + 1)
            if (next != null) {
                val gap = next.startTime - current.endTime
                if (gap > 3) finalLines.add(createInterlude(current.endTime + 0.05, next.startTime - 0.05))
            }
        }
        return finalLines
    }

    private fun finalize(lines: List<SonnetLine>, includeInterludes: Boolean): List<SonnetLine> {
        val merged = mergeSameStartLines(lines)
        return if (includeInterludes) attachInterludes(merged) else merged
    }

    /** 相同（或相差 1ms 内）的多行主轨合并：首行作原文，其余作译文候选，避免未拆分的双语行变成重复主行。 */
    private fun mergeSameStartLines(lines: List<SonnetLine>): List<SonnetLine> {
        if (lines.size <= 1) return lines
        val groups = ArrayList<MutableList<SonnetLine>>()
        for (line in lines) {
            val lastGroup = groups.lastOrNull()
            if (lastGroup != null && abs(line.startTime - lastGroup.first().startTime) <= 0.001) {
                lastGroup.add(line)
            } else {
                groups.add(mutableListOf(line))
            }
        }
        return groups.map { group ->
            val first = group.first()
            if (group.size == 1) return@map first
            val distinctTexts = group.map { it.text }.filter { it.isNotBlank() }.distinct()
            val text = distinctTexts.firstOrNull() ?: first.text
            val externalTranslation = group.firstNotNullOfOrNull { it.translation?.takeIf(String::isNotBlank) }
            val extras = distinctTexts.filter { it != text }
            val romanizationCandidate = if (extras.isNotEmpty() && hasCjkScript(text)) {
                extras.filter { isRomanizationCandidate(it) }.singleOrNull()
            } else {
                null
            }
            val translation = externalTranslation ?: extras
                .filter { it != romanizationCandidate }
                .takeIf { it.isNotEmpty() }
                ?.joinToString(" / ")
            val romanization = group.firstNotNullOfOrNull { it.romanization?.takeIf(String::isNotBlank) }
                ?: romanizationCandidate
            val words = group.firstOrNull { it.text == text && it.words.isNotEmpty() }?.words ?: first.words
            first.copy(
                text = text,
                words = words,
                isChorus = group.any { it.isChorus },
                translation = translation,
                romanization = romanization
            )
        }
    }

    private fun metadataOffsetSeconds(content: String): Double =
        OFFSET_REGEX.find(content)?.groupValues?.get(1)?.toDoubleOrNull()?.div(1000.0) ?: 0.0

    fun parseLrc(
        lrcString: String,
        translationString: String = "",
        romanizationString: String = "",
        includeInterludes: Boolean = true
    ): List<SonnetLine> {
        val offsetSec = metadataOffsetSeconds(lrcString)
        val rawEntries = ArrayList<TimedTextEntry>()
        for (rawLine in lrcString.removePrefix("\uFEFF").split(Regex("\\r?\\n"))) {
            for (entry in parseSimpleTimedTextEntries(normalizeLrcLineHeads(rawLine.trim()))) {
                rawEntries.add(TimedTextEntry(max(0.0, entry.startTime + offsetSec), entry.text))
            }
        }
        val sorted = rawEntries.sortedBy { it.startTime }
        fun shift(entries: List<TimedTextEntry>): List<TimedTextEntry> = if (offsetSec == 0.0) {
            entries
        } else {
            entries.map { TimedTextEntry(max(0.0, it.startTime + offsetSec), it.text, it.endTime?.plus(offsetSec)) }
        }
        val transEntries = shift(parseTimedTextEntries(translationString))
        val romanizationEntries = shift(parseTimedTextEntries(romanizationString))
        val startTimes = sorted.map { it.startTime }
        val translations = findTranslationsForSortedStartTimes(startTimes, transEntries)
        val romanizations = findTranslationsForSortedStartTimes(startTimes, romanizationEntries)

        val lines = sorted.mapIndexed { index, current ->
            val next = sorted.getOrNull(index + 1)
            val endTime = estimateLrcLineEndTime(current.text, current.startTime, next?.startTime)
            SonnetLine(
                startTime = current.startTime,
                endTime = endTime,
                text = current.text,
                words = buildTimedWords(current.text, current.startTime, endTime),
                translation = translations[index],
                romanization = romanizations[index]
            )
        }
        return finalize(lines, includeInterludes)
    }

    fun parseEnhancedLrc(
        lrcString: String,
        translationString: String = "",
        romanizationString: String = "",
        includeInterludes: Boolean = true
    ): List<SonnetLine> {
        val offsetSec = metadataOffsetSeconds(lrcString)
        val metadata = HashMap<String, String>()
        val drafts = ArrayList<DraftLine>()
        val transEntries = run {
            val raw = parseTimedTextEntries(translationString)
            if (offsetSec == 0.0) raw else raw.map {
                it.copy(startTime = max(0.0, it.startTime + offsetSec), endTime = it.endTime?.plus(offsetSec))
            }
        }
        val romanizationEntries = run {
            val raw = parseTimedTextEntries(romanizationString)
            if (offsetSec == 0.0) raw else raw.map {
                it.copy(startTime = max(0.0, it.startTime + offsetSec), endTime = it.endTime?.plus(offsetSec))
            }
        }

        for (rawLine in lrcString.removePrefix("\uFEFF").split(Regex("\\r?\\n"))) {
            val line = normalizeLrcLineHeads(rawLine.trim())
            if (line.isEmpty()) continue
            if (parseMetadataLine(line, metadata)) continue

            val lineTag = LRC_LINE_TIME_REGEX.find(line)
            val body = if (lineTag != null) line.substring(lineTag.range.last + 1) else line
            val angleDraft = maybeBuildPreciseLineDraft(body, GLOBAL_ANGLE_TIME_REGEX, body.contains('<'))
            if (angleDraft != null) {
                drafts.add(angleDraft)
                continue
            }
            val bracketDraft = maybeBuildPreciseLineDraft(line, GLOBAL_LRC_TIME_REGEX, line.indexOf('[', 1) != -1)
            if (bracketDraft != null) {
                drafts.add(bracketDraft)
                continue
            }
            parseSimpleTimedTextEntry(line)?.let { simple ->
                drafts.add(DraftLine(emptyList(), simple.startTime, null, simple.text))
            }
        }

        val sortedDrafts = drafts.sortedBy { it.startTime }
        val startTimes = sortedDrafts.map { max(0.0, it.startTime + offsetSec) }
        val translations = findTranslationsForSortedStartTimes(startTimes, transEntries)
        val romanizations = findTranslationsForSortedStartTimes(startTimes, romanizationEntries)

        val lines = sortedDrafts.mapIndexed { index, draft ->
            val rawStart = max(0.0, draft.startTime + offsetSec)
            var lineEndTime = max(
                draft.endTime?.plus(offsetSec)
                    ?: sortedDrafts.getOrNull(index + 1)?.let { max(0.0, it.startTime + offsetSec) }
                    ?: (rawStart + 5),
                rawStart + 0.001
            )
            val words = if (draft.words.isNotEmpty()) {
                draft.words.mapIndexed { wordIndex, word ->
                    val nextWordStart = draft.words.getOrNull(wordIndex + 1)?.let { max(0.0, it.startTime + offsetSec) }
                    val fallbackEnd = nextWordStart ?: lineEndTime
                    val wordStart = max(0.0, word.startTime + offsetSec)
                    val endTime = max(word.endTime?.plus(offsetSec) ?: fallbackEnd, wordStart + 0.001)
                    LyricWord(word.text, wordStart, endTime)
                }
            } else {
                buildTimedWords(draft.fullText, rawStart, lineEndTime)
            }
            if (words.isNotEmpty()) lineEndTime = max(lineEndTime, words.last().endTime)
            SonnetLine(
                startTime = rawStart,
                endTime = lineEndTime,
                text = draft.fullText,
                words = words,
                translation = translations[index],
                romanization = romanizations[index]
            )
        }
        return finalize(lines, includeInterludes)
    }

    fun parseYrc(
        yrcString: String,
        translationString: String = "",
        romanizationString: String = "",
        includeInterludes: Boolean = true
    ): List<SonnetLine> {
        data class RawLine(val words: List<LyricWord>, val startTime: Double, val endTime: Double, val fullText: String)

        val rawLines = ArrayList<RawLine>()
        val transEntries = parseTimedTextEntries(translationString)
        val romanizationEntries = parseTimedTextEntries(romanizationString)
        val lineRegex = Regex("^\\[(\\d+),(\\d+)](.*)")
        val wordRegex = Regex("\\((\\d+),(\\d+),(\\d+)\\)([^(]*)")

        for (rawLine in yrcString.removePrefix("\uFEFF").split(Regex("\\r?\\n"))) {
            val lineMatch = lineRegex.matchEntire(rawLine) ?: continue
            val startMs = lineMatch.groupValues[1].toLong()
            val durationMs = lineMatch.groupValues[2].toLong()
            val rest = lineMatch.groupValues[3]
            val lineStart = startMs / 1000.0
            val lineEnd = (startMs + durationMs) / 1000.0
            val words = ArrayList<LyricWord>()
            val fullText = StringBuilder()
            for (m in wordRegex.findAll(rest)) {
                val wordStartMs = m.groupValues[1].toLong()
                val wordDurationMs = m.groupValues[2].toLong()
                val text = m.groupValues[4]
                words.add(LyricWord(text, wordStartMs / 1000.0, (wordStartMs + wordDurationMs) / 1000.0))
                fullText.append(text)
            }
            if (words.isNotEmpty()) {
                rawLines.add(RawLine(words, lineStart, lineEnd, fullText.toString()))
            }
        }
        val sorted = rawLines.sortedBy { it.startTime }
        val startTimes = sorted.map { it.startTime }
        val translations = findTranslationsForSortedStartTimes(startTimes, transEntries)
        val romanizations = findTranslationsForSortedStartTimes(startTimes, romanizationEntries)
        val lines = sorted.mapIndexed { index, line ->
            SonnetLine(
                startTime = line.startTime,
                endTime = line.endTime,
                text = line.fullText,
                words = line.words,
                translation = translations[index],
                romanization = romanizations[index]
            )
        }
        return finalize(lines, includeInterludes)
    }

    private fun parseQrcTrackEntries(track: String): List<TimedTextEntry> {
        if (track.isBlank()) return emptyList()
        val qrcLines = parseQrc(track, includeInterludes = false)
        if (qrcLines.isNotEmpty()) {
            return qrcLines.map { TimedTextEntry(it.startTime, it.text) }
        }
        return parseTimedTextEntries(track)
    }

    fun parseQrc(
        qrcString: String,
        translationString: String = "",
        romanizationString: String = "",
        includeInterludes: Boolean = true
    ): List<SonnetLine> {
        data class RawLine(val words: List<LyricWord>, val startTime: Double, val endTime: Double, val fullText: String)

        val rawLines = ArrayList<RawLine>()
        val transEntries = parseQrcTrackEntries(translationString)
        val romanizationEntries = parseQrcTrackEntries(romanizationString)
        val lineRegex = Regex("^\\[(\\d+),(\\d+)](.*)")
        val tagRegex = Regex("\\((\\d+),(\\d+)(?:,\\d+)?\\)")

        for (rawLine in qrcString.removePrefix("\uFEFF").split(Regex("\\r?\\n"))) {
            val lineMatch = lineRegex.matchEntire(rawLine) ?: continue
            val startMs = lineMatch.groupValues[1].toLong()
            val durationMs = lineMatch.groupValues[2].toLong()
            val rest = lineMatch.groupValues[3]
            val lineStart = startMs / 1000.0
            val lineEnd = (startMs + durationMs) / 1000.0

            data class Tag(val startMs: Long, val durationMs: Long, val tagStart: Int, val tagEnd: Int)
            val tags = tagRegex.findAll(rest).map {
                Tag(
                    it.groupValues[1].toLong(),
                    it.groupValues[2].toLong(),
                    it.range.first,
                    it.range.last + 1
                )
            }.toList()
            if (tags.isEmpty()) continue

            val textChunks = ArrayList<String>()
            var cursor = 0
            for (tag in tags) {
                textChunks.add(rest.substring(cursor, tag.tagStart))
                cursor = tag.tagEnd
            }
            textChunks.add(rest.substring(cursor))

            val first = textChunks.firstOrNull().orEmpty()
            val last = textChunks.lastOrNull().orEmpty()
            val prefersLeadingText = first.trim().isNotEmpty() && last.trim().isEmpty()
            val prefersTrailingText = first.trim().isEmpty() && last.trim().isNotEmpty()

            val words = ArrayList<LyricWord>()
            val fullText = StringBuilder()
            for (index in tags.indices) {
                val tag = tags[index]
                val leadingText = textChunks.getOrNull(index).orEmpty()
                val trailingText = textChunks.getOrNull(index + 1).orEmpty()
                val text = when {
                    prefersLeadingText -> leadingText
                    prefersTrailingText -> trailingText
                    trailingText.trim().isNotEmpty() && leadingText.trim().isEmpty() -> trailingText
                    leadingText.trim().isNotEmpty() && trailingText.trim().isEmpty() -> leadingText
                    else -> if (trailingText.length >= leadingText.length) trailingText else leadingText
                }
                if (text.isEmpty()) continue
                words.add(LyricWord(text, tag.startMs / 1000.0, (tag.startMs + tag.durationMs) / 1000.0))
                fullText.append(text)
            }
            if (words.isNotEmpty()) {
                rawLines.add(RawLine(words, lineStart, lineEnd, fullText.toString()))
            }
        }
        val sorted = rawLines.sortedBy { it.startTime }
        val startTimes = sorted.map { it.startTime }
        val translations = findTranslationsForSortedStartTimes(startTimes, transEntries)
        val romanizations = findTranslationsForSortedStartTimes(startTimes, romanizationEntries)
        val lines = sorted.mapIndexed { index, line ->
            SonnetLine(
                startTime = line.startTime,
                endTime = line.endTime,
                text = line.fullText,
                words = line.words,
                translation = translations[index],
                romanization = romanizations[index]
            )
        }
        return finalize(lines, includeInterludes)
    }

    private fun parseVttTimestamp(value: String): Double {
        val parts = value.trim().split(':')
        return when (parts.size) {
            3 -> parts[0].toInt() * 3600.0 + parts[1].toInt() * 60.0 + parts[2].toDouble()
            2 -> parts[0].toInt() * 60.0 + parts[1].toDouble()
            else -> parts.firstOrNull()?.toDoubleOrNull() ?: 0.0
        }
    }

    private fun stripVttCueText(text: String): String = text
        .replace(Regex("<[^>]+>"), "")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun parseVttEntries(vttString: String): List<TimedTextEntry> {
        val normalized = vttString.removePrefix("\uFEFF").replace("\r\n", "\n").trim()
        if (normalized.isEmpty()) return emptyList()
        val timingLineRegex = Regex(
            "^((?:\\d{2}:)?\\d{2}:\\d{2}\\.\\d{3})\\s*-->\\s*((?:\\d{2}:)?\\d{2}:\\d{2}\\.\\d{3})(?:\\s+.*)?$"
        )
        val entries = ArrayList<TimedTextEntry>()
        for (block in normalized.split(Regex("\\n{2,}"))) {
            val lines = block.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty() || lines[0] == "WEBVTT" || lines[0].startsWith("NOTE") ||
                lines[0] == "STYLE" || lines[0] == "REGION"
            ) continue
            val timingIndex = lines.indexOfFirst { timingLineRegex.matches(it) }
            if (timingIndex == -1) continue
            val timingMatch = timingLineRegex.matchEntire(lines[timingIndex]) ?: continue
            val text = stripVttCueText(lines.drop(timingIndex + 1).joinToString(" "))
            if (text.isEmpty()) continue
            entries.add(
                TimedTextEntry(
                    startTime = parseVttTimestamp(timingMatch.groupValues[1]),
                    text = text,
                    endTime = parseVttTimestamp(timingMatch.groupValues[2])
                )
            )
        }
        return entries.sortedBy { it.startTime }
    }

    fun parseVtt(
        vttString: String,
        translationString: String = "",
        romanizationString: String = "",
        includeInterludes: Boolean = true
    ): List<SonnetLine> {
        val entries = parseVttEntries(vttString)
        val transEntries = parseVttEntries(translationString)
        val romanizationEntries = parseVttEntries(romanizationString)
        val startTimes = entries.map { it.startTime }
        val translations = findTranslationsForSortedStartTimes(startTimes, transEntries)
        val romanizations = findTranslationsForSortedStartTimes(startTimes, romanizationEntries)
        val lines = entries.mapIndexed { index, current ->
            val next = entries.getOrNull(index + 1)
            val fallbackEndTime = next?.startTime ?: (current.startTime + 5)
            val endTime = max(current.endTime ?: fallbackEndTime, current.startTime + 0.1)
            SonnetLine(
                startTime = current.startTime,
                endTime = endTime,
                text = current.text,
                words = buildTimedWords(current.text, current.startTime, endTime),
                translation = translations[index],
                romanization = romanizations[index]
            )
        }
        return finalize(lines, includeInterludes)
    }

    private fun decodeKrcLanguage(krcString: String): Pair<List<String>, List<String>> {
        val langMatch = Regex("\\[language:([^\\]]*)]").find(krcString) ?: return emptyList<String>() to emptyList()
        return runCatching {
            val decoded = Base64Codec.decodeUtf8(langMatch.groupValues[1].trim())
            val obj = MiniJson.parse(decoded).asJsonMap() ?: return emptyList<String>() to emptyList()
            val content = obj["content"].asJsonList() ?: return emptyList<String>() to emptyList()
            fun readTrack(type: Int): List<String> {
                val track = content.mapNotNull { it.asJsonMap() }
                    .firstOrNull { it["type"].asFiniteNumber()?.toInt() == type } ?: return emptyList()
                val lyricContent = track["lyricContent"].asJsonList() ?: return emptyList()
                return lyricContent.map { entry ->
                    if (entry is List<*>) entry.joinToString("") { it?.toString().orEmpty() }.trim()
                    else entry?.toString().orEmpty().trim()
                }
            }
            readTrack(0) to readTrack(1)
        }.getOrDefault(emptyList<String>() to emptyList())
    }

    fun parseKrc(
        krcString: String,
        translationString: String = "",
        romanizationString: String = "",
        includeInterludes: Boolean = true
    ): List<SonnetLine> {
        data class RawLine(val words: List<LyricWord>, val startTime: Double, val endTime: Double, val fullText: String)

        val (embeddedRomanizations, embeddedTranslations) = decodeKrcLanguage(krcString)
        val transEntries = parseTimedTextEntries(translationString)
        val romanizationEntries = parseTimedTextEntries(romanizationString)
        val rawLines = ArrayList<RawLine>()
        val lineRegex = Regex("^\\[(\\d+),(\\d+)](.*)")
        val wordRegex = Regex("<(\\d+),(\\d+)(?:,\\d+)?>([^<]*)")

        for (rawLine in krcString.removePrefix("\uFEFF").split(Regex("\\r?\\n"))) {
            val lineMatch = lineRegex.matchEntire(rawLine) ?: continue
            val startMs = lineMatch.groupValues[1].toLong()
            val durationMs = lineMatch.groupValues[2].toLong()
            val rest = lineMatch.groupValues[3]
            val lineStart = startMs / 1000.0
            val lineEnd = (startMs + durationMs) / 1000.0
            val words = ArrayList<LyricWord>()
            val fullText = StringBuilder()
            for (m in wordRegex.findAll(rest)) {
                val offsetMs = m.groupValues[1].toLong()
                val wordDurationMs = m.groupValues[2].toLong()
                val text = m.groupValues[3]
                val wordStartMs = startMs + offsetMs
                words.add(LyricWord(text, wordStartMs / 1000.0, (wordStartMs + wordDurationMs) / 1000.0))
                fullText.append(text)
            }
            val trimmedRest = rest.trim()
            if (words.isEmpty() && trimmedRest.isNotEmpty() && !trimmedRest.startsWith("[") && !trimmedRest.startsWith("<")) {
                words.addAll(buildTimedWords(trimmedRest, lineStart, lineEnd))
                fullText.append(trimmedRest)
            }
            if (words.isNotEmpty()) {
                rawLines.add(RawLine(words, lineStart, lineEnd, fullText.toString()))
            }
        }
        val sorted = rawLines.sortedBy { it.startTime }
        val lines = sorted.mapIndexed { index, line ->
            var translation = embeddedTranslations.getOrNull(index)?.takeIf { it.isNotEmpty() }
            var romanization = embeddedRomanizations.getOrNull(index)?.takeIf { it.isNotEmpty() }
            if (translation == null && transEntries.isNotEmpty()) {
                translation = findTranslationsForSortedStartTimes(listOf(line.startTime), transEntries).firstOrNull()
            }
            if (romanization == null && romanizationEntries.isNotEmpty()) {
                romanization = findTranslationsForSortedStartTimes(listOf(line.startTime), romanizationEntries).firstOrNull()
            }
            SonnetLine(
                startTime = line.startTime,
                endTime = line.endTime,
                text = line.fullText,
                words = line.words,
                translation = translation,
                romanization = romanization
            )
        }
        return finalize(lines, includeInterludes)
    }

    private fun parseAwlrcTimestamp(fields: String, fraction: String): Double {
        val parts = fields.split(':').map { it.toInt() }.toMutableList()
        while (parts.size < 3) parts.add(0, 0)
        return parts[0] * 3600.0 + parts[1] * 60.0 + parts[2] + fraction.toInt() / 1000.0
    }

    private fun parseAwlrcAlternateTrack(content: String): List<TimedTextEntry> {
        val entries = ArrayList<TimedTextEntry>()
        for (rawLine in content.removePrefix("\uFEFF").split(Regex("\\r?\\n"))) {
            val match = AWLRC_LINE_REGEX.matchEntire(rawLine.trim()) ?: continue
            val text = match.groupValues[3].trim()
            if (text.isEmpty()) continue
            entries.add(TimedTextEntry(parseAwlrcTimestamp(match.groupValues[1], match.groupValues[2]), text))
        }
        return entries
    }

    private fun resolveAlternateTracks(startTimes: List<Double>, entries: List<TimedTextEntry>): List<String?> {
        if (entries.isEmpty()) return List(startTimes.size) { null }
        val exactByMs = HashMap<Long, String>()
        for (entry in entries) {
            val key = Math.round(entry.startTime * 1000)
            if (!exactByMs.containsKey(key)) exactByMs[key] = entry.text
        }
        val exact = startTimes.map { exactByMs[Math.round(it * 1000)] }
        if (exact.any { it != null }) return exact
        return findTranslationsForSortedStartTimes(startTimes, entries)
    }

    fun parseAwlrc(
        awlrcString: String,
        translationString: String = "",
        romanizationString: String = "",
        includeInterludes: Boolean = true
    ): List<SonnetLine> {
        val metadata = HashMap<String, String>()
        val drafts = ArrayList<SonnetLine>()

        for (rawLine in awlrcString.removePrefix("\uFEFF").split(Regex("\\r?\\n"))) {
            val line = rawLine.trim()
            if (line.isEmpty() || parseMetadataLine(line, metadata)) continue
            val lineMatch = AWLRC_LINE_REGEX.matchEntire(line) ?: continue
            val startTime = parseAwlrcTimestamp(lineMatch.groupValues[1], lineMatch.groupValues[2])
            val words = ArrayList<LyricWord>()
            val fullText = StringBuilder()
            var cursorMs = 0L
            for (m in AWLRC_WORD_REGEX.findAll(lineMatch.groupValues[3])) {
                val offsetMs = max(m.groupValues[1].toLong(), cursorMs)
                val durationMs = max(m.groupValues[2].toLong(), 1L)
                words.add(
                    LyricWord(
                        m.groupValues[3],
                        startTime + offsetMs / 1000.0,
                        startTime + (offsetMs + durationMs) / 1000.0
                    )
                )
                cursorMs = offsetMs + durationMs
                fullText.append(m.groupValues[3])
            }
            if (words.isEmpty() || fullText.isBlank()) continue
            drafts.add(
                SonnetLine(
                    startTime = startTime,
                    endTime = startTime + cursorMs / 1000.0,
                    text = fullText.toString(),
                    words = words
                )
            )
        }
        drafts.sortBy { it.startTime }
        val startTimes = drafts.map { it.startTime }
        val translations = resolveAlternateTracks(startTimes, parseAwlrcAlternateTrack(translationString))
        val romanizations = resolveAlternateTracks(startTimes, parseAwlrcAlternateTrack(romanizationString))
        val lines = drafts.mapIndexed { index, draft ->
            val next = drafts.getOrNull(index + 1)
            val endTime = if (next != null) min(draft.endTime, next.startTime) else draft.endTime
            draft.copy(
                endTime = max(endTime, draft.startTime),
                translation = translations[index],
                romanization = romanizations[index]
            )
        }
        return finalize(lines, includeInterludes)
    }

    fun parseTtml(ttmlString: String, includeInterludes: Boolean = true): List<SonnetLine> {
        val lines = TtmlLyricParser.parse(ttmlString.removePrefix("\uFEFF"))
        return finalize(lines, includeInterludes)
    }

    fun parseByFormat(
        format: LyricParseFormat,
        content: String,
        translation: String = "",
        romanization: String = "",
        includeInterludes: Boolean = true
    ): List<SonnetLine> = when (format) {
        LyricParseFormat.ENHANCED_LRC -> parseEnhancedLrc(content, translation, romanization, includeInterludes)
        LyricParseFormat.VTT -> parseVtt(content, translation, romanization, includeInterludes)
        LyricParseFormat.TTML -> parseTtml(content, includeInterludes)
        LyricParseFormat.YRC -> parseYrc(content, translation, romanization, includeInterludes)
        LyricParseFormat.QRC -> parseQrc(content, translation, romanization, includeInterludes)
        LyricParseFormat.KRC -> parseKrc(content, translation, romanization, includeInterludes)
        LyricParseFormat.AWLRC -> parseAwlrc(content, translation, romanization, includeInterludes)
        LyricParseFormat.LRC -> parseLrc(content, translation, romanization, includeInterludes)
    }

    fun hasCjkScript(text: String): Boolean = CJK_SCRIPT_REGEX.containsMatchIn(text)

    private fun isRomanizationCandidate(text: String): Boolean {
        val lyricText = STRIP_TAGS_REGEX.replace(text, "")
        val letters = lyricText.count { it in 'A'..'Z' || it in 'a'..'z' || it in '\u00C0'..'\u024F' }
        val nonWhitespace = lyricText.count { !it.isWhitespace() }
        return letters >= 2 &&
            letters.toDouble() / max(nonWhitespace, 1) >= 0.45 &&
            !hasCjkScript(text)
    }

    fun splitCombinedTimeline(rawText: String): CombinedTimeline {
        if (rawText.isEmpty()) return CombinedTimeline("", "", "")
        data class Extracted(
            val raw: String,
            val timestampSignature: String,
            val startTimestamp: String,
            val isEnhancedLike: Boolean,
            val isBlank: Boolean
        )

        val lines = rawText.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        val extracted = ArrayList<Extracted>(lines.size)
        for (raw in lines) {
            val line = normalizeLrcLineHeads(raw)
            val signature = StringBuilder()
            var startTimestamp = ""
            for (match in COMBINED_TIME_REGEX.findAll(line)) {
                val timeMs = Math.round(parseTimestamp(match.groupValues[1], match.groupValues[2], match.groupValues[3]) * 1000)
                if (startTimestamp.isEmpty()) startTimestamp = timeMs.toString()
                signature.append(timeMs).append(',')
            }
            if (signature.isEmpty()) {
                for (match in ENHANCED_ANGLE_TIMESTAMP_REGEX.findAll(line)) {
                    val timeMs = Math.round(parseTimestamp(match.groupValues[1], match.groupValues[2], match.groupValues[3]) * 1000)
                    if (startTimestamp.isEmpty()) startTimestamp = timeMs.toString()
                    signature.append(timeMs).append(',')
                }
            }
            if (signature.isNotEmpty()) {
                val hasMultipleBracketTimestamps = line.indexOf('[', 1) != -1
                val isEnhancedLike = ENHANCED_ANGLE_REGEX.containsMatchIn(line) ||
                    (hasMultipleBracketTimestamps && ENHANCED_BRACKET_REGEX.matches(line))
                val isBlank = STRIP_TAGS_REGEX.replace(line, "").isBlank()
                extracted.add(Extracted(raw, signature.toString(), startTimestamp, isEnhancedLike, isBlank))
            } else {
                extracted.add(Extracted(raw, "", "", false, false))
            }
        }

        val mainLines = ArrayList<String>()
        val transLines = ArrayList<String>()
        val romanizationLines = ArrayList<String>()
        var isCombined = false
        fun sharesTimeline(left: Extracted, right: Extracted): Boolean =
            (left.timestampSignature.isNotEmpty() && left.timestampSignature == right.timestampSignature) ||
                (left.startTimestamp.isNotEmpty() && left.startTimestamp == right.startTimestamp &&
                    (left.isEnhancedLike || right.isEnhancedLike))

        var i = 0
        while (i < extracted.size) {
            val current = extracted[i]
            val group = ArrayList<Extracted>()
            group.add(current)
            while (i + 1 < extracted.size && sharesTimeline(current, extracted[i + 1])) {
                group.add(extracted[i + 1])
                i++
            }
            val members = if (group.size > 1) group.filter { !it.isBlank } else group
            if (members.size > 1) {
                val main = members[0]
                val alternates = members.drop(1)
                val romanizationCandidates = if (hasCjkScript(main.raw)) {
                    alternates.filter { isRomanizationCandidate(it.raw) }
                } else {
                    emptyList()
                }
                val romanization = if (romanizationCandidates.size == 1) romanizationCandidates[0] else null
                val translation = alternates.firstOrNull { it !== romanization }
                mainLines.add(main.raw)
                translation?.let { transLines.add(it.raw) }
                romanization?.let { romanizationLines.add(it.raw) }
                isCombined = true
            } else {
                mainLines.add((members.firstOrNull() ?: current).raw)
            }
            i++
        }
        return if (isCombined) {
            CombinedTimeline(
                main = mainLines.joinToString("\n"),
                trans = transLines.joinToString("\n"),
                romanization = romanizationLines.joinToString("\n")
            )
        } else {
            CombinedTimeline(rawText, "", "")
        }
    }
}
