package com.ran.kk_music_player.ui.settings

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.ran.kk_music_player.R
import com.ran.kk_music_player.data.lyrics.LyricEffect
import com.ran.kk_music_player.data.lyrics.LyricEffectPrefs
import com.ran.kk_music_player.data.lyrics.LyricPrefs
import com.ran.kk_music_player.databinding.FragmentSettingsBinding
import com.ran.kk_music_player.playback.MusicService
import com.ran.kk_music_player.playback.PlaybackPrefs
import com.ran.kk_music_player.ui.glass.Glass
import com.ran.kk_music_player.ui.glass.HomeEffectView
import com.ran.kk_music_player.ui.glass.NavPrefs
import com.ran.kk_music_player.ui.theme.ThemeColor

class SettingsFragment : Fragment() {

    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!
    private var audioManager: AudioManager? = null
    private var suppressSwitchCallback = false

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        audioManager = context?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        setupVolumeControl()
        setupLyricEffectSegment()
        setupLiquidGlassSwitch()
        setupSnowEffectSwitch()
        setupLyricFormatOrder()
        setupLyricCaptionFallbackSwitch()
        setupNavIdleControl()
        setupShuffleModeSwitch()
        setupShuffleButtonsVisibleSwitch()
        setupNotificationBarSwitch()
        setupStatusBarHiddenSwitch()
        setupThemeColorControl()
        ThemeColor.applyToViewTree(binding.root)
        binding.aboutSection.setOnClickListener { showAboutDialog() }
    }

    /** 歌词动效：商籁 / 绘光 二选一，写入偏好后歌词页在 onResume 时立即切换。 */
    private fun setupLyricEffectSegment() {
        val sonnet = binding.segEffectSonnet
        val lumiere = binding.segEffectLumiere

        fun render(effect: LyricEffect) {
            sonnet.isSelected = effect == LyricEffect.SONNET
            lumiere.isSelected = effect == LyricEffect.LUMIERE
        }

        render(LyricEffectPrefs.effect(requireContext()))
        sonnet.setOnClickListener {
            if (LyricEffectPrefs.effect(requireContext()) == LyricEffect.SONNET) return@setOnClickListener
            render(LyricEffect.SONNET)
            LyricEffectPrefs.setEffect(requireContext(), LyricEffect.SONNET)
        }
        lumiere.setOnClickListener {
            if (LyricEffectPrefs.effect(requireContext()) == LyricEffect.LUMIERE) return@setOnClickListener
            render(LyricEffect.LUMIERE)
            LyricEffectPrefs.setEffect(requireContext(), LyricEffect.LUMIERE)
        }
    }

    private fun setupLyricCaptionFallbackSwitch() {
        val switch = binding.switchLyricCaptionFallback
        suppressSwitchCallback = true
        switch.isChecked = LyricPrefs.captionFallbackOriginal(requireContext())
        suppressSwitchCallback = false
        switch.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchCallback) return@setOnCheckedChangeListener
            LyricPrefs.setCaptionFallbackOriginal(requireContext(), isChecked)
        }
    }

    private fun setupLyricFormatOrder() {
        updateLyricFormatOrderSubtitle()
        binding.lyricFormatOrderSection.setOnClickListener { showLyricFormatOrderDialog() }
    }

    private fun updateLyricFormatOrderSubtitle() {
        val ctx = context ?: return
        val first = LyricPrefs.formatOrder(ctx).firstOrNull() ?: "lrc"
        _binding?.tvLyricFormatOrderSubtitle?.text =
            getString(R.string.lyric_format_order_subtitle, ".$first")
    }

    private fun showLyricFormatOrderDialog() {
        val ctx = context ?: return
        val dp = resources.displayMetrics.density
        val order = LyricPrefs.formatOrder(ctx).toMutableList()
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * dp).toInt(), (8 * dp).toInt(), (20 * dp).toInt(), 0)
        }
        val hint = TextView(ctx).apply {
            text = getString(R.string.lyric_format_order_hint)
            textSize = 12f
            setTextColor(ContextCompat.getColor(ctx, R.color.glass_on_surface_secondary))
            setPadding(0, 0, 0, (8 * dp).toInt())
        }
        container.addView(hint)
        val rows = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        container.addView(rows)

        fun renderRows() {
            rows.removeAllViews()
            order.forEachIndexed { index, format ->
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
                }
                val label = TextView(ctx).apply {
                    text = ".$format"
                    textSize = 16f
                    setTextColor(ContextCompat.getColor(ctx, R.color.glass_on_surface))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                fun actionButton(text: String, description: String, enabled: Boolean, onClick: () -> Unit): TextView =
                    TextView(ctx).apply {
                        this.text = text
                        textSize = 20f
                        gravity = android.view.Gravity.CENTER
                        contentDescription = description
                        setTextColor(ContextCompat.getColor(ctx, R.color.glass_on_surface))
                        alpha = if (enabled) 1f else 0.25f
                        isEnabled = enabled
                        layoutParams = LinearLayout.LayoutParams((44 * dp).toInt(), (44 * dp).toInt())
                        setOnClickListener { if (isEnabled) onClick() }
                    }

                row.addView(label)
                row.addView(actionButton("↑", getString(R.string.lyric_format_order_move_up), index > 0) {
                    val item = order.removeAt(index)
                    order.add(index - 1, item)
                    LyricPrefs.setFormatOrder(ctx, order)
                    updateLyricFormatOrderSubtitle()
                    renderRows()
                })
                row.addView(actionButton("↓", getString(R.string.lyric_format_order_move_down), index < order.lastIndex) {
                    val item = order.removeAt(index)
                    order.add(index + 1, item)
                    LyricPrefs.setFormatOrder(ctx, order)
                    updateLyricFormatOrderSubtitle()
                    renderRows()
                })
                rows.addView(row)
            }
        }
        renderRows()

        AlertDialog.Builder(ctx)
            .setTitle(R.string.lyric_format_order_dialog_title)
            .setView(container)
            .setPositiveButton("确定", null)
            .show()
    }

    private fun setupNavIdleControl() {
        val seek = binding.seekBarNavIdle
        // 档位索引 0..7 对应：1, 3, 5, 10, 20, 30, 60 秒以及“不收缩”(0)。
        val steps = intArrayOf(1, 3, 5, 10, 20, 30, 60, NavPrefs.IDLE_NEVER)
        // min 默认为 0（API 26 才提供 min 属性），最大值为档位末位。
        seek.max = steps.lastIndex

        fun indexFor(seconds: Int): Int {
            if (seconds <= 0) return steps.lastIndex
            var bestIndex = 0
            var bestDist = Int.MAX_VALUE
            steps.forEachIndexed { idx, v ->
                val dist = kotlin.math.abs(v - seconds)
                if (dist < bestDist) {
                    bestDist = dist
                    bestIndex = idx
                }
            }
            return bestIndex
        }

        fun labelFor(seconds: Int): String =
            if (seconds <= 0) getString(R.string.nav_idle_never) else getString(R.string.nav_idle_value, seconds)

        val initialIndex = indexFor(NavPrefs.idleSeconds(requireContext()))
        seek.progress = initialIndex
        binding.tvNavIdleValue.text = labelFor(steps[initialIndex])

        seek.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                val index = progress.coerceIn(0, steps.lastIndex)
                _binding?.tvNavIdleValue?.text = labelFor(steps[index])
                if (fromUser) {
                    NavPrefs.setIdleSeconds(requireContext(), steps[index])
                }
            }

            override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) = Unit
        })
    }

    private fun setupSnowEffectSwitch() {
        val switch = binding.switchSnowEffect
        suppressSwitchCallback = true
        switch.isChecked = HomeEffectView.isEnabled(requireContext())
        suppressSwitchCallback = false
        switch.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchCallback) return@setOnCheckedChangeListener
            HomeEffectView.setEnabled(requireContext(), isChecked)
        }
    }

    private fun setupLiquidGlassSwitch() {
        val switch = binding.switchLiquidGlass
        suppressSwitchCallback = true
        switch.isChecked = Glass.isLiquidEnabled(requireContext())
        suppressSwitchCallback = false

        switch.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchCallback) return@setOnCheckedChangeListener
            Glass.setLiquidEnabled(requireContext(), isChecked)
            requireActivity().recreate()
        }
    }

    private fun setupVolumeControl() {
        val am = audioManager ?: return
        val maxVolume = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val currentVolume = am.getStreamVolume(AudioManager.STREAM_MUSIC)

        binding.volumeSeekBar.max = maxVolume
        binding.volumeSeekBar.progress = currentVolume
        binding.tvVolumePercent.text = getString(R.string.volume_ratio, currentVolume, maxVolume)

        binding.volumeSeekBar.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, progress, 0)
                }
                _binding?.tvVolumePercent?.text =
                    getString(R.string.volume_ratio, progress, maxVolume)
            }

            override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) = Unit
        })
    }

    private fun showAboutDialog() {
        val ctx = context ?: return
        val dp = resources.displayMetrics.density
        val logo = ImageView(ctx).apply {
            setImageResource(R.drawable.ic_kk_music_logo)
            contentDescription = getString(R.string.app_name)
            layoutParams = android.widget.LinearLayout.LayoutParams(
                (132 * dp).toInt(),
                (132 * dp).toInt()
            ).apply {
                gravity = android.view.Gravity.CENTER_HORIZONTAL
            }
        }
        val container = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER_HORIZONTAL
            setPadding(0, (28 * dp).toInt(), 0, (8 * dp).toInt())
            addView(logo)
        }
        val versionName = runCatching {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
        }.getOrNull().orEmpty()
        val credits = buildString {
            if (versionName.isNotEmpty()) append("版本 v$versionName\n\n")
            append("基于 shahadot786/android-music-player（Apache-2.0）二次开发\n")
            append("商籁与绘光歌词移植自 Folia（AGPL-3.0）\n")
            append("液态玻璃与雪花效果改编自 meetube（GPL-3.0）\n")
            append("折射着色器源自 Kyant backdrop（Apache-2.0）\n\n")
            append("完整署名与许可证见仓库 README、THIRD_PARTY_NOTICES.md 与 licenses/。")
        }
        AlertDialog.Builder(ctx)
            .setTitle("关于 kk-music-player")
            .setView(container)
            .setMessage(credits)
            .setPositiveButton("确定", null)
            .show()
    }

    /** 通知栏播放卡片：默认开启；关闭后立即隐藏系统通知卡片，播放与前台服务保持运行。 */
    private fun setupNotificationBarSwitch() {
        val switch = binding.switchNotificationBar
        suppressSwitchCallback = true
        switch.isChecked = PlaybackPrefs.loadNotificationBarEnabled(requireContext())
        suppressSwitchCallback = false
        switch.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchCallback) return@setOnCheckedChangeListener
            val ctx = context ?: return@setOnCheckedChangeListener
            PlaybackPrefs.setNotificationBarEnabled(ctx, isChecked)
            val intent = Intent(ctx, MusicService::class.java).apply {
                action = MusicService.ACTION_NOTIFICATION_SETTINGS_CHANGED
            }
            runCatching { ctx.startService(intent) }
        }
    }

    /** 隐藏顶部系统状态栏（时间/电量栏）：立即作用于主页，并持久化给播放页使用。 */
    private fun setupStatusBarHiddenSwitch() {
        val switch = binding.switchStatusBarHidden
        suppressSwitchCallback = true
        switch.isChecked = NavPrefs.statusBarHidden(requireContext())
        suppressSwitchCallback = false
        switch.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchCallback) return@setOnCheckedChangeListener
            val ctx = context ?: return@setOnCheckedChangeListener
            NavPrefs.setStatusBarHidden(ctx, isChecked)
            (activity as? com.ran.kk_music_player.MainActivity)?.applyStatusBarPreference()
        }
    }

    private fun setupShuffleButtonsVisibleSwitch() {
        val switch = binding.switchShuffleButtonsVisible
        suppressSwitchCallback = true
        switch.isChecked = PlaybackPrefs.loadShuffleButtonsVisible(requireContext())
        suppressSwitchCallback = false
        switch.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchCallback) return@setOnCheckedChangeListener
            PlaybackPrefs.setShuffleButtonsVisible(requireContext(), isChecked)
        }
    }

    /** 播放模式开关：关闭为顺序播放，开启为随机播放；立即同步到正在运行的播放器并持久化。 */
    private var shuffleControllerFuture: com.google.common.util.concurrent.ListenableFuture<androidx.media3.session.MediaController>? = null

    private fun setupShuffleModeSwitch() {
        val switch = binding.switchShuffleMode
        suppressSwitchCallback = true
        switch.isChecked = PlaybackPrefs.loadShuffle(requireContext())
        suppressSwitchCallback = false
        switch.setOnCheckedChangeListener { _, isChecked ->
            if (suppressSwitchCallback) return@setOnCheckedChangeListener
            val ctx = context ?: return@setOnCheckedChangeListener
            PlaybackPrefs.saveShuffle(ctx, isChecked)
            applyShuffleToRunningPlayer(ctx, isChecked)
        }
    }

    private fun applyShuffleToRunningPlayer(ctx: android.content.Context, enabled: Boolean) {
        shuffleControllerFuture?.cancel(true)
        val appCtx = ctx.applicationContext
        val token = androidx.media3.session.SessionToken(
            appCtx,
            android.content.ComponentName(appCtx, MusicService::class.java)
        )
        val future = androidx.media3.session.MediaController.Builder(appCtx, token).buildAsync()
        shuffleControllerFuture = future
        val mainExecutor = ContextCompat.getMainExecutor(appCtx)
        com.google.common.util.concurrent.Futures.addCallback(
            future,
            object : com.google.common.util.concurrent.FutureCallback<androidx.media3.session.MediaController> {
                override fun onSuccess(controller: androidx.media3.session.MediaController) {
                    try {
                        if (isAdded) {
                            controller.shuffleModeEnabled = enabled
                            if (enabled && controller.repeatMode == androidx.media3.common.Player.REPEAT_MODE_OFF) {
                                controller.repeatMode = androidx.media3.common.Player.REPEAT_MODE_ALL
                            }
                            PlaybackPrefs.saveShuffle(appCtx, controller.shuffleModeEnabled)
                            PlaybackPrefs.saveRepeatMode(appCtx, controller.repeatMode)
                        }
                    } finally {
                        controller.release()
                    }
                }

                override fun onFailure(t: Throwable) {
                    // 播放服务未运行或连接失败时偏好已落盘，下次启动播放队列时会读取该偏好。
                }
            },
            mainExecutor
        )
    }

    /** 主题色：16 色快捷色盘 + 自定义任意颜色。 */
    private fun setupThemeColorControl() {
        val container = binding.themeColorPaletteContainer
        container.removeAllViews()
        val dp = resources.displayMetrics.density

        repeat(4) { rowIndex ->
            val row = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            repeat(4) { colIndex ->
                val color = ThemeColor.PRESET_COLORS[rowIndex * 4 + colIndex]
                val cell = android.widget.FrameLayout(requireContext()).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    isClickable = true
                    isFocusable = true
                }
                val dot = View(requireContext()).apply {
                    val size = (30 * dp).toInt()
                    layoutParams = android.widget.FrameLayout.LayoutParams(size, size).apply {
                        topMargin = (7 * dp).toInt()
                        bottomMargin = (7 * dp).toInt()
                    }
                }
                cell.addView(dot)
                cell.tag = dot
                cell.setOnClickListener { applyThemeColor(color) }
                row.addView(cell)
            }
            container.addView(row)
        }

        binding.btnCustomThemeColor.setOnClickListener { showCustomThemeColorDialog() }
        binding.btnResetThemeColor.setOnClickListener { applyThemeColor(ThemeColor.DEFAULT_ACCENT) }
        refreshThemeColorPalette(ThemeColor.accent(requireContext()))
    }

    private fun refreshThemeColorPalette(selected: Int) {
        val container = _binding?.themeColorPaletteContainer ?: return
        val dp = resources.displayMetrics.density
        _binding?.themeColorPreviewDot?.background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(selected)
            setStroke((1 * dp).toInt(), 0x55FFFFFF)
        }

        for (r in 0 until container.childCount) {
            val row = container.getChildAt(r) as? LinearLayout ?: continue
            for (c in 0 until row.childCount) {
                val cell = row.getChildAt(c) as? android.widget.FrameLayout ?: continue
                val color = ThemeColor.PRESET_COLORS[r * 4 + c]
                val dot = cell.tag as? View ?: continue
                val isSelected = (color and 0x00FFFFFF) == (selected and 0x00FFFFFF)
                dot.background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(color)
                    if (isSelected) {
                        setStroke((2.5f * dp).toInt(), 0xFFFFFFFF.toInt())
                    } else {
                        setStroke((1 * dp).toInt(), 0x33FFFFFF)
                    }
                }
            }
        }
    }

    private fun applyThemeColor(color: Int) {
        val ctx = context ?: return
        ThemeColor.setAccent(ctx, color)
        ThemeColor.applyToViewTree(binding.root)
        refreshThemeColorPalette(ThemeColor.accent(ctx))
    }

    private fun showCustomThemeColorDialog() {
        val ctx = context ?: return
        val dp = resources.displayMetrics.density
        var current = ThemeColor.accent(ctx) and 0x00FFFFFF
        var updating = false

        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((24 * dp).toInt(), (16 * dp).toInt(), (24 * dp).toInt(), (8 * dp).toInt())
        }
        val preview = View(ctx)
        container.addView(preview, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (44 * dp).toInt()).apply {
            bottomMargin = (12 * dp).toInt()
        })

        val hexInput = android.widget.EditText(ctx).apply {
            setSingleLine(true)
            hint = "#RRGGBB"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            setTextColor(ContextCompat.getColor(ctx, R.color.glass_on_surface))
            setHintTextColor(ContextCompat.getColor(ctx, R.color.glass_on_surface_secondary))
        }
        container.addView(hexInput)

        val valueLabels = arrayOfNulls<TextView>(3)
        val sliders = arrayOfNulls<android.widget.SeekBar>(3)
        val channelNames = arrayOf("R", "G", "B")

        fun colorToHex(c: Int): String = String.format("#%06X", c and 0xFFFFFF)

        fun render(color: Int, syncHex: Boolean = true, syncSliders: Boolean = true) {
            current = color and 0xFFFFFF
            updating = true
            preview.background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 12 * dp
                setColor(current)
                setStroke((1 * dp).toInt(), 0x44FFFFFF)
            }
            val r = android.graphics.Color.red(current)
            val g = android.graphics.Color.green(current)
            val b = android.graphics.Color.blue(current)
            val channels = intArrayOf(r, g, b)
            for (i in 0..2) {
                valueLabels[i]?.text = channels[i].toString()
                if (syncSliders) sliders[i]?.progress = channels[i]
            }
            if (syncHex) hexInput.setText(colorToHex(current))
            updating = false
        }

        for (i in 0..2) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
            }
            val label = TextView(ctx).apply {
                text = channelNames[i]
                setTextColor(ContextCompat.getColor(ctx, R.color.glass_on_surface))
            }
            val seek = android.widget.SeekBar(ctx).apply { max = 255 }
            val valueLabel = TextView(ctx).apply {
                width = (34 * dp).toInt()
                gravity = android.view.Gravity.END
                setTextColor(ContextCompat.getColor(ctx, R.color.glass_on_surface_secondary))
                textSize = 13f
            }
            valueLabels[i] = valueLabel
            sliders[i] = seek
            seek.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                    if (updating) return
                    val r = sliders[0]?.progress ?: 0
                    val g = sliders[1]?.progress ?: 0
                    val b = sliders[2]?.progress ?: 0
                    render(android.graphics.Color.rgb(r, g, b), syncHex = true, syncSliders = false)
                }
                override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) = Unit
            })
            row.addView(label, LinearLayout.LayoutParams((28 * dp).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT))
            row.addView(seek, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(valueLabel)
            container.addView(row)
        }

        hexInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                if (updating) return
                val raw = s?.toString()?.trim()?.removePrefix("#").orEmpty()
                if (raw.length == 6 && raw.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) {
                    runCatching {
                        render(android.graphics.Color.parseColor("#$raw"), syncHex = false, syncSliders = true)
                    }
                }
            }
        })

        render(current)

        val dialog = AlertDialog.Builder(ctx)
            .setTitle(R.string.theme_color_title)
            .setView(container)
            .setPositiveButton("确定", null)
            .setNegativeButton("取消", null)
            .create()
        dialog.setOnShowListener {
            val accent = ThemeColor.accent(ctx)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.apply {
                setTextColor(accent)
                setOnClickListener {
                    applyThemeColor(current)
                    dialog.dismiss()
                }
            }
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(accent)
        }
        dialog.show()
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) {
            suppressSwitchCallback = true
            binding.switchNotificationBar.isChecked = PlaybackPrefs.loadNotificationBarEnabled(requireContext())
            binding.switchStatusBarHidden.isChecked = NavPrefs.statusBarHidden(requireContext())
            binding.switchShuffleMode.isChecked = PlaybackPrefs.loadShuffle(requireContext())
            binding.switchShuffleButtonsVisible.isChecked = PlaybackPrefs.loadShuffleButtonsVisible(requireContext())
            suppressSwitchCallback = false
            ThemeColor.applyToViewTree(binding.root)
            refreshThemeColorPalette(ThemeColor.accent(requireContext()))
        }
    }

    override fun onDestroyView() {
        shuffleControllerFuture?.cancel(true)
        shuffleControllerFuture = null
        super.onDestroyView()
        _binding = null
    }
}
