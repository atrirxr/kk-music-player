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

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

class ProgressiveCmd(
    val type: Int, // 0 polyStroke, 1 circleStroke, 2 fillCircle, 3 fillRect, 4 fillPoly
    val coords: FloatArray,
    val cumLengths: FloatArray?,
    val totalLength: Float,
    val strokeWidth: Float,
    val colorRole: Int, // 0 primary(white), 1 accent, 2 secondary
    val alpha: Float,
    var delay: Float = 0f,
    var span: Float = 1f
)

class ShapeBuilder(private val widthScale: Float = 1f) {
    val cmds = ArrayList<ProgressiveCmd>()

    fun strokePoly(pts: FloatArray, colorRole: Int = 0, alpha: Float = 0.4f, width: Float = 1.5f): ShapeBuilder {
        if (pts.size < 4) return this
        val cum = FloatArray(pts.size / 2)
        var total = 0f
        for (i in 1 until cum.size) {
            val dx = pts[i * 2] - pts[(i - 1) * 2]
            val dy = pts[i * 2 + 1] - pts[(i - 1) * 2 + 1]
            total += sqrt(dx * dx + dy * dy)
            cum[i] = total
        }
        if (total <= 0f) return this
        cmds.add(ProgressiveCmd(0, pts.copyOf(), cum, total, width * widthScale, colorRole, alpha))
        return this
    }

    fun line(x1: Float, y1: Float, x2: Float, y2: Float, colorRole: Int = 0, alpha: Float = 0.4f, width: Float = 1.5f): ShapeBuilder =
        strokePoly(floatArrayOf(x1, y1, x2, y2), colorRole, alpha, width)

    fun rectStroke(x: Float, y: Float, w: Float, h: Float, colorRole: Int = 0, alpha: Float = 0.4f, width: Float = 1.5f): ShapeBuilder =
        strokePoly(floatArrayOf(x, y, x + w, y, x + w, y + h, x, y + h, x, y), colorRole, alpha, width)

    fun diamondStroke(cx: Float, cy: Float, r: Float, colorRole: Int = 0, alpha: Float = 0.4f, width: Float = 1.5f): ShapeBuilder =
        strokePoly(floatArrayOf(cx, cy - r, cx + r, cy, cx, cy + r, cx - r, cy, cx, cy - r), colorRole, alpha, width)

    fun arcStroke(cx: Float, cy: Float, r: Float, startRad: Float, sweepRad: Float, colorRole: Int = 0, alpha: Float = 0.4f, width: Float = 1.5f, steps: Int = 40): ShapeBuilder {
        val pts = FloatArray((steps + 1) * 2)
        for (i in 0..steps) {
            val a = startRad + sweepRad * (i.toFloat() / steps)
            pts[i * 2] = cx + cos(a) * r
            pts[i * 2 + 1] = cy + sin(a) * r
        }
        return strokePoly(pts, colorRole, alpha, width)
    }

    fun circleStroke(cx: Float, cy: Float, r: Float, colorRole: Int = 0, alpha: Float = 0.4f, width: Float = 1.5f): ShapeBuilder {
        cmds.add(ProgressiveCmd(1, floatArrayOf(cx, cy, r), null, 0f, width * widthScale, colorRole, alpha))
        return this
    }

    fun fillCircle(cx: Float, cy: Float, r: Float, colorRole: Int = 1, alpha: Float = 0.6f): ShapeBuilder {
        cmds.add(ProgressiveCmd(2, floatArrayOf(cx, cy, r), null, 0f, 0f, colorRole, alpha))
        return this
    }

    fun fillRect(x: Float, y: Float, w: Float, h: Float, colorRole: Int = 1, alpha: Float = 0.6f): ShapeBuilder {
        cmds.add(ProgressiveCmd(3, floatArrayOf(x, y, w, h), null, 0f, 0f, colorRole, alpha))
        return this
    }

    fun fillPoly(pts: FloatArray, colorRole: Int = 1, alpha: Float = 0.6f): ShapeBuilder {
        cmds.add(ProgressiveCmd(4, pts.copyOf(), null, 0f, 0f, colorRole, alpha))
        return this
    }

    fun hatch(x: Float, y: Float, w: Float, h: Float, spacing: Float = 6f, colorRole: Int = 0, alpha: Float = 0.15f): ShapeBuilder {
        var i = -h
        while (i < w) {
            val t0 = max(0f, -i)
            val t1 = min(h, w - i)
            if (t1 > t0) line(x + i + t0, y + t0, x + i + t1, y + t1, colorRole, alpha, 1f)
            i += spacing
        }
        return this
    }

    fun build(): List<ProgressiveCmd> {
        val golden = 0.6180339887498949
        var strokeIdx = 0
        var fillIdx = 0
        for (cmd in cmds) {
            val isStroke = cmd.type == 0 || cmd.type == 1
            val index = if (isStroke) strokeIdx++ else fillIdx++
            val slot = (index * golden) % 1.0
            val jitter = ((index * 2654435761.toInt()).toLong() and 0xffffffffL).toDouble() / 4294967296.0
            val delay = slot * (if (isStroke) 0.5 else 0.45)
            val span = if (isStroke) 0.32 + jitter * 0.26 else 0.4 + jitter * 0.25
            cmd.delay = delay.toFloat()
            cmd.span = min(span, 1.0 - delay).toFloat()
        }
        return cmds.toList()
    }
}

private fun ShapeBuilder.cross(x: Float, y: Float, s: Float, colorRole: Int = 0, alpha: Float = 0.5f) {
    line(x - s, y - s, x + s, y + s, colorRole, alpha, 1f)
    line(x + s, y - s, x - s, y + s, colorRole, alpha, 1f)
}

private fun hexPts(cx: Float, cy: Float, r: Float): FloatArray {
    val pts = FloatArray(14)
    for (j in 0..6) {
        val a = j * PI / 3.0
        pts[j * 2] = (cx + r * sin(a)).toFloat()
        pts[j * 2 + 1] = (cy - r * cos(a)).toFloat()
    }
    return pts
}

internal fun buildHudShapes(variant: Int, width: Float, height: Float, seed: Int, widthScale: Float): List<ProgressiveCmd> {
    val b = ShapeBuilder(widthScale)
    val hw = width / 2f
    val hh = height / 2f
    val mx = width * 0.05f
    val my = height * 0.05f
    val left = -hw + mx
    val right = hw - mx
    val top = -hh + my
    val bottom = hh - my

    when (variant % 8) {
        0 -> {
            for (p in arrayOf(floatArrayOf(left, top), floatArrayOf(right, top), floatArrayOf(left, bottom), floatArrayOf(right, bottom))) {
                b.cross(p[0], p[1], 4f, 0, 0.4f)
            }
            for (i in 0 until 8) b.cross(left, top + i * 20f + 30f, 3f, 0, 0.3f)
            val barY = bottom - 10f
            b.line(left + 20f, barY, right - 20f, barY, 0, 0.3f)
            b.cross(left + 10f, barY, 3f, 0, 0.5f)
            b.cross(left + 30f, barY, 3f, 0, 0.5f)
            b.cross(right - 10f, barY, 3f, 0, 0.5f)
            b.fillCircle(0f, barY, 2f, 1, 0.8f)
        }
        1 -> {
            val arm = min(hw, hh) * 0.08f
            val inset = 6f
            val corners = arrayOf(floatArrayOf(left, top, 1f, 1f), floatArrayOf(right, top, -1f, 1f), floatArrayOf(left, bottom, 1f, -1f), floatArrayOf(right, bottom, -1f, -1f))
            corners.forEachIndexed { index, (cx, cy, sx, sy) ->
                b.strokePoly(floatArrayOf(cx + sx * arm, cy, cx, cy, cx, cy + sy * arm), 0, 0.55f, 2f)
                b.strokePoly(floatArrayOf(cx + sx * (arm + inset), cy + sy * inset, cx + sx * inset, cy + sy * inset, cx + sx * inset, cy + sy * (arm + inset)), 0, 0.25f, 1f)
                if (index % 2 == 0) b.fillRect(cx + sx * arm * 0.4f - 2f, cy + sy * arm * 0.4f - 2f, 4f, 4f, 1, 0.6f)
            }
            val rulerY = bottom + inset
            val x0 = left + arm + 12f
            val x1 = right - arm - 12f
            b.line(x0, rulerY, x1, rulerY, 0, 0.3f)
            val ticks = 24
            val span = x1 - x0
            for (i in 0..ticks) {
                val x = x0 + span * i / ticks
                val long = i % 6 == 0
                b.line(x, rulerY, x, rulerY - (if (long) 8f else 4f), if (long) 1 else 0, if (long) 0.55f else 0.3f, 1f)
            }
            for (i in 0 until 5) {
                val y = top + arm + 14f + i * ((bottom - top - 2 * arm - 28f)) / 5f
                b.fillCircle(left - 4f, y, 1.5f, 0, 0.35f)
                b.fillCircle(right + 4f, y + (seed % 7), 1.5f, 0, 0.35f)
            }
        }
        2 -> {
            for (dir in intArrayOf(-1, 1)) {
                val y = dir * bottom
                b.line(left, y, right, y, 0, 0.45f, 2f)
                b.line(left, y + dir * 6f, right, y + dir * 6f, 0, 0.2f, 1f)
                b.fillRect(left, y - 3f, 14f, 6f, 1, 0.55f)
                b.fillRect(right - 14f, y - 3f, 14f, 6f, 1, 0.55f)
                for (i in 1 until 18) if (i % 3 == 0) {
                    val x = left + (right - left) * i / 18f
                    b.line(x, y, x, y + dir * 6f, 0, 0.35f, 1f)
                }
            }
            b.cross(0f, top, 4f, 0, 0.5f)
            b.strokePoly(floatArrayOf(-6f, bottom - 14f, 0f, bottom - 8f, 6f, bottom - 14f), 1, 0.6f, 1f)
        }
        3 -> {
            val corner = min(hw, hh) * 0.12f
            val corners = arrayOf(floatArrayOf(left, top, 1f, 1f), floatArrayOf(right, top, -1f, 1f), floatArrayOf(left, bottom, 1f, -1f), floatArrayOf(right, bottom, -1f, -1f))
            corners.forEachIndexed { index, (cx, cy, sx, sy) ->
                b.strokePoly(floatArrayOf(cx + sx * corner, cy, cx, cy, cx, cy + sy * corner, cx + sx * corner, cy), 0, 0.5f, 1.5f)
                b.line(cx + sx * corner * 0.55f, cy, cx, cy + sy * corner * 0.55f, if (index % 2 == 0) 1 else 0, 0.4f)
                b.line(cx + sx * corner * 0.3f, cy, cx, cy + sy * corner * 0.3f, 0, 0.25f)
            }
            val barY = bottom - 12f
            b.line(left + corner + 10f, barY, right - corner - 10f, barY, 0, 0.3f)
            for (i in 0 until 5) {
                val x = left + corner + 30f + i * 26f
                val s = if (i == 2) 5f else 3f
                b.diamondStroke(x, barY, s, if (i == 2) 1 else 0, 0.55f, 1f)
            }
        }
        4 -> {
            for (i in 0 until 14) {
                val y = top + 10f + i * ((bottom - top - 20f)) / 13f
                val strong = i % 4 == 0
                b.fillCircle(left, y, if (strong) 2.4f else 1.4f, if (strong) 1 else 0, if (strong) 0.6f else 0.3f)
                b.fillCircle(right, y, if (strong) 2.4f else 1.4f, if (strong) 1 else 0, if (strong) 0.6f else 0.3f)
            }
            b.line(-18f, 0f, 18f, 0f, 0, 0.22f)
            b.line(0f, -18f, 0f, 18f, 0, 0.22f)
            b.circleStroke(0f, 0f, 6f, 0, 0.3f)
            val barY = bottom - 8f
            b.line(left + 16f, barY, right - 16f, barY, 0, 0.3f)
            b.cross(left + 8f, barY, 3f, 0, 0.5f)
            b.cross(right - 8f, barY, 3f, 0, 0.5f)
        }
        5 -> {
            val gapX = (right - left) * 0.18f
            val gapY = (bottom - top) * 0.22f
            b.line(left, top, -gapX / 2f, top, 0, 0.45f, 2f)
            b.line(gapX / 2f, top, right, top, 0, 0.45f, 2f)
            b.line(left, bottom, -gapX / 2f, bottom, 0, 0.45f, 2f)
            b.line(gapX / 2f, bottom, right, bottom, 0, 0.45f, 2f)
            b.line(left, top, left, -gapY / 2f, 0, 0.45f, 2f)
            b.line(left, gapY / 2f, left, bottom, 0, 0.45f, 2f)
            b.line(right, top, right, -gapY / 2f, 0, 0.45f, 2f)
            b.line(right, gapY / 2f, right, bottom, 0, 0.45f, 2f)
            val inset = 7f
            b.rectStroke(left + inset, top + inset, (right - left) - inset * 2, (bottom - top) - inset * 2, 0, 0.18f, 1f)
            for (p in arrayOf(floatArrayOf(left, top), floatArrayOf(right, top), floatArrayOf(left, bottom), floatArrayOf(right, bottom))) {
                b.fillRect(p[0] - 3f, p[1] - 3f, 6f, 6f, 1, 0.6f)
            }
            b.line(-5f, top, 5f, top, 1, 0.5f, 3f)
            b.line(-5f, bottom, 5f, bottom, 1, 0.5f, 3f)
        }
        6 -> {
            for (i in 0..32) {
                val x = left + (right - left) * i / 32f
                val major = i % 8 == 0
                val mid = i % 4 == 0
                val len = if (major) 12f else if (mid) 7f else 4f
                val role = if (major) 1 else 0
                val alpha = if (major) 0.55f else 0.32f
                b.line(x, top, x, top + len, role, alpha, 1f)
                b.line(x, bottom, x, bottom - len, role, alpha, 1f)
            }
            for (i in 0..18) {
                val y = top + (bottom - top) * i / 18f
                val major = i % 6 == 0
                val len = if (major) 10f else 5f
                b.line(left, y, left + len, y, if (major) 1 else 0, if (major) 0.5f else 0.3f, 1f)
                b.line(right, y, right - len, y, if (major) 1 else 0, if (major) 0.5f else 0.3f, 1f)
            }
        }
        else -> {
            val cx = right - 34f
            val cy = top + 34f
            b.arcStroke(cx, cy, 26f, (-PI * 0.75).toFloat(), (PI * 1.5).toFloat(), 0, 0.4f, 2f)
            b.arcStroke(cx, cy, 18f, (-PI * 0.75).toFloat(), (PI * 1.5).toFloat(), 1, 0.45f, 1.5f)
            for (i in 0..16) {
                val a = -PI * 0.75 + PI * 1.5 * (i / 16.0)
                b.line((cx + cos(a) * 21).toFloat(), (cy + sin(a) * 21).toFloat(), (cx + cos(a) * 24).toFloat(), (cy + sin(a) * 24).toFloat(), 0, 0.35f, 1f)
            }
            b.line(left, bottom - 8f, left + (right - left) * 0.4f, bottom - 8f, 1, 0.4f, 2f)
        }
    }
    return b.build()
}

internal fun buildGeoChaos(variant: Int, width: Float, height: Float, seed: Int, widthScale: Float): List<ProgressiveCmd> {
    val b = ShapeBuilder(widthScale)
    val radius = min(width, height)
    when (variant % 4) {
        0 -> {
            b.circleStroke(0f, 0f, radius * 0.6f, 0, 0.45f, 5f)
            b.circleStroke(0f, 0f, radius * 0.58f, 0, 0.25f, 2f)
            for (i in 0 until 32) {
                val a = (i / 32.0) * PI * 2
                val r1 = radius * (0.3 + (i % 3) * 0.05)
                val r2 = radius * 0.55
                b.line((cos(a) * r1).toFloat(), (sin(a) * r1).toFloat(), (cos(a) * r2).toFloat(), (sin(a) * r2).toFloat(), 0, (0.14 + (i % 2) * 0.06).toFloat(), 1f)
            }
        }
        1 -> {
            val r = radius * 0.7f
            b.diamondStroke(0f, 0f, r, 0, 0.45f, 5f)
            b.diamondStroke(0f, 0f, r * 0.96f, 0, 0.24f, 2f)
            b.diamondStroke(0f, 0f, r * 0.4f, 0, 0.32f, 1.5f)
            b.line(-r, 0f, r, 0f, 0, 0.18f, 1f)
            b.line(0f, -r, 0f, r, 0, 0.18f, 1f)
        }
        2 -> {
            b.strokePoly(hexPts(0f, 0f, radius * 0.6f), 0, 0.42f, 5f)
            b.strokePoly(hexPts(0f, 0f, radius * 0.57f), 0, 0.22f, 2f)
            b.strokePoly(hexPts(0f, 0f, radius * 0.25f), 0, 0.28f, 1.5f)
            for (j in 0 until 6) {
                val a = j * PI / 3.0 - PI / 6.0
                b.line((cos(a) * radius * 0.25).toFloat(), (sin(a) * radius * 0.25).toFloat(), (cos(a) * radius * 0.57).toFloat(), (sin(a) * radius * 0.57).toFloat(), 0, 0.25f, 2f)
            }
        }
        else -> {
            val hexR = radius * 0.2f
            b.strokePoly(hexPts(0f, 0f, hexR), 0, 0.45f, 3f)
            val dx = (sqrt(3.0) * hexR * 1.4).toFloat()
            b.strokePoly(hexPts(dx, 0f, hexR), 0, 0.4f, 3f)
            b.strokePoly(hexPts(-dx * 0.5f, -hexR * 1.5f, hexR), 0, 0.35f, 3f)
            b.circleStroke(hexR * 0.55f, -hexR * 0.4f, hexR * 0.35f, 1, 0.3f, 1.5f)
            b.line(0f, hexR, 0f, hexR * 1.9f, 0, 0.3f, 2f)
            b.circleStroke(0f, hexR * 2.0f, 5f, 1, 0.45f, 2f)
        }
    }
    return b.build()
}

internal fun buildFixedGeoShapes(variant: Int, radius: Float, seed: Int, widthScale: Float): Pair<List<ProgressiveCmd>, List<ProgressiveCmd>> {
    val main = ShapeBuilder(widthScale)
    val hatch = ShapeBuilder(widthScale)
    val accentRole = if (seed % 2 == 0) 1 else 0
    when (variant % 8) {
        0 -> {
            main.fillRect(-radius * 0.4f, -radius * 0.2f, radius * 0.6f, radius * 0.15f, 0, 0.22f)
            main.rectStroke(-radius * 0.1f, radius * 0.1f, radius * 0.5f, radius * 0.3f, 0, 0.32f, 2f)
            hatch.hatch(-radius * 0.3f, -radius * 0.4f, radius * 0.4f, radius * 0.25f, 6f, 0, 0.12f)
        }
        1 -> {
            main.fillRect(-radius * 0.34f, -radius * 0.28f, radius * 0.12f, radius * 0.56f, accentRole, 0.26f)
            main.fillRect(-radius * 0.34f + radius * 0.035f, -radius * 0.28f + radius * 0.035f, radius * 0.05f, radius * 0.49f, 0, 0.16f)
            main.rectStroke(radius * 0.06f, -radius * 0.34f, radius * 0.28f, radius * 0.68f, 0, 0.32f, 2f)
            main.rectStroke(radius * 0.06f + radius * 0.04f, -radius * 0.34f + radius * 0.04f, radius * 0.2f, radius * 0.6f, 0, 0.16f, 1f)
            hatch.hatch(-radius * 0.14f, -radius * 0.2f, radius * 0.12f, radius * 0.4f, 5f, 0, 0.12f)
        }
        2 -> {
            main.fillCircle(-radius * 0.2f, radius * 0.12f, radius * 0.15f, accentRole, 0.28f)
            main.fillCircle(-radius * 0.2f, radius * 0.12f, radius * 0.06f, 0, 0.2f)
            main.circleStroke(radius * 0.14f, -radius * 0.06f, radius * 0.3f, 0, 0.32f, 2f)
            main.circleStroke(radius * 0.14f, -radius * 0.06f, radius * 0.22f, 0, 0.16f, 1f)
            hatch.hatch(radius * 0.02f, -radius * 0.14f, radius * 0.24f, radius * 0.16f, 5f, 0, 0.12f)
        }
        3 -> {
            val dir = if (seed % 2 == 0) 1f else -1f
            val dr = radius * 0.3f
            val cx = -radius * 0.08f * dir
            main.diamondStroke(cx, 0f, dr, 0, 0.32f, 2f)
            main.diamondStroke(cx, 0f, dr * 0.7f, 0, 0.16f, 1f)
            main.fillPoly(floatArrayOf(radius * 0.3f * dir, -radius * 0.2f - radius * 0.11f, radius * 0.3f * dir + radius * 0.11f, -radius * 0.2f, radius * 0.3f * dir, -radius * 0.2f + radius * 0.11f, radius * 0.3f * dir - radius * 0.11f, -radius * 0.2f), accentRole, 0.28f)
            hatch.hatch(radius * 0.3f * dir - radius * 0.088f, radius * 0.16f, radius * 0.176f, radius * 0.132f, 4f, 0, 0.12f)
        }
        4 -> {
            val dir = if (seed % 2 == 0) 1f else -1f
            main.fillRect(-radius * 0.36f * dir - radius * 0.2f, -radius * 0.26f, radius * 0.56f, radius * 0.09f, accentRole, 0.28f)
            main.rectStroke(-radius * 0.28f, -radius * 0.06f, radius * 0.56f, radius * 0.16f, 0, 0.32f, 2f)
            main.fillRect(-radius * 0.2f * dir, radius * 0.2f, radius * 0.4f, radius * 0.045f, 0, 0.22f)
            hatch.hatch(radius * 0.26f * dir, -radius * 0.3f, radius * 0.12f, radius * 0.6f, 5f, 0, 0.12f)
        }
        5 -> {
            val dir = if (seed % 2 == 0) 1f else -1f
            val arm = radius * 0.24f
            val thick = radius * 0.07f
            val x1 = -radius * 0.3f * dir
            val y1 = -radius * 0.24f
            main.fillRect(if (dir < 0) x1 - arm else x1, y1, arm, thick, accentRole, 0.28f)
            main.fillRect(if (dir < 0) x1 - arm else x1, y1, thick, arm, accentRole, 0.28f)
            val x2 = radius * 0.3f * dir
            val y2 = radius * 0.24f
            main.fillRect(if (dir < 0) x2 else x2 - arm, y2 - thick, arm, thick, 0, 0.22f)
            main.fillRect(if (dir < 0) x2 + arm - thick else x2 - thick, y2 - arm, thick, arm, 0, 0.22f)
            main.rectStroke(-radius * 0.13f, -radius * 0.13f, radius * 0.26f, radius * 0.26f, 0, 0.32f, 2f)
            hatch.hatch(-radius * 0.09f * dir, radius * 0.02f, radius * 0.16f, radius * 0.1f, 4f, 0, 0.12f)
        }
        6 -> {
            val dir = if (seed % 2 == 0) 1f else -1f
            val wx = -radius * 0.14f * dir
            main.fillPoly(floatArrayOf(wx, -radius * 0.3f, wx + radius * 0.24f, radius * 0.02f, wx - radius * 0.24f, radius * 0.02f), accentRole, 0.26f)
            val hx = radius * 0.16f * dir
            main.strokePoly(floatArrayOf(hx, radius * 0.3f, hx + radius * 0.24f, -radius * 0.02f, hx - radius * 0.24f, -radius * 0.02f, hx, radius * 0.3f), 0, 0.32f, 2f)
            main.strokePoly(floatArrayOf(hx, radius * 0.2f, hx + radius * 0.15f, 0f, hx - radius * 0.15f, 0f, hx, radius * 0.2f), 0, 0.16f, 1f)
            hatch.hatch(-radius * 0.3f * dir - radius * 0.05f, radius * 0.1f, radius * 0.2f, radius * 0.18f, 5f, 0, 0.12f)
        }
        else -> {
            val cx = ((seed % 3) - 1) * radius * 0.08f
            val arm = radius * 0.17f
            val thick = radius * 0.075f
            main.fillRect(cx - arm, -thick / 2, arm * 2, thick, accentRole, 0.28f)
            main.fillRect(cx - thick / 2, -arm, thick, arm * 2, accentRole, 0.28f)
            main.circleStroke(cx, 0f, radius * 0.3f, 0, 0.32f, 2f)
            main.circleStroke(cx, 0f, radius * 0.36f, 0, 0.14f, 1f)
            hatch.hatch(cx + radius * 0.18f, radius * 0.14f, radius * 0.16f, radius * 0.16f, 4f, 0, 0.12f)
        }
    }
    return main.build() to hatch.build()
}

class ParticleModel(
    val x: Float, val y: Float, val size: Float, val shape: Int,
    val rotation: Float, val colorRole: Int, val alpha: Float,
    val entryPhase: Float, val preferredDuration: Double, val phase: Double
)

// 0 square, 1 diamond, 2 sparkle, 3 plus, 4 ring, 5 triangle, 6 hexagon, 7 bar, 8 dot, 9 chevron
private val SHAPE_PALETTES = arrayOf(
    intArrayOf(0, 1, 2),
    intArrayOf(4, 6, 8),
    intArrayOf(7, 3, 0),
    intArrayOf(5, 1, 3),
    intArrayOf(8, 4, 2),
    intArrayOf(9, 7, 6)
)

internal fun buildParticles(kind: SonnetMath.ShotKind, variant: Int, width: Float, height: Float, seed: Int): List<ParticleModel> {
    val hw = width / 2f
    val hh = height / 2f
    val radius = min(width, height)
    val count = if (kind == SonnetMath.ShotKind.TYPE_IMPACT) 24 else 12
    val palette = SHAPE_PALETTES[variant % 6]
    return (0 until count).map { i ->
        val pSize = (4 + (seed + i).mod(12)).toFloat() * (width / 1080f).coerceIn(0.7f, 1.4f)
        val jitter = { salt: Int, range: Float -> (SonnetMath.hash01(seed, i, salt) - 0.5).toFloat() * range }
        val baseRot = SonnetMath.hash01(seed, i, 11) * PI * 2
        val x: Float
        val y: Float
        val rot: Float
        when (variant % 6) {
            1 -> {
                val ring = i % 2
                val ringRadius = radius * (0.36 + ring * 0.26)
                val angle = (i.toDouble() / count) * PI * 4 + (SonnetMath.hash01(seed, i, 13) - 0.5) * 0.35
                x = (cos(angle) * ringRadius).toFloat(); y = (sin(angle) * ringRadius * 0.86).toFloat(); rot = (angle + PI / 2).toFloat()
            }
            2 -> {
                val side = if (i % 2 == 0) -1f else 1f
                val t = (i / 2 + 0.5f) / max(1, count / 2)
                x = -hw + width * (0.06f + 0.88f * t) + jitter(17, width * 0.03f)
                y = side * hh * 0.78f + jitter(19, height * 0.05f)
                rot = if (side < 0) 0f else PI.toFloat()
            }
            3 -> {
                val corner = i % 4
                val sx = if (corner % 2 == 0) -1f else 1f
                val sy = if (corner < 2) -1f else 1f
                x = sx * hw * 0.68f + jitter(23, width * 0.12f)
                y = sy * hh * 0.62f + jitter(29, height * 0.12f)
                rot = baseRot.toFloat()
            }
            4 -> {
                val cols = 6; val rows = 4
                val col = i % cols; val row = (i / cols) % rows
                x = -hw * 0.8f + (col.toFloat() / (cols - 1)) * hw * 1.6f + jitter(31, width * 0.06f)
                y = -hh * 0.72f + (row.toFloat() / (rows - 1)) * hh * 1.44f + jitter(37, height * 0.06f)
                rot = baseRot.toFloat()
            }
            5 -> {
                val side = if (i % 2 == 0) -1f else 1f
                val t = (i / 2 + 0.5f) / max(1, (count + 1) / 2)
                x = side * hw * 0.74f + jitter(41, width * 0.04f)
                y = -hh * 0.8f + t * hh * 1.6f + jitter(43, height * 0.05f)
                rot = if (side < 0) PI.toFloat() else 0f
            }
            else -> {
                x = -hw + width * SonnetMath.hash01(seed, i, 47).toFloat()
                y = -hh + height * SonnetMath.hash01(seed, i, 53).toFloat()
                rot = baseRot.toFloat()
            }
        }
        val iconSeed = kotlin.math.abs(seed + i * 17)
        ParticleModel(
            x, y, pSize, palette[(seed + i).mod(palette.size)], rot,
            if (i % 2 == 0) 0 else 2,
            (0.55 + SonnetMath.hash01(seed, i, 59) * 0.3).toFloat() * 0.72f,
            if (count <= 1) 0.12f else 0.04f + (i.toFloat() / (count - 1)) * 0.82f,
            0.62 + (iconSeed % 4) * 0.08,
            (iconSeed % 31) * 0.2
        )
    }
}

class FrameDecorModel(
    val halfW: Float, val halfH: Float, val cornerGap: Float, val pad: Float,
    val variant: Int, val startTime: Double, val endTime: Double
)

class GuideTrail(
    val p0x: Float, val p0y: Float, val p1x: Float, val p1y: Float,
    val p2x: Float, val p2y: Float, val p3x: Float, val p3y: Float, val delay: Double
)

class BurstShape(val angle: Double, val speed: Double, val rotSpeed: Double, val size: Float, val type: Int)

class GuideModel(
    val startTime: Double, val endTime: Double, val maxAlpha: Float,
    val isHero: Boolean, val p0x: Float, val p0y: Float, val p1x: Float, val p1y: Float, val p2x: Float, val p2y: Float,
    val trails: List<GuideTrail>, val rectSpline: FloatArray?, val rectDelay: Double, val rectDuration: Double,
    val rectThickness: Float, val bursts: List<BurstShape>
)

class TextFixedGeoModel(
    val variant: Int, // 0 straight-frame, 1 rotated-frame, 2 orbit-crosshair, 3 split-arches, 4 music-steps, 5 bent-lines, 6 orb-hatch
    val width: Float, val height: Float, val fontSize: Float,
    val alpha: Float, val colorRole: Int, val rotation: Float,
    val startTime: Double, val settleTime: Double
)

internal fun resolveTextFixedGeo(
    textSeed: Int, isChorus: Boolean, fontSize: Float, layoutWidth: Float, startTime: Double, settleTime: Double
): TextFixedGeoModel {
    val variant = if (isChorus) {
        val cs = ((textSeed % 10) + 10) % 10
        if (cs < 9) ((textSeed / 10) + cs).mod(4) else 4 + (kotlin.math.floor(textSeed / 10.0).toInt().mod(3))
    } else {
        val lt = ((textSeed % 4) + 4) % 4
        if (lt == 1 || lt == 2) (textSeed / 4 + lt).mod(4) else 4 + (kotlin.math.floor(textSeed / 4.0).toInt().mod(3))
    }
    val scaleMul = if (isChorus) 1.5f + (textSeed % 5) * 0.3f else 1f
    val w = max(fontSize * 2.5f * scaleMul, layoutWidth * 0.12f * scaleMul)
    val h = max(fontSize * 1.8f * scaleMul, layoutWidth * 0.08f * scaleMul)
    val alpha = ((if (isChorus) 0.4 else 0.25) + (textSeed % 10) * 0.03) * 0.75f
    val colorRole = if (textSeed % 2 == 0) 0 else 2
    val rot = if (variant == 1) (PI / 4).toFloat() else 0f
    return TextFixedGeoModel(variant, w, h, fontSize, alpha.toFloat(), colorRole, rot, startTime, settleTime)
}

internal fun buildGuideModel(
    segment: SonnetSegment, placement: Placement, fontSize: Float, textStartTime: Double, seedKey: Int
): GuideModel {
    val isHero = isEmphasisRole(placement.role)
    val rng = SonnetMath.Mulberry32(seedKey)
    val leadDuration = min(0.38, max(0.2, 0.18 + (segment.endTime - segment.startTime) * 0.1))
    val startTime = textStartTime - leadDuration
    val endTime = textStartTime + 0.65
    val fallbackDir = if (placement.timingPhase < 0.5) -1f else 1f
    val startX = if (placement.enterX != 0f) placement.enterX else fallbackDir * fontSize * 1.8f
    val startY = if (placement.enterY != 0f) placement.enterY else -fontSize * 0.9f

    val trails = ArrayList<GuideTrail>()
    if (isHero || rng.next() > 0.4) {
        val d = if (rng.next() > 0.5) 1f else -1f
        val yOff = ((rng.next() - 0.5) * fontSize * 0.8).toFloat()
        trails.add(GuideTrail(-d * fontSize * 2.5f, yOff + fontSize * 1.5f, -d * fontSize * 0.8f, yOff - fontSize * 2.0f, d * fontSize * 0.8f, yOff + fontSize * 2.0f, d * fontSize * 2.5f, yOff - fontSize * 1.5f, rng.next() * 0.15))
    }
    if (isHero || rng.next() > 0.6) {
        val d = if (rng.next() > 0.5) 1f else -1f
        trails.add(GuideTrail(-fontSize * 2.0f, -d * fontSize * 1.8f, fontSize * 2.0f, d * fontSize * 1.8f, -fontSize * 2.0f, d * fontSize * 1.8f, fontSize * 2.0f, -d * fontSize * 1.8f, rng.next() * 0.1))
    }

    var rectSpline: FloatArray? = null
    var rectDelay = 0.0
    var rectDuration = 0.0
    var rectThickness = 3f
    if (rng.next() > 0.4) {
        val length = fontSize * (1.2 + rng.next() * 1.5)
        val thickness = (if (isHero) 6 else 3) + rng.next() * 8
        val angle = (rng.next() - 0.5) * PI
        val rx = (rng.next() - 0.5) * fontSize * 1.2
        val ry = (rng.next() - 0.5) * fontSize * 1.2
        rectSpline = floatArrayOf(rx.toFloat(), ry.toFloat(), (rx + cos(angle) * length).toFloat(), (ry + sin(angle) * length).toFloat())
        rectThickness = (thickness * 0.7).toFloat()
        rectDelay = rng.next() * 0.15
        rectDuration = 0.25 + rng.next() * 0.2
    }

    val bursts = ArrayList<BurstShape>()
    val numShapes = if (isHero) 6 else 3
    repeat(numShapes) {
        bursts.add(
            BurstShape(
                rng.next() * PI * 2,
                (15 + rng.next() * 45) * (if (isHero) 1.0 else 0.7),
                (rng.next() - 0.5) * 8,
                ((if (isHero) 3.0 else 1.5) + rng.next() * 3.5).toFloat(),
                (rng.next() * 4).toInt()
            )
        )
    }
    return GuideModel(startTime, endTime, if (isHero) 0.95f else 0.7f, isHero, startX, startY, startX * 0.6f, startY * 0.4f, startX * 0.2f, startY * 0.1f, trails, rectSpline, rectDelay, rectDuration, rectThickness, bursts)
}

internal fun buildFrameDecorModel(segment: SonnetSegment, placement: Placement, fontSize: Float, shotStart: Double, shotEnd: Double): FrameDecorModel? {
    if (placement.role == SonnetRole.DECORATION) return null
    val hash = SonnetMath.fnvHash("${segment.text}:${segment.startOffset}:${segment.endOffset}:frame-decor").toLong() and 0xffffffffL
    if ((hash and 1023) / 1024.0 >= 0.4) return null
    val variant = ((hash shr 10) % 4).toInt()
    val pad = (fontSize * 0.22f).coerceIn(8f, 20f)
    val oddQuarter = kotlin.math.abs(placement.rotation - kotlin.math.round(placement.rotation / (PI / 2)) * (PI / 2)) < 1e-6 &&
        kotlin.math.abs(kotlin.math.round(placement.rotation / (PI / 2)).toInt() % 2) == 1
    val w = if (oddQuarter) placement.measuredHeight else placement.measuredWidth
    val h = if (oddQuarter) placement.measuredWidth else placement.measuredHeight
    val halfW = w / 2 + pad
    val halfH = h / 2 + pad
    val cornerGap = (min(halfW, halfH) * (if (variant == 1) 0.42f else 0.3f)).coerceIn(6f, 30f)
    val startTime = segment.graphemes.firstOrNull()?.startTime ?: segment.startTime
    val duration = resolveGlyphMotionDuration(shotStart, shotEnd) * 1.25
    return FrameDecorModel(halfW, halfH, cornerGap, pad, variant, startTime, startTime + duration)
}

class GlyphModel(
    val char: String,
    val baseX: Float, val baseY: Float,
    val enterX: Float, val enterY: Float,
    val entryRotation: Float, val rotation: Float,
    val startTime: Double, val settleTime: Double,
    val fontSize: Float, val weight: Int,
    val role: SonnetRole,
    val zDepth: Float,
    val caOffset: Float,
    val isDecoration: Boolean
)

class SegmentSceneModel(
    val segment: SonnetSegment,
    val role: SonnetRole,
    val fontSize: Float,
    val baseFontSize: Float,
    val x: Float, val y: Float,
    val enterX: Float, val enterY: Float,
    val placementRotation: Float,
    val isVerticalLayout: Boolean,
    val timingPhase: Float,
    val glyphs: List<GlyphModel>,
    val guide: GuideModel,
    val frameDecor: FrameDecorModel?,
    val textFixedGeo: TextFixedGeoModel?,
    val isStaff: Boolean,
    val ghostDuration: Double,
    val ghostNormalX: Float, val ghostNormalY: Float, val ghostSide: Float,
    val trackX: DoubleArray, val trackY: DoubleArray, val trackTimes: DoubleArray
)

class SonnetShotScene(
    val shot: SonnetShot,
    val segments: List<SegmentSceneModel>, // non-decoration first in layout order; decorations separated for draw order
    val decorations: List<SegmentSceneModel>,
    val textFixedGeos: List<TextFixedGeoModel>,
    val hudShapes: List<ProgressiveCmd>,
    val geoShapes: List<ProgressiveCmd>,
    val fixedGeoShapes: List<ProgressiveCmd>,
    val fixedGeoHatches: List<ProgressiveCmd>,
    val particles: List<ParticleModel>,
    val basePivotX: Double, val basePivotY: Double,
    val contentBounds: android.graphics.RectF,
    val focusRanges: List<Pair<Double, Double>>,
    val trackChannels: List<SegmentSceneModel>,
    val revealDoneTime: Double,
    val breathPhase: Double,
    val cueTimes: DoubleArray
)

class SonnetParagraphScenes(
    val paragraph: SonnetParagraph,
    val shots: List<SonnetShotScene>,
    val shotStarts: DoubleArray
)

object SonnetSceneBuilder {

    fun build(program: SonnetProgram, widthPx: Int, heightPx: Int, measurer: SonnetTextMeasurer): List<SonnetParagraphScenes> {
        val width = max(320f, widthPx.toFloat())
        val height = max(240f, heightPx.toFloat())
        val widthScale = (width / 1080f).coerceIn(0.75f, 1.8f)

        return program.paragraphs.mapIndexed { pIndex, paragraph ->
            val sceneSeed = SonnetMath.fnvHash("${program.seed}:${paragraph.id}")
            val shotScenes = paragraph.shots.mapIndexed { shotIndex, shot ->
                val compiledLines = shot.lines
                val linesSegments = compiledLines.map { it.segments.filter { s -> s.text.trim().isNotEmpty() } }.filter { it.isNotEmpty() }
                val segments = linesSegments.flatten()
                if (segments.isEmpty()) {
                    return@mapIndexed emptyShotScene(shot, sceneSeed, shotIndex, width, height, widthScale)
                }
                val wordCount = max(1, segments.count { it.isWordLike })
                val heroScale = when (shot.kind) {
                    SonnetMath.ShotKind.TYPE_IMPACT -> 1.55f
                    SonnetMath.ShotKind.QUIET_TABLEAU -> 0.82f
                    else -> 1f
                }
                val baseFontSize = ((width / max(7f, wordCount * 2.15f)) * heroScale).coerceIn(24f, 112f)

                val placements = resolvePlacements(linesSegments, shot.kind, width, height, baseFontSize, measurer)
                val shotSeed = sceneSeed + shotIndex * 97
                val segmentViews = ArrayList<SegmentSceneModel>()
                val decorations = ArrayList<SegmentSceneModel>()
                val textFixedGeos = ArrayList<TextFixedGeoModel>()

                placements.forEachIndexed { pIdx, placement ->
                    val seg = segments[placement.segmentIndex]
                    val fontSize = baseFontSize * placement.fontScale
                    val weight = roleWeight(placement.role)
                    val isDecoration = placement.role == SonnetRole.DECORATION

                    val normHash = SonnetMath.fnvHash("${seg.text}:${seg.startOffset}:${seg.endOffset}:$pIdx:normal-offset")
                    val normalOffset = if (placement.role == SonnetRole.SUPPORT) {
                        val dist = ((normHash.toLong() and 0xffffffffL) / 0xffffffffL * 2 - 1) * fontSize * 0.3f
                        val angle = placement.rotation + (if (!placement.layoutDirectionVertical) PI / 2 else 0.0)
                        (cos(angle) * dist).toFloat() to (sin(angle) * dist).toFloat()
                    } else 0f to 0f

                    val px = placement.x + normalOffset.first
                    val py = placement.y + normalOffset.second

                    if (seg.text == "♪") {
                        val guide = buildGuideModel(seg, placement, fontSize, shot.startTime, shotSeed + pIdx * 31)
                        segmentViews.add(
                            SegmentSceneModel(
                                seg, placement.role, fontSize, baseFontSize, px, py, placement.enterX, placement.enterY,
                                placement.rotation.toFloat(), false, placement.timingPhase,
                                emptyList(), guide, null, null, true,
                                0.5, 0f, 1f, 1f,
                                doubleArrayOf(px.toDouble()), doubleArrayOf(py.toDouble()), doubleArrayOf(shot.startTime)
                            )
                        )
                        return@forEachIndexed
                    }

                    val adjustedPlacement = Placement(
                        placement.segmentIndex, placement.role, placement.fontScale,
                        placement.measuredWidth, placement.measuredHeight, px, py,
                        placement.rotation, placement.enterX, placement.enterY,
                        placement.vertical, placement.layoutDirectionVertical, placement.timingPhase
                    )
                    val rawGlyphs = buildGlyphPlacements(seg, adjustedPlacement, fontSize, weight, shot.startTime, shot.endTime, measurer)
                    val isEmphasis = isEmphasisRole(placement.role)
                    val caOffset = if (!isDecoration) fontSize * (if (isEmphasis) 0.025f else 0.01f) else 0f
                    val zDepth = if (isDecoration) {
                        val h01 = SonnetMath.hash01(shotSeed, pIdx, 77)
                        (if (h01 > 0.5) 0.5 + h01 * 0.8 else -0.5 - h01 * 0.8).toFloat()
                    } else 0f

                    val glyphs = rawGlyphs.map { g ->
                        GlyphModel(
                            g.char, g.baseX, g.baseY, g.enterX, g.enterY,
                            g.entryRotation, placement.rotation.toFloat(), g.startTime, g.settleTime,
                            fontSize, weight, placement.role, zDepth, caOffset, isDecoration
                        )
                    }

                    val ghostNormalScreenX = (cos(-placement.rotation) * (if (placement.layoutDirectionVertical) 1.0 else 0.0) - sin(-placement.rotation) * (if (placement.layoutDirectionVertical) 0.0 else 1.0)).toFloat()
                    val ghostNormalScreenY = (sin(-placement.rotation) * (if (placement.layoutDirectionVertical) 1.0 else 0.0) + cos(-placement.rotation) * (if (placement.layoutDirectionVertical) 0.0 else 1.0)).toFloat()
                    val ghostSide = if (normHash % 2 == 0) 1f else -1f
                    val ghostDuration = min(0.7, max(0.4, (shot.endTime - shot.startTime) * 0.12 + 0.1))

                    val guide = buildGuideModel(seg, adjustedPlacement, fontSize, glyphs.firstOrNull()?.startTime ?: seg.startTime, shotSeed + pIdx * 31)
                    val frameDecor = if (!isDecoration) buildFrameDecorModel(seg, adjustedPlacement, fontSize, shot.startTime, shot.endTime) else null

                    val textSeed = seg.text.sumOf { it.code } + pIdx * 13
                    val isChorusEffect = paragraph.kind == SonnetMath.ParagraphKind.CHORUS || ((textSeed % 100) < 35)
                    val shapeThreshold = if (isChorusEffect) 26 else 15
                    val fixedGeo = if (frameDecor == null && (textSeed % 100) < shapeThreshold && !isDecoration && seg.isWordLike && glyphs.isNotEmpty()) {
                        resolveTextFixedGeo(textSeed, isChorusEffect, fontSize, width, glyphs[0].startTime, glyphs[0].settleTime)
                    } else null
                    if (fixedGeo != null) textFixedGeos.add(fixedGeo)

                    val trackGlyphs = glyphs
                    val model = SegmentSceneModel(
                        seg, placement.role, fontSize, baseFontSize, px, py, placement.enterX, placement.enterY,
                        placement.rotation.toFloat(), adjustedPlacement.vertical, placement.timingPhase,
                        glyphs, guide, frameDecor, fixedGeo, false, ghostDuration, ghostNormalScreenX, ghostNormalScreenY, ghostSide,
                        DoubleArray(trackGlyphs.size) { trackGlyphs[it].baseX.toDouble() },
                        DoubleArray(trackGlyphs.size) { trackGlyphs[it].baseY.toDouble() },
                        DoubleArray(trackGlyphs.size) { trackGlyphs[it].startTime }
                    )
                    if (isDecoration) decorations.add(model) else segmentViews.add(model)
                }

                val heroPlacement = placements.firstOrNull { it.role == SonnetRole.HERO }
                val focusX = if (shot.kind == SonnetMath.ShotKind.POSTER_BLOCKS) 0.0 else (heroPlacement?.x ?: 0f).toDouble()
                val focusY = if (shot.kind == SonnetMath.ShotKind.POSTER_BLOCKS) 0.0 else (heroPlacement?.y ?: 0f).toDouble()

                val trackSegments = segmentViews.filter { it.trackX.isNotEmpty() }
                val focusRanges = trackSegments.map { seg ->
                    (seg.trackTimes.firstOrNull() ?: shot.startTime) to (seg.trackTimes.lastOrNull() ?: shot.endTime)
                }
                val revealDoneTime = if (trackSegments.isNotEmpty()) trackSegments.maxOf { it.trackTimes.lastOrNull() ?: shot.endTime } else shot.endTime

                val hudVariant = SonnetMath.mixSeed(shotSeed, 0x9e3779b9.toInt()).mod(8)
                val geoVariant = SonnetMath.mixSeed(shotSeed, 0x27d4eb2d).mod(4)
                val fixedGeoVariant = SonnetMath.mixSeed(shotSeed, 0x85ebca6b.toInt()).mod(8)
                val decorVariant = SonnetMath.mixSeed(shotSeed, 0xc2b2ae35.toInt()).mod(6)
                val hasGeoMg = shot.kind == SonnetMath.ShotKind.TYPE_IMPACT || shot.kind == SonnetMath.ShotKind.FRAGMENT_COLLAGE
                val (fixedMain, fixedHatch) = if (hasGeoMg) buildFixedGeoShapes(fixedGeoVariant, min(width, height), shotSeed, widthScale) else Pair(emptyList(), emptyList())

                val contentBounds = android.graphics.RectF()
                if (segmentViews.isNotEmpty()) {
                    var minX = Float.MAX_VALUE
                    var minY = Float.MAX_VALUE
                    var maxX = -Float.MAX_VALUE
                    var maxY = -Float.MAX_VALUE
                    for (sv in segmentViews) {
                        if (sv.glyphs.isEmpty()) {
                            minX = min(minX, sv.x - baseFontSize)
                            maxX = max(maxX, sv.x + baseFontSize)
                            minY = min(minY, sv.y - baseFontSize * 3f)
                            maxY = max(maxY, sv.y + baseFontSize * 3f)
                        } else {
                            for (g in sv.glyphs) {
                                val pad = g.fontSize * 0.68f
                                minX = min(minX, g.baseX - pad)
                                maxX = max(maxX, g.baseX + pad)
                                minY = min(minY, g.baseY - pad)
                                maxY = max(maxY, g.baseY + pad)
                            }
                        }
                    }
                    contentBounds.set(minX, minY, maxX, maxY)
                }

                SonnetShotScene(
                    shot = shot,
                    segments = segmentViews,
                    decorations = decorations,
                    textFixedGeos = textFixedGeos,
                    hudShapes = buildHudShapes(hudVariant, width, height, shotSeed, widthScale),
                    geoShapes = if (hasGeoMg) buildGeoChaos(geoVariant, width, height, shotSeed, widthScale) else emptyList(),
                    fixedGeoShapes = fixedMain,
                    fixedGeoHatches = fixedHatch,
                    particles = buildParticles(shot.kind, decorVariant, width, height, shotSeed),
                    basePivotX = focusX,
                    basePivotY = focusY,
                    contentBounds = contentBounds,
                    focusRanges = focusRanges,
                    trackChannels = trackSegments,
                    revealDoneTime = revealDoneTime,
                    breathPhase = ((SonnetMath.fnvHash(shot.id).toLong() and 0xffffffffL) % 1024) / 1024.0 * PI * 2,
                    cueTimes = DoubleArray(shot.cues.size) { shot.cues[it].at }
                )
            }
            SonnetParagraphScenes(paragraph, shotScenes, DoubleArray(shotScenes.size) { shotScenes[it].shot.startTime })
        }
    }

    private fun emptyShotScene(shot: SonnetShot, sceneSeed: Int, shotIndex: Int, width: Float, height: Float, widthScale: Float): SonnetShotScene {
        val shotSeed = sceneSeed + shotIndex * 97
        return SonnetShotScene(
            shot, emptyList(), emptyList(), emptyList(),
            buildHudShapes(shotSeed.mod(8), width, height, shotSeed, widthScale),
            emptyList(), emptyList(), emptyList(), emptyList(),
            0.0, 0.0, android.graphics.RectF(), emptyList(), emptyList(), shot.endTime,
            ((SonnetMath.fnvHash(shot.id).toLong() and 0xffffffffL) % 1024) / 1024.0 * PI * 2,
            doubleArrayOf()
        )
    }
}
