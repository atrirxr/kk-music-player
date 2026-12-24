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
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

object SonnetMath {
    fun clamp01(value: Double): Double = min(1.0, max(0.0, value))

    private fun cubicCoordinate(p1: Double, p2: Double, t: Double): Double {
        val inv = 1.0 - t
        return 3.0 * inv * inv * t * p1 + 3.0 * inv * t * t * p2 + t * t * t
    }

    fun cubicBezier(x1: Double, y1: Double, x2: Double, y2: Double, value: Double): Double {
        val target = clamp01(value)
        if (target == 0.0 || target == 1.0) return target
        var low = 0.0
        var high = 1.0
        var param = target
        repeat(12) {
            val x = cubicCoordinate(x1, x2, param)
            if (x < target) low = param else high = param
            param = (low + high) / 2.0
        }
        return cubicCoordinate(y1, y2, param)
    }

    fun easeInOut(value: Double): Double = cubicBezier(0.65, 0.0, 0.35, 1.0, value)
    fun easeEnter(value: Double): Double = cubicBezier(0.22, 1.0, 0.36, 1.0, value)

    fun easeExpoOut(value: Double): Double =
        if (value >= 1.0) 1.0 else 1.0 - 2.0.pow(-10.0 * clamp01(value))

    fun easeElasticOut(value: Double): Double {
        val p = 0.3
        return 2.0.pow(-10.0 * value) * sin((value - p / 4.0) * (2.0 * PI) / p) + 1.0
    }

    fun easeOutCubic(value: Double): Double = 1.0 - (1.0 - clamp01(value)).pow(3)

    fun fnvHash(value: String): Int {
        var hash = 0x811c9dc5.toInt()
        for (i in value.indices) {
            hash = hash xor value[i].code
            hash = hash * 16777619
        }
        return hash
    }

    fun mixSeed(seed: Int, salt: Int): Int = (seed xor salt) * 2654435761.toInt()

    fun hash01(seed: Int, index: Int, salt: Int): Double {
        val mixed = mixSeed(seed + (index + 1) * 97, salt)
        return (mixed.toLong() and 0xffffffffL).toDouble() / 4294967296.0
    }

    class Mulberry32(seed: Int) {
        private var state: Int = seed
        fun next(): Double {
            state += 0x6d2b79f5
            var t = (state xor (state ushr 15)) * (1 or state)
            t = (t + ((t xor (t ushr 7)) * (61 or t))) xor t
            return ((t xor (t ushr 14)).toLong() and 0xffffffffL).toDouble() / 4294967296.0
        }
    }

    enum class ShotKind {
        EDITORIAL_COLUMN, TYPE_IMPACT, FRAGMENT_COLLAGE,
        TRACKING_RIBBON, MASK_REVEAL, POSTER_BLOCKS, QUIET_TABLEAU
    }

    enum class ParagraphKind { BREATH, VERSE, LIFT, CHORUS, BREAK, OUTRO }

    enum class TransitionKind { FAST_BLUR, MONO_GLITCH, CAMERA_PULL }

    data class ShotMotionFrame(val x: Double, val y: Double, val scale: Double, val rotation: Double)

    fun resolveShotPathProgress(kind: ShotKind, progress: Double): Double {
        val linear = clamp01(progress)
        if (kind == ShotKind.TRACKING_RIBBON || kind == ShotKind.FRAGMENT_COLLAGE ||
            kind == ShotKind.QUIET_TABLEAU || kind == ShotKind.POSTER_BLOCKS
        ) {
            return linear * 0.55 + easeInOut(linear) * 0.45
        }
        if (linear < 0.18) return easeExpoOut(linear / 0.18) * 0.22
        if (linear < 0.78) return 0.22 + ((linear - 0.18) / 0.6) * 0.56
        val settle = (linear - 0.78) / 0.22
        return 0.78 + (1.0 - (1.0 - settle) * (1.0 - settle)) * 0.22
    }

    fun resolveShotMotionFrame(kind: ShotKind, progress: Double): ShotMotionFrame {
        val linear = clamp01(progress)
        val eased = resolveShotPathProgress(kind, linear)
        return when (kind) {
            ShotKind.EDITORIAL_COLUMN -> ShotMotionFrame(
                -0.055 + eased * 0.095, 0.025 - eased * 0.04,
                0.98 + eased * 0.07, -0.006 + eased * 0.01
            )
            ShotKind.TYPE_IMPACT -> ShotMotionFrame(
                -0.035 + eased * 0.07, 0.018 - eased * 0.028,
                1.0 + (1.0 - easeExpoOut(min(linear / 0.18, 1.0))) * 0.22 + eased * 0.08,
                -0.01 + eased * 0.016
            )
            ShotKind.FRAGMENT_COLLAGE -> ShotMotionFrame(
                -0.045 + eased * 0.085, 0.028 - sin(eased * PI) * 0.055,
                0.97 + eased * 0.09, -0.014 + eased * 0.028
            )
            ShotKind.TRACKING_RIBBON -> ShotMotionFrame(
                -0.16 + eased * 0.28, 0.05 - eased * 0.085,
                0.98 + eased * 0.07, 0.008 - eased * 0.014
            )
            ShotKind.MASK_REVEAL -> ShotMotionFrame(
                0.035 - eased * 0.065, 0.1 - eased * 0.135,
                0.96 + eased * 0.12, -0.006 + eased * 0.009
            )
            ShotKind.POSTER_BLOCKS -> ShotMotionFrame(
                -0.012 + eased * 0.024, 0.008 - eased * 0.016,
                0.99 + eased * 0.025, -0.0015 + eased * 0.003
            )
            ShotKind.QUIET_TABLEAU -> ShotMotionFrame(
                -0.022 + eased * 0.04, 0.014 - eased * 0.025,
                1.0 + eased * 0.028, -0.002 + eased * 0.003
            )
        }
    }

    fun resolveCameraBreath(time: Double, phase: Double): ShotMotionFrame {
        val tau = time * PI * 2.0
        return ShotMotionFrame(
            (sin(tau * 0.13 + phase) * 0.65 + sin(tau * 0.31 + phase * 1.7) * 0.35) * 0.006,
            (cos(tau * 0.11 + phase * 2.3) * 0.65 + sin(tau * 0.29 + phase * 0.9) * 0.35) * 0.006,
            sin(tau * 0.09 + phase * 1.3) * 0.002,
            sin(tau * 0.07 + phase * 2.9) * 0.0015
        )
    }

    fun resolveBreathWeight(time: Double, revealDoneTime: Double, rampDuration: Double = 1.2): Double =
        easeInOut(clamp01((time - revealDoneTime) / rampDuration))

    data class TransitionFrame(
        val alpha: Double = 1.0,
        val blur: Double = 0.0,
        val glitch: Double = 0.0,
        val glitchSeed: Double = 0.0,
        val scale: Double = 1.0
    )

    fun paragraphTransition(kind: TransitionKind, isExit: Boolean, progress: Double, seed: Double): TransitionFrame =
        resolveTransitionEffect(kind, isExit, progress, seed)

    private fun resolveTransitionEffect(kind: TransitionKind, isExit: Boolean, progress: Double, seed: Double): TransitionFrame {
        val linear = clamp01(progress)
        val amount = if (isExit) easeInOut(linear) else 1.0 - easeInOut(linear)
        return when (kind) {
            TransitionKind.FAST_BLUR -> TransitionFrame(
                alpha = if (isExit) 1.0 - amount else 1.0 - amount * 0.82,
                blur = amount * 14.0
            )
            TransitionKind.MONO_GLITCH -> TransitionFrame(
                alpha = if (isExit && linear > 0.86) 1.0 - (linear - 0.86) / 0.14 else 1.0,
                glitch = amount,
                glitchSeed = seed * 0.0001 + kotlin.math.floor(linear * 14.0) * 0.173
            )
            TransitionKind.CAMERA_PULL -> TransitionFrame(
                alpha = if (isExit) 1.0 - amount else 1.0 - amount * 0.72
            )
        }
    }

    private fun boundaryKind(seed: Int, boundaryIndex: Int): TransitionKind {
        val mixed = (seed xor ((boundaryIndex + 1) * -1640531527)).toLong() and 0xffffffffL
        val values = TransitionKind.values()
        return values[(mixed % values.size).toInt()]
    }

    fun resolveShotBoundaryTransition(
        shotStarts: DoubleArray,
        activeShotIndex: Int,
        time: Double
    ): TransitionFrame? {
        if (shotStarts.size < 2 || activeShotIndex !in shotStarts.indices) return null
        val seed = 7919
        if (activeShotIndex > 0) {
            val duration = min(0.24, max(0.14, (shotStarts[activeShotIndex] - shotStarts[activeShotIndex - 1]) * 0.18))
            if (time <= shotStarts[activeShotIndex] + duration) {
                return resolveTransitionEffect(
                    boundaryKind(seed, activeShotIndex - 1), false,
                    (time - shotStarts[activeShotIndex]) / duration, seed * 0.13 + activeShotIndex * 97
                )
            }
        }
        if (activeShotIndex + 1 >= shotStarts.size) return null
        val duration = min(0.24, max(0.14, (shotStarts[activeShotIndex + 1] - shotStarts[activeShotIndex]) * 0.18))
        val start = shotStarts[activeShotIndex + 1] - duration
        if (time < start) return null
        return resolveTransitionEffect(
            boundaryKind(seed, activeShotIndex), true,
            (time - start) / duration, seed * 0.13 + (activeShotIndex + 1) * 97
        )
    }

    fun focusWeights(ranges: List<Pair<Double, Double>>, time: Double, sigma: Double = 0.35): DoubleArray {
        if (ranges.isEmpty()) return DoubleArray(0)
        val safeSigma = max(0.001, sigma)
        val logs = DoubleArray(ranges.size)
        var maxLog = Double.NEGATIVE_INFINITY
        for (i in ranges.indices) {
            val s = min(ranges[i].first, ranges[i].second)
            val e = max(ranges[i].first, ranges[i].second)
            val d = if (time < s) s - time else if (time > e) time - e else 0.0
            val lw = -(d * d) / (2.0 * safeSigma * safeSigma)
            logs[i] = lw
            if (lw > maxLog) maxLog = lw
        }
        var total = 0.0
        for (i in logs.indices) {
            logs[i] = exp(logs[i] - maxLog)
            total += logs[i]
        }
        if (total > 0) for (i in logs.indices) logs[i] /= total
        return logs
    }

    data class FocusPoint(val x: Double, val y: Double)

    fun segmentFocus(
        glyphX: DoubleArray, glyphY: DoubleArray, glyphTimes: DoubleArray,
        time: Double, trackingFactor: Double = 0.5
    ): FocusPoint {
        val n = glyphX.size
        if (n == 0) return FocusPoint(0.0, 0.0)
        val cx = (glyphX[0] + glyphX[n - 1]) * 0.5
        val cy = (glyphY[0] + glyphY[n - 1]) * 0.5
        fun fx(v: Double) = cx + (v - cx) * trackingFactor
        fun fy(v: Double) = cy + (v - cy) * trackingFactor
        if (time <= glyphTimes[0]) return FocusPoint(fx(glyphX[0]), fy(glyphY[0]))
        if (time >= glyphTimes[n - 1]) return FocusPoint(fx(glyphX[n - 1]), fy(glyphY[n - 1]))
        for (i in 0 until n - 1) {
            if (time >= glyphTimes[i] && time <= glyphTimes[i + 1]) {
                val p = (time - glyphTimes[i]) / max(0.001, glyphTimes[i + 1] - glyphTimes[i])
                return FocusPoint(
                    fx(glyphX[i] + (glyphX[i + 1] - glyphX[i]) * p),
                    fy(glyphY[i] + (glyphY[i + 1] - glyphY[i]) * p)
                )
            }
        }
        return FocusPoint(fx(glyphX[0]), fy(glyphY[0]))
    }

    data class CuePop(val zoom: Double, val rotationRad: Double, val iconScale: Double)

    fun resolveCuePop(cueTimes: DoubleArray, time: Double): CuePop {
        var lastIdx = -1
        for (i in cueTimes.indices) {
            if (time >= cueTimes[i]) lastIdx = i else break
        }
        if (lastIdx < 0) return CuePop(1.0, 0.0, 1.0)
        val dt = time - cueTimes[lastIdx]
        if (dt > 0.6) return CuePop(1.0, 0.0, 1.0)
        val k = exp(-dt * 8.0)
        val sign = if (lastIdx % 2 == 0) 1.0 else -1.0
        return CuePop(1.0 + 0.026 * k, 0.75 * PI / 180.0 * k * sign, 1.0 + 0.3 * k)
    }

    fun glitchBandShift(coarseBand: Int, fineBand: Int, amount: Double, seed: Double, widthPx: Float): Pair<Float, Float> {
        fun fract(v: Double) = v - kotlin.math.floor(v)
        val coarseNoise = fract(sin((coarseBand * 12.9898 + seed * 78.233) % 997.0) * 43758.5453)
        val fineNoise = fract(sin(((fineBand + 41.0) * 12.9898 + seed * 1.37 * 78.233) % 997.0) * 43758.5453)
        val coarseGate = if (coarseNoise >= 0.58) 1.0 else 0.0
        val fineGate = if (fineNoise >= 0.88) 1.0 else 0.0
        val coarseHash = fract(sin(((coarseBand + 17.0) * 12.9898 + seed * 78.233) % 997.0) * 43758.5453)
        val fineHash = fract(sin(((fineBand + 73.0) * 12.9898 + seed * 1.37 * 78.233) % 997.0) * 43758.5453)
        val coarseShift = (coarseHash * 2.0 - 1.0) * coarseGate * amount * 0.1 * widthPx
        val fineShift = (fineHash * 2.0 - 1.0) * fineGate * amount * 0.037 * widthPx
        val tear = (coarseGate * (coarseNoise - 0.58) + fineGate * 0.12) * amount
        val brightness = (1.0 + tear * 0.42).coerceIn(0.6, 1.8)
        return (coarseShift + fineShift).toFloat() to brightness.toFloat()
    }

    fun segmentProgress(startTime: Double, settleTime: Double, time: Double): Double =
        easeExpoOut(clamp01((time - startTime) / max(endFloor(settleTime - startTime), 0.001)))

    private fun endFloor(v: Double) = max(0.08, v)
}
