/*
 * Adapted from meetube / MeeTube (https://github.com/yashoncode/meetube),
 * MeeTube's GlassView (Java) -> Kotlin/Android Canvas port.
 * Copyright (C) 2026-present yashoncode.
 * Licensed under the GNU General Public License v3.0 (GPL-3.0).
 *
 * The AGSL rounded-rect refraction-with-dispersion and specular highlight shaders
 * are ported from Kyant backdrop v2.0.0 (https://github.com/Kyant0/backdrop),
 * Copyright (c) 2025 Kyant, licensed under the Apache License 2.0
 * (as vendored by meetube).
 * See THIRD_PARTY_NOTICES.md, licenses/meetube-GPL-3.0.txt and LICENSE.
 */

package com.ran.kk_music_player.ui.glass

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.AttributeSet
import android.view.View
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import androidx.annotation.RequiresApi
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.ran.kk_music_player.R
import java.util.Random
import java.util.function.Consumer

/**
 * MeeTube 同款液态玻璃容器：
 * 1. API 31+：采样 GlassSource 的 RenderNode，1.5x 饱和度 + 8dp 模糊；
 * 2. API 33+ 且开启液态玻璃：Kyant Backdrop 圆角矩形边缘透镜折射 + 七通道色散；
 * 3. 叠加 tint、细噪点与 45° 镜面高光边缘。API 31 以下回退为深色/浅色半透明 tint。
 */
class GlassView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    companion object {
        private const val BLUR_DP = 8f
        private const val SATURATION = 1.5f
        private const val REFRACTION_HEIGHT_DP = 24f
        private const val REFRACTION_AMOUNT_DP = 24f
        private const val HIGHLIGHT_ANGLE = 45f
        internal const val TAB_INSET_DP = 4f
        private const val NOISE_ALPHA = 6
        private const val FALLBACK_ALPHA = 0xEB
        private val sNoiseLock = Any()
        private var sNoise: Bitmap? = null

        private val ROUNDED_RECT_SDF =
            "float sdRoundedRect(float2 coord, float2 halfSize, float radius) {\n" +
                "    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));\n" +
                "    float outside = length(max(cornerCoord, 0.0)) - radius;\n" +
                "    float inside = min(max(cornerCoord.x, cornerCoord.y), 0.0);\n" +
                "    return outside + inside;\n" +
                "}\n" +
                "float2 gradSdRoundedRect(float2 coord, float2 halfSize, float radius) {\n" +
                "    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));\n" +
                "    if (cornerCoord.x >= 0.0 || cornerCoord.y >= 0.0) {\n" +
                "        return sign(coord) * normalize(max(cornerCoord, 0.0));\n" +
                "    } else {\n" +
                "        float gradX = step(cornerCoord.y, cornerCoord.x);\n" +
                "        return sign(coord) * float2(gradX, 1.0 - gradX);\n" +
                "    }\n" +
                "}\n"

        // Kyant backdrop v2.0.0 (Apache License 2.0, © 2025 Kyant)，见 THIRD_PARTY_NOTICES.md
        val REFRACTION_AGSL: String =
            "uniform shader content;\n" +
                "uniform float2 size;\n" +
                "uniform float radius;\n" +
                "uniform float refractionHeight;\n" +
                "uniform float refractionAmount;\n" +
                "uniform float depthEffect;\n" +
                "uniform float chromaticAberration;\n" +
                ROUNDED_RECT_SDF +
                "float circleMap(float x) {\n" +
                "    return 1.0 - sqrt(1.0 - x * x);\n" +
                "}\n" +
                "half4 main(float2 coord) {\n" +
                "    float2 halfSize = size * 0.5;\n" +
                "    float2 centeredCoord = coord - halfSize;\n" +
                "    float sd = sdRoundedRect(centeredCoord, halfSize, radius);\n" +
                "    if (-sd >= refractionHeight) {\n" +
                "        return content.eval(coord);\n" +
                "    }\n" +
                "    sd = min(sd, 0.0);\n" +
                "    float d = circleMap(1.0 - -sd / refractionHeight) * refractionAmount;\n" +
                "    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));\n" +
                "    float2 grad = normalize(gradSdRoundedRect(centeredCoord, halfSize, gradRadius)" +
                " + depthEffect * normalize(centeredCoord));\n" +
                "    float2 refractedCoord = coord + d * grad;\n" +
                "    float dispersionIntensity = chromaticAberration" +
                " * ((centeredCoord.x * centeredCoord.y) / (halfSize.x * halfSize.y));\n" +
                "    float2 dispersedCoord = d * grad * dispersionIntensity;\n" +
                "    half4 color = half4(0.0);\n" +
                "    half4 red = content.eval(refractedCoord + dispersedCoord);\n" +
                "    color.r += red.r / 3.5;\n" +
                "    color.a += red.a / 7.0;\n" +
                "    half4 orange = content.eval(refractedCoord + dispersedCoord * (2.0 / 3.0));\n" +
                "    color.r += orange.r / 3.5;\n" +
                "    color.g += orange.g / 7.0;\n" +
                "    color.a += orange.a / 7.0;\n" +
                "    half4 yellow = content.eval(refractedCoord + dispersedCoord * (1.0 / 3.0));\n" +
                "    color.r += yellow.r / 3.5;\n" +
                "    color.g += yellow.g / 3.5;\n" +
                "    color.a += yellow.a / 7.0;\n" +
                "    half4 green = content.eval(refractedCoord);\n" +
                "    color.g += green.g / 3.5;\n" +
                "    color.a += green.a / 7.0;\n" +
                "    half4 cyan = content.eval(refractedCoord - dispersedCoord * (1.0 / 3.0));\n" +
                "    color.g += cyan.g / 3.5;\n" +
                "    color.b += cyan.b / 3.0;\n" +
                "    color.a += cyan.a / 7.0;\n" +
                "    half4 blue = content.eval(refractedCoord - dispersedCoord * (2.0 / 3.0));\n" +
                "    color.b += blue.b / 3.0;\n" +
                "    color.a += blue.a / 7.0;\n" +
                "    half4 purple = content.eval(refractedCoord - dispersedCoord);\n" +
                "    color.r += purple.r / 7.0;\n" +
                "    color.b += purple.b / 3.0;\n" +
                "    color.a += purple.a / 7.0;\n" +
                "    return color;\n" +
                "}\n"

        private val HIGHLIGHT_AGSL: String =
            "uniform float2 size;\n" +
                "uniform float radius;\n" +
                "layout(color) uniform half4 color;\n" +
                "uniform float angle;\n" +
                "uniform float falloff;\n" +
                ROUNDED_RECT_SDF +
                "half4 main(float2 coord) {\n" +
                "    float2 halfSize = size * 0.5;\n" +
                "    float2 centeredCoord = coord - halfSize;\n" +
                "    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));\n" +
                "    float2 grad = gradSdRoundedRect(centeredCoord, halfSize, gradRadius);\n" +
                "    float2 normal = float2(cos(angle), sin(angle));\n" +
                "    float d = dot(grad, normal);\n" +
                "    float intensity = pow(abs(d), falloff);\n" +
                "    return color * intensity;\n" +
                "}\n"

        private fun noiseBitmap(): Bitmap {
            synchronized(sNoiseLock) {
                sNoise?.let { return it }
                val size = 96
                val px = IntArray(size * size)
                val random = Random(7)
                for (i in px.indices) {
                    val v = random.nextInt(256)
                    px[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                }
                return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888).also { sNoise = it }
            }
        }

        private fun setupRim(paint: Paint, density: Float) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = density
            paint.maskFilter = BlurMaskFilter(0.25f * density, BlurMaskFilter.Blur.NORMAL)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                paint.blendMode = BlendMode.PLUS
            }
        }

        @RequiresApi(Build.VERSION_CODES.TIRAMISU)
        private fun buildHighlightShader(w: Int, h: Int, radius: Float): Shader {
            val shader = RuntimeShader(HIGHLIGHT_AGSL)
            shader.setColorUniform("color", 0x80FFFFFF.toInt())
            shader.setFloatUniform("angle", Math.toRadians(HIGHLIGHT_ANGLE.toDouble()).toFloat())
            shader.setFloatUniform("falloff", 1f)
            updateHighlightShader(shader, w, h, radius)
            return shader
        }

        @RequiresApi(Build.VERSION_CODES.TIRAMISU)
        private fun updateHighlightShader(shader: RuntimeShader, w: Int, h: Int, radius: Float) {
            shader.setFloatUniform("size", w.toFloat(), h.toFloat())
            shader.setFloatUniform("radius", radius)
        }

        private fun rimShader(w: Int, h: Int, radius: Float): Shader {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                buildHighlightShader(w, h, radius)
            } else {
                LinearGradient(
                    0f, 0f, 0f, h.toFloat(),
                    intArrayOf(0x66FFFFFF, 0x14FFFFFF, 0x0AFFFFFF, 0x2EFFFFFF),
                    floatArrayOf(0f, 0.35f, 0.7f, 1f), Shader.TileMode.CLAMP
                )
            }
        }

        /** 静态高光描边 Drawable，可用于非 GlassView 的圆角边框。 */
        @JvmStatic
        fun rim(cornerPx: Float, density: Float): Drawable {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            setupRim(paint, density)
            val rect = RectF()
            return object : Drawable() {
                override fun onBoundsChange(bounds: Rect) {
                    rect.set(bounds)
                    val r = Math.min(cornerPx, Math.min(bounds.width(), bounds.height()) / 2f)
                    paint.shader = if (bounds.isEmpty) null else rimShader(bounds.width(), bounds.height(), r)
                }

                override fun draw(canvas: Canvas) {
                    paint.shader?.let { canvas.drawRoundRect(rect, cornerPx, cornerPx, paint) }
                }

                override fun setAlpha(alpha: Int) {
                    paint.alpha = alpha
                }

                override fun setColorFilter(colorFilter: ColorFilter?) {
                    paint.colorFilter = colorFilter
                }

                override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
            }
        }
    }

    private val density: Float = resources.displayMetrics.density
    private var corner: Float
    private val baseCorner: Float
    private var liquid: Boolean
    private val baseLiquid: Boolean
    private var tint: Int
    private var onGlass: Boolean
    private var rimOn = true
    private var glassShown = true
    private var tintOnly = false
    private var blurDp: Float = BLUR_DP
    private val maxWidth: Int
    private var fadeBottom: Int
    private var fadeUp = false

    private var barHighlightBoost = 0f
    private val tintPaint = Paint()
    private val noisePaint = Paint()
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimRect = RectF()
    private val fadePaint = Paint()
    private val loc = IntArray(2)
    private val sourceLoc = IntArray(2)
    private var recordedX = Int.MIN_VALUE
    private var recordedY = Int.MIN_VALUE
    private var effectW = -1
    private var effectH = -1

    private var source: GlassSource? = null
    private var node: RenderNode? = null

    internal var rodEnabled = false
        private set
    internal var suppressTabGlass: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    /** 可选的外部选中槽锚点：让非 BottomNavigationView 的底栏也能显示同款 tabRod 小玻璃胶囊。 */
    var tabAnchorView: View? = null
        set(value) {
            if (field !== value) {
                field = value
                litTabMoved()
                invalidate()
            }
        }
    private var barRod: LiquidRod? = null
    private var tabRod: LiquidRod? = null
    private val rodBox = RectF()
    private val tabBox = RectF()
    private val tabNow = RectF()
    private val tabRect = Rect()
    private var tabAlpha = 0f

    // RuntimeShader 用 Any 持有，避免 API 33 以下设备类加载校验引用该类
    private var lensShader: Any? = null
    private var highlightShader: Any? = null

    internal var frostAlpha = 255

    private val trackPosition = ViewTreeObserver.OnPreDrawListener {
        if (canBeLive() && hasMoved()) invalidate()
        if (barRod != null && litTabMoved()) invalidate()
        // 雪花在 GlassSource 外直绘：雪花活动时驱动折射玻璃同步重绘，使雪经过玻璃实时弯折
        if (barRod != null && canBeLive() && source?.hasLiveSnowEffect() == true) invalidate()
        true
    }
    private val trackScroll = ViewTreeObserver.OnScrollChangedListener {
        if (canBeLive()) invalidate()
    }

    init {
        val a = context.obtainStyledAttributes(attrs, R.styleable.GlassView)
        corner = a.getDimension(R.styleable.GlassView_glassCornerRadius, 24 * density)
        tint = a.getColor(R.styleable.GlassView_glassTint, 0x66121212)
        liquid = a.getBoolean(R.styleable.GlassView_glassLiquid, true)
        baseCorner = corner
        baseLiquid = liquid
        onGlass = a.getBoolean(R.styleable.GlassView_glassOnGlass, false)
        maxWidth = a.getDimensionPixelSize(R.styleable.GlassView_glassMaxWidth, 0)
        fadeBottom = a.getDimensionPixelSize(R.styleable.GlassView_glassFadeBottom, 0)
        a.getBoolean(R.styleable.GlassView_glassTopBar, false)
        a.recycle()

        fadePaint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        setWillNotDraw(false)
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radius(view.width, view.height))
                outline.alpha = if (glassShown) 1f else 0f
            }
        }
        clipToOutline = true
        noisePaint.shader = BitmapShader(noiseBitmap(), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        noisePaint.alpha = NOISE_ALPHA
        setupRim(rimPaint, density)
    }

    fun setTint(value: Int) {
        tint = value
        invalidate()
    }

    fun getTint(): Int = tint

    fun setBlur(dp: Float) {
        if (blurDp != dp) {
            blurDp = dp
            effectW = -1
            invalidate()
        }
    }

    fun setShape(cornerPx: Float, liquidEnabled: Boolean) {
        val newCorner = if (cornerPx.isNaN()) baseCorner else cornerPx
        val newLiquid = liquidEnabled && baseLiquid
        if (newCorner == corner && newLiquid == liquid) return
        corner = newCorner
        liquid = newLiquid
        effectW = -1
        invalidateOutline()
        if (width > 0) onSizeChanged(width, height, width, height)
        invalidate()
    }

    fun setRim(on: Boolean) {
        if (rimOn != on) {
            rimOn = on
            invalidate()
        }
    }

    /** 给底栏单独加边缘白色折射高光：只增强描边折射亮度，不加内发光光晕；boost 为 0 时走默认 LiquidRod。 */
    fun setBarHighlightBoost(boost: Float) {
        val value = boost.coerceIn(0f, 2f)
        if (barHighlightBoost == value) return
        barHighlightBoost = value
        barRod?.highlightBoost = value
        invalidate()
    }

    fun setGlassShown(shown: Boolean) {
        if (glassShown != shown) {
            glassShown = shown
            invalidateOutline()
            invalidate()
        }
    }

    fun setFadeBottom(px: Int) {
        if (fadeBottom == px) return
        fadeBottom = px
        if (px > 0 && height > 0) {
            fadePaint.shader = LinearGradient(0f, height - px.toFloat(), 0f, height.toFloat(), 0xFF000000.toInt(), 0x00000000, Shader.TileMode.CLAMP)
        }
        invalidate()
    }

    /** meetube NavStyle.LIQUID：开启 LiquidRod 实心透明折射玻璃棒替代传统毛玻璃。 */
    fun setRod(on: Boolean) {
        val rod = on && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        if (rod == (barRod != null)) return
        barRod = if (rod) LiquidRod(LiquidRod.BAR, light = false, dp = density) else null
        tabRod = if (rod) LiquidRod(LiquidRod.TAB, light = false, dp = density) else null
        rodEnabled = rod
        tabBox.setEmpty()
        effectW = -1
        invalidate()
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun drawRod(canvas: Canvas) {
        val rod = barRod ?: return
        hasMoved()
        recordedX = loc[0] - sourceLoc[0]
        recordedY = loc[1] - sourceLoc[1]
        rodBox.set(0f, 0f, width.toFloat(), height.toFloat())
        rod.setAlpha(1f)
        rod.draw(canvas, rodBox, if (blurDp <= 0.5f) 0f else blurDp * density, Consumer { behind ->
            drawPage(behind)
        })
        drawRodTint(canvas)
        litTabMoved()
        if (!tabBox.isEmpty && tabAlpha > 0f) {
            val tab = tabRod
            if (tab != null) {
                tab.setAlpha(tabAlpha)
                tab.draw(canvas, tabBox, 0f, Consumer { behind ->
                    drawPage(behind)
                    drawRodAgain(behind)
                })
            }
        }
    }

    private fun drawRodTint(canvas: Canvas) {
        if (tint ushr 24 != 0) {
            tintPaint.color = tint
            val r = radius(width, height)
            canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, tintPaint)
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    internal fun drawRodAgain(canvas: Canvas) {
        barRod?.let {
            it.redraw(canvas)
            drawRodTint(canvas)
        }
    }

    internal fun drawTabsOnly(canvas: Canvas) {
        dispatchDraw(canvas)
    }

    private fun litTabMoved(): Boolean {
        tabNow.setEmpty()
        var alpha = 0f
        val anchor = tabAnchorView
        if (anchor != null) {
            if (!suppressTabGlass && anchor.width > 0 && anchor.height > 0 && anchor.isShown && barRod != null) {
                anchor.getDrawingRect(tabRect)
                offsetDescendantRectToMyCoords(anchor, tabRect)
                tabNow.set(tabRect)
                tabNow.inset(TAB_INSET_DP * density, 0f)
                // 乘上父容器透明度：NavFold 收缩时整个 playerNavBar 淡出，小胶囊也跟着淡出而不悬空。
                var a = anchor.alpha
                var p = anchor.parent as? View
                while (p != null && p !== this) {
                    a *= p.alpha
                    p = p.parent as? View
                }
                alpha = a
            }
        } else {
            for (i in 0 until childCount) {
                val child = getChildAt(i)
                if (child !is BottomNavigationView) continue
                val nav = child
                val tab = if (!suppressTabGlass && nav.itemBackground is ColorDrawable) {
                    nav.findViewById<View>(nav.selectedItemId)
                } else null
                if (tab != null && tab.width > 0 && nav.visibility == VISIBLE) {
                    tab.getDrawingRect(tabRect)
                    offsetDescendantRectToMyCoords(tab, tabRect)
                    tabNow.set(tabRect)
                    tabNow.inset(TAB_INSET_DP * density, 0f)
                    alpha = nav.alpha
                }
                break
            }
        }
        val moved = tabNow != tabBox || alpha != tabAlpha
        tabBox.set(tabNow)
        tabAlpha = alpha
        return moved
    }

    /** 设置被采样的内容层（不能把本 View 放进 source 内）。 */
    fun setSource(source: GlassSource?) {
        this.source = source
        if (source?.node != null && node == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            node = RenderNode("KK liquid glass")
        }
        recordedX = Int.MIN_VALUE
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (maxWidth > 0 && MeasureSpec.getSize(widthMeasureSpec) > maxWidth) {
            super.onMeasure(
                MeasureSpec.makeMeasureSpec(maxWidth, MeasureSpec.getMode(widthMeasureSpec)),
                heightMeasureSpec
            )
        } else {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        viewTreeObserver.addOnPreDrawListener(trackPosition)
        viewTreeObserver.addOnScrollChangedListener(trackScroll)
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(trackPosition)
        viewTreeObserver.removeOnScrollChangedListener(trackScroll)
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rimRect.set(0f, 0f, w.toFloat(), h.toFloat())
        if (w <= 0 || h <= 0) return
        val r = radius(w, h)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val existing = highlightShader
            if (existing is RuntimeShader) {
                updateHighlightShader(existing, w, h, r)
            } else {
                highlightShader = buildHighlightShader(w, h, r)
            }
            rimPaint.shader = highlightShader as Shader
        } else {
            rimPaint.shader = rimShader(w, h, r)
        }
        if (fadeUp) {
            fadeBottom = h
            fadePaint.shader = fadeGradient(h)
        } else if (fadeBottom > 0) {
            fadePaint.shader = LinearGradient(
                0f, h - fadeBottom.toFloat(), 0f, h.toFloat(),
                0xFF000000.toInt(), 0x00000000, Shader.TileMode.CLAMP
            )
        }
    }

    private fun fadeGradient(h: Int): Shader =
        LinearGradient(0f, 0f, 0f, h.toFloat(), 0x00000000, 0xFF000000.toInt(), Shader.TileMode.CLAMP)

    override fun onDraw(canvas: Canvas) {
        if (!glassShown || frostAlpha == 0) {
            super.onDraw(canvas)
            return
        }
        val live = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && node != null && source?.node != null &&
            !tintOnly && canvas.isHardwareAccelerated() && width > 0 && height > 0
        val liquidOn = liquid && Glass.isLiquid(context)
        if (live && barRod != null && liquidOn && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            drawRod(canvas)
            super.onDraw(canvas)
            return
        }

        val faded = if (fadeBottom > 0) canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null) else -1
        if (live) {
            drawBackdrop(canvas)
            tintPaint.color = tint
        } else if (onGlass) {
            tintPaint.color = tint
        } else {
            tintPaint.color = (tint and 0x00FFFFFF) or (FALLBACK_ALPHA shl 24)
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), tintPaint)
        if (liquidOn) {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), noisePaint)
            if (rimOn) {
                val r = radius(width, height)
                canvas.drawRoundRect(rimRect, r, r, rimPaint)
            }
        }
        if (faded >= 0) {
            canvas.drawRect(0f, height - fadeBottom.toFloat(), width.toFloat(), height.toFloat(), fadePaint)
            canvas.restoreToCount(faded)
        }
        super.onDraw(canvas)
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun drawBackdrop(canvas: Canvas) {
        val n = node ?: return
        val src = source ?: return
        hasMoved()
        recordedX = loc[0] - sourceLoc[0]
        recordedY = loc[1] - sourceLoc[1]
        val w = width
        val h = height
        n.setPosition(0, 0, w, h)
        if (w != effectW || h != effectH) {
            effectW = w
            effectH = h
            n.setRenderEffect(effect(w, h))
        }
        val recording = n.beginRecording()
        try {
            recording.translate(-recordedX.toFloat(), -recordedY.toFloat())
            src.ground()?.draw(recording)
            src.node?.let { recording.drawRenderNode(it) }
        } finally {
            n.endRecording()
        }
        val saved = canvas.save()
        canvas.drawRenderNode(n)
        canvas.restoreToCount(saved)
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun effect(w: Int, h: Int): RenderEffect {
        val blur = (blurDp * density).coerceAtLeast(0.5f)
        val saturate = ColorMatrix().apply { setSaturation(SATURATION) }
        val frost = RenderEffect.createBlurEffect(
            blur, blur,
            RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(saturate)),
            Shader.TileMode.CLAMP
        )
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || !liquid || !Glass.isLiquid(context)) {
            return frost
        }
        if (lensShader == null) lensShader = RuntimeShader(REFRACTION_AGSL)
        val lens = lensShader as RuntimeShader
        lens.setFloatUniform("size", w.toFloat(), h.toFloat())
        lens.setFloatUniform("radius", radius(w, h))
        lens.setFloatUniform("refractionHeight", REFRACTION_HEIGHT_DP * density)
        lens.setFloatUniform("refractionAmount", -REFRACTION_AMOUNT_DP * density)
        lens.setFloatUniform("depthEffect", 1f)
        lens.setFloatUniform("chromaticAberration", 1f)
        return RenderEffect.createChainEffect(
            RenderEffect.createRuntimeShaderEffect(lens, "content"), frost
        )
    }

    private fun radius(w: Int, h: Int): Float = Math.min(corner, Math.min(w, h) / 2f)

    internal fun currentRadius(): Float = radius(width, height)

    @RequiresApi(Build.VERSION_CODES.Q)
    fun drawPage(canvas: Canvas): Boolean {
        val src = source
        val srcNode = src?.node
        if (src == null || srcNode == null || recordedX == Int.MIN_VALUE) return false
        val saved = canvas.save()
        canvas.translate(-recordedX.toFloat(), -recordedY.toFloat())
        src.ground()?.draw(canvas)
        canvas.drawRenderNode(srcNode)
        src.drawSnowInto(canvas)
        canvas.restoreToCount(saved)
        return true
    }

    private fun canBeLive(): Boolean =
        glassShown && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && node != null &&
            source?.node != null && !tintOnly

    private fun hasMoved(): Boolean {
        val src = source ?: return false
        getLocationInWindow(loc)
        src.getLocationInWindow(sourceLoc)
        return (loc[0] - sourceLoc[0] != recordedX) || (loc[1] - sourceLoc[1] != recordedY)
    }
}
