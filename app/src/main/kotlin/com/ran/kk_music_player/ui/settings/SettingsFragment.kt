package com.ran.kk_music_player.ui.settings

import android.content.Context
import android.media.AudioManager
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import com.ran.kk_music_player.R
import com.ran.kk_music_player.databinding.FragmentSettingsBinding
import com.ran.kk_music_player.ui.glass.Glass
import com.ran.kk_music_player.ui.glass.HomeEffectView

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
        setupLiquidGlassSwitch()
        setupSnowEffectSwitch()
        binding.aboutSection.setOnClickListener { showAboutDialog() }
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
            append("商籁歌词移植自 Folia（AGPL-3.0）\n")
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

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
