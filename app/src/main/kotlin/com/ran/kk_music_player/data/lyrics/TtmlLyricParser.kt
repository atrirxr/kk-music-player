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
import java.util.Locale
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import kotlin.math.max

/** 轻量 Apple Music / AMLL TTML 歌词解析器：支持逐词、逐行（自动估算）、翻译、罗马音、合唱标记。 */
object TtmlLyricParser {
    private val NON_WESTERN_TEXT = Regex("[\\u4e00-\\u9fa5\\u3040-\\u30ff\\uac00-\\ud7af]")
    private val WESTERN_JOINABLE = Regex("[\\p{IsLatin}\\p{Nd}'’`-]")

    private class Node(val name: String, val attrs: Map<String, String>) {
        val children = ArrayList<Any>()
    }

    private data class Syllable(
        val text: String,
        val start: Double,
        val end: Double?,
        var endsWithSpace: Boolean = false,
        val hasRuby: Boolean = false,
        val emptyBeat: Int? = null
    )

    private data class RawParagraph(
        val node: Node,
        val startTime: Double,
        val endTime: Double?,
        val songPart: String?
    )

    fun parse(content: String): List<SonnetLine> {
        val document = runCatching { parseDocument(content) }.getOrNull() ?: return emptyList()
        val paragraphs = ArrayList<RawParagraph>()
        collectParagraphs(document, null, null, null, paragraphs)

        val ordered = paragraphs.mapIndexed { index, item ->
            val nextStart = paragraphs.drop(index + 1).firstOrNull()?.startTime
            val end = item.endTime ?: nextStart ?: (item.startTime + 5)
            item to max(end, item.startTime + 0.001)
        }.sortedBy { it.first.startTime }

        val lines = ArrayList<SonnetLine>()
        for ((item, endTime) in ordered) {
            val line = convertParagraph(item, endTime) ?: continue
            lines.add(line)
        }
        return lines.sortedBy { it.startTime }
    }

    private fun parseDocument(content: String): Node {
        val factory = XmlPullParserFactory.newInstance()
        runCatching { factory.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false) }
        val parser = factory.newPullParser()
        parser.setInput(content.reader())
        val root = Node("#document", emptyMap())
        val stack = ArrayDeque<Node>()
        stack.addLast(root)
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val attrs = LinkedHashMap<String, String>()
                    for (i in 0 until parser.attributeCount) {
                        val key = parser.getAttributeName(i).substringAfterLast(':')
                        attrs[key] = parser.getAttributeValue(i)
                    }
                    val node = Node(parser.name.substringAfterLast(':'), attrs)
                    stack.last().children.add(node)
                    stack.addLast(node)
                }
                XmlPullParser.TEXT, XmlPullParser.CDSECT, XmlPullParser.ENTITY_REF -> {
                    val text = parser.text
                    if (!text.isNullOrEmpty()) stack.last().children.add(text)
                }
                XmlPullParser.END_TAG -> {
                    if (stack.size > 1) stack.removeLast()
                }
            }
            event = parser.next()
        }
        val tt = root.children.firstOrNull { it is Node && it.name == "tt" } as? Node
        return tt ?: root
    }

    private fun collectParagraphs(
        node: Node,
        songPart: String?,
        inheritedBegin: Double?,
        inheritedEnd: Double?,
        out: MutableList<RawParagraph>
    ) {
        var nextSongPart = songPart
        var nextBegin = inheritedBegin
        var nextEnd = inheritedEnd
        when (node.name) {
            "div" -> {
                node.attrs["songPart"]?.let { nextSongPart = it }
                parseTime(node.attrs["begin"])?.let { nextBegin = it }
                parseTime(node.attrs["end"])?.let { nextEnd = it }
            }
            "p" -> {
                val start = parseTime(node.attrs["begin"]) ?: inheritedBegin ?: 0.0
                val end = parseTime(node.attrs["end"]) ?: inheritedEnd
                out.add(RawParagraph(node, start, end, songPart))
                return
            }
        }
        for (child in node.children) {
            if (child is Node) collectParagraphs(child, nextSongPart, nextBegin, nextEnd, out)
        }
    }

    private fun convertParagraph(paragraph: RawParagraph, endTime: Double): SonnetLine? {
        val node = paragraph.node
        val fullTextBuilder = StringBuilder()
        val syllables = ArrayList<Syllable>()
        collectMain(node, paragraph.startTime, endTime, fullTextBuilder, syllables)
        val fullText = fullTextBuilder.toString().trim()
        if (fullText.isEmpty()) return null

        val translation = findRoleText(node, "x-translation")
        val romanization = findRoleText(node, "x-roman")

        val words = buildWords(syllables, fullText, paragraph.startTime, endTime)
        val songPart = paragraph.songPart?.trim()?.lowercase(Locale.ROOT)
        return SonnetLine(
            startTime = paragraph.startTime,
            endTime = endTime,
            text = fullText,
            words = words,
            isChorus = songPart == "chorus",
            translation = translation,
            romanization = romanization
        )
    }

    private fun collectMain(
        node: Node,
        inheritedStart: Double,
        inheritedEnd: Double,
        fullText: StringBuilder,
        syllables: MutableList<Syllable>
    ) {
        for (child in node.children) {
            when (child) {
                is String -> {
                    if (child.isEmpty()) continue
                    if (syllables.isNotEmpty() && child.first().isWhitespace()) {
                        syllables.last().endsWithSpace = true
                    }
                    fullText.append(child)
                }
                is Node -> {
                    val role = child.attrs["role"]
                    if (role == "x-translation" || role == "x-roman" || role == "x-bg") continue
                    val ruby = child.attrs["ruby"]
                    if (ruby == "container") {
                        val baseText = allText(child.children.firstOrNull { it is Node && it.attrs["ruby"] == "base" } as? Node)
                        val rubyTextNode = (child.children.firstOrNull { it is Node && it.attrs["ruby"] == "textContainer" } as? Node)
                            ?.children?.firstOrNull { it is Node } as? Node
                        val start = parseTime(child.attrs["begin"])
                            ?: parseTime(rubyTextNode?.attrs?.get("begin"))
                            ?: inheritedStart
                        val end = parseTime(child.attrs["end"])
                            ?: parseTime(rubyTextNode?.attrs?.get("end"))
                            ?: inheritedEnd
                        val text = baseText.ifEmpty { allText(child) }
                        if (text.isNotEmpty()) {
                            syllables.add(
                                Syllable(
                                    text = text,
                                    start = start,
                                    end = end,
                                    hasRuby = true,
                                    emptyBeat = child.attrs["empty-beat"]?.toIntOrNull()
                                )
                            )
                            fullText.append(text)
                        }
                        continue
                    }
                    val begin = parseTime(child.attrs["begin"])
                    val end = parseTime(child.attrs["end"])
                    if (begin != null || end != null) {
                        val text = gatherTextExcludingAlternates(child)
                        if (text.isNotEmpty()) {
                            syllables.add(
                                Syllable(
                                    text = text,
                                    start = begin ?: inheritedStart,
                                    end = end ?: inheritedEnd
                                )
                            )
                            fullText.append(text)
                        }
                    } else {
                        collectMain(child, inheritedStart, inheritedEnd, fullText, syllables)
                    }
                }
            }
        }
    }

    private fun isWesternJoinableSyllable(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        if (NON_WESTERN_TEXT.containsMatchIn(trimmed)) return false
        return WESTERN_JOINABLE.containsMatchIn(trimmed)
    }

    private fun buildWords(
        syllables: List<Syllable>,
        fullText: String,
        startTime: Double,
        endTime: Double
    ): List<LyricWord> {
        if (syllables.isEmpty()) {
            return if (fullText.isNotBlank()) LyricParserCore.buildTimedWords(fullText, startTime, endTime) else emptyList()
        }
        val only = syllables.singleOrNull()
        if (only != null && only.text.trim() == fullText.trim() && !only.hasRuby && only.emptyBeat == null) {
            val estimated = LyricParserCore.buildTimedWords(fullText, startTime, endTime)
            if (estimated.size > 1) return estimated
        }
        val timed = syllables.mapIndexed { index, syllable ->
            val nextStart = syllables.getOrNull(index + 1)?.start
            val fallbackEnd = nextStart ?: endTime
            val wordStart = syllable.start
            val wordEnd = max(syllable.end ?: fallbackEnd, wordStart + 0.001)
            LyricWord(syllable.text, wordStart, wordEnd)
        }

        val words = ArrayList<LyricWord>()
        var groupStart = 0
        while (groupStart < timed.size) {
            var groupEnd = groupStart
            while (groupEnd + 1 < timed.size) {
                val current = syllables[groupEnd]
                val next = syllables[groupEnd + 1]
                val merge = !current.endsWithSpace &&
                    isWesternJoinableSyllable(current.text) &&
                    isWesternJoinableSyllable(next.text)
                if (!merge) break
                groupEnd++
            }
            val text = timed.subList(groupStart, groupEnd + 1).joinToString("") { it.text }
            if (text.isNotEmpty()) {
                words.add(
                    LyricWord(
                        text,
                        timed[groupStart].startTime,
                        timed[groupEnd].endTime
                    )
                )
            }
            groupStart = groupEnd + 1
        }
        return words
    }

    private fun gatherTextExcludingAlternates(node: Node): String {
        val sb = StringBuilder()
        fun visit(n: Node) {
            for (child in n.children) {
                when (child) {
                    is String -> sb.append(child)
                    is Node -> {
                        val role = child.attrs["role"]
                        if (role == "x-translation" || role == "x-roman" || role == "x-bg") continue
                        visit(child)
                    }
                }
            }
        }
        visit(node)
        return sb.toString()
    }

    private fun allText(node: Node?): String {
        if (node == null) return ""
        val sb = StringBuilder()
        fun visit(n: Node) {
            for (child in n.children) {
                when (child) {
                    is String -> sb.append(child)
                    is Node -> visit(child)
                }
            }
        }
        visit(node)
        return sb.toString()
    }

    private fun findRoleText(node: Node, role: String): String? {
        var found: String? = null
        fun visit(n: Node) {
            if (found != null) return
            for (child in n.children) {
                if (child !is Node) continue
                val childRole = child.attrs["role"]
                if (childRole == "x-bg") continue
                if (childRole == role) {
                    val text = allText(child).trim()
                    if (text.isNotEmpty()) {
                        found = text
                        return
                    }
                }
                visit(child)
                if (found != null) return
            }
        }
        visit(node)
        return found
    }

    private fun parseTime(raw: String?): Double? {
        val value = raw?.trim()?.lowercase(Locale.ROOT)?.removeSuffix("s") ?: return null
        if (value.isEmpty()) return null
        val parts = value.replace(',', '.').split(':')
        val numbers = ArrayList<Double>(parts.size)
        for (part in parts) {
            numbers.add(part.trim().toDoubleOrNull() ?: return null)
        }
        return when (numbers.size) {
            3 -> numbers[0] * 3600.0 + numbers[1] * 60.0 + numbers[2]
            2 -> numbers[0] * 60.0 + numbers[1]
            1 -> numbers[0]
            else -> null
        }
    }
}
