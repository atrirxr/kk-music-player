package com.ran.kk_music_player.ui.adapter

import android.graphics.drawable.Animatable
import android.view.View
import android.widget.ImageView
import com.ran.kk_music_player.R

/** 当前播放歌曲右侧的 Glass orb 标识：仅当前歌曲显示并运行动画。 */
internal fun bindNowPlayingIndicator(indicator: ImageView, active: Boolean) {
    if (active) {
        if (indicator.drawable == null) {
            indicator.setImageResource(R.drawable.avd_glass_orb)
        }
        if (indicator.visibility != View.VISIBLE) indicator.visibility = View.VISIBLE
        val animatable = indicator.drawable as? Animatable
        if (animatable != null && !animatable.isRunning) animatable.start()
    } else {
        (indicator.drawable as? Animatable)?.stop()
        if (indicator.visibility != View.GONE) indicator.visibility = View.GONE
    }
}
