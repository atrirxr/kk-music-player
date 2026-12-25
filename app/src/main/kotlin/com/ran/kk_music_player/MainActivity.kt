package com.ran.kk_music_player

import android.Manifest
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.resource.bitmap.CenterCrop
import com.bumptech.glide.load.resource.bitmap.RoundedCorners
import com.ran.kk_music_player.data.cover.CoverCache
import com.ran.kk_music_player.databinding.ActivityMainBinding
import com.ran.kk_music_player.playback.MediaItemFactory
import com.ran.kk_music_player.playback.PlayerUiState
import com.ran.kk_music_player.playback.PlayerViewModel
import com.ran.kk_music_player.ui.cloud.CloudFragment
import com.ran.kk_music_player.ui.glass.LiquidNavBar
import com.ran.kk_music_player.ui.glass.MotionTokens
import com.ran.kk_music_player.ui.glass.NavFold
import com.ran.kk_music_player.ui.glass.NavLens
import com.ran.kk_music_player.ui.music.MusicFragment
import com.ran.kk_music_player.ui.settings.SettingsFragment
import java.io.File

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val playerViewModel: PlayerViewModel by viewModels()

    private var musicFragment: Fragment? = null
    private var cloudFragment: Fragment? = null
    private var settingsFragment: Fragment? = null
    private var currentFragment: Fragment? = null
    private var navPillDrawable: Drawable? = null
    private lateinit var navFold: NavFold
    private val navScrollListeners = mutableMapOf<RecyclerView, RecyclerView.OnScrollListener>()
    private val navScrollRoots = mutableMapOf<Fragment, ViewGroup>()
    private var swipeStartX = 0f
    private var swipeStartY = 0f
    private var swipeDownOnBar = false
    private var swipeHandled = false
    private var expandTapConsumed = false
    private val swipeSlop by lazy { Math.round(24f * resources.displayMetrics.density) }

    private var navCoverKey: String? = null

    private var notificationPermissionRequested = false
    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyStatusBarPreference()

        LiquidNavBar.applyMainBar(binding.navGlass, binding.navView)
        navFold = NavFold(binding.navGlass, binding.navView)
        navPillDrawable = binding.navView.itemBackground

        // 液态玻璃采样层：底栏与顶栏雾面都在 GlassSource 外部，采样内部滚动内容
        binding.navGlass.setSource(binding.glassSource)
        binding.topFrost.setSource(binding.glassSource)


        ViewCompat.setOnApplyWindowInsetsListener(binding.navView) { _, insets -> insets }
        val dp = resources.displayMetrics.density
        ViewCompat.setOnApplyWindowInsetsListener(binding.mainRoot) { _, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val navLp = binding.navGlass.layoutParams as ViewGroup.MarginLayoutParams
            navLp.bottomMargin = (12 * dp).toInt() + sysBars.bottom
            binding.navGlass.layoutParams = navLp

            val topLp = binding.topFrost.layoutParams
            topLp.height = sysBars.top + (68 * dp).toInt()
            binding.topFrost.layoutParams = topLp

            val titleLp = binding.topTitle.layoutParams as ViewGroup.MarginLayoutParams
            titleLp.topMargin = sysBars.top + (8 * dp).toInt()
            binding.topTitle.layoutParams = titleLp
            insets
        }
        binding.mainRoot.requestApplyInsets()

        setupFragments(savedInstanceState)
        supportFragmentManager.registerFragmentLifecycleCallbacks(navScrollCallbacks, false)
        for (f in listOfNotNull(musicFragment, cloudFragment, settingsFragment)) {
            (f.view as? ViewGroup)?.let { attachListScroll(it) }
        }

        binding.navView.setOnItemSelectedListener { item ->
            if (item.itemId == R.id.nav_cover) {
                openPlayerActivity()
                false
            } else {
                val target = fragmentFor(item.itemId)
                if (target != null && target != currentFragment) {
                    switchTab(item.itemId, target)
                }
                true
            }
        }
        binding.navView.post { prepareNavCoverIcon() }

        playerViewModel.uiState.observe(this) { state -> renderNavCover(state) }
    }

    private fun navCoverIconView(): ImageView? {
        val itemView = binding.navView.findViewById<ViewGroup>(R.id.nav_cover) ?: return null
        return itemView.findViewById(com.google.android.material.R.id.navigation_bar_item_icon_view)
    }

    private fun prepareNavCoverIcon() {
        val iconView = navCoverIconView() ?: return
        iconView.imageTintList = null
        iconView.colorFilter = null
        iconView.scaleType = ImageView.ScaleType.CENTER_CROP
        navCoverKey = null
        playerViewModel.uiState.value?.let { renderNavCover(it) }
    }

    /** 本地音乐权限流程结束后再请求通知权限，避免两个权限弹窗并发导致音频权限弹窗被系统关闭。 */
    fun requestNotificationPermissionIfNeeded() {
        if (notificationPermissionRequested) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        notificationPermissionRequested = true
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun fragmentFor(id: Int): Fragment? = when (id) {
        R.id.nav_music -> musicFragment
        R.id.nav_cloud -> cloudFragment
        R.id.nav_settings -> settingsFragment
        else -> null
    }

    private fun setupFragments(savedInstanceState: Bundle?) {
        val fm = supportFragmentManager
        if (savedInstanceState == null) {
            val music = MusicFragment()
            val cloud = CloudFragment()
            val settings = SettingsFragment()
            musicFragment = music
            cloudFragment = cloud
            settingsFragment = settings
            currentFragment = music
            fm.beginTransaction()
                .add(R.id.fragment_container, music, TAG_MUSIC)
                .add(R.id.fragment_container, cloud, TAG_CLOUD).hide(cloud)
                .add(R.id.fragment_container, settings, TAG_SETTINGS).hide(settings)
                .commit()
        } else {
            musicFragment = fm.findFragmentByTag(TAG_MUSIC)
            cloudFragment = fm.findFragmentByTag(TAG_CLOUD)
            settingsFragment = fm.findFragmentByTag(TAG_SETTINGS)
            currentFragment = listOfNotNull(musicFragment, cloudFragment, settingsFragment)
                .firstOrNull { !it.isHidden }
                ?: musicFragment ?: settingsFragment ?: cloudFragment
            when (currentFragment) {
                cloudFragment -> {
                    binding.navView.selectedItemId = R.id.nav_cloud
                    binding.topTitle.setText(R.string.cloud_nav_title)
                }
                settingsFragment -> {
                    binding.navView.selectedItemId = R.id.nav_settings
                    binding.topTitle.setText(R.string.settings_title)
                }
                else -> {
                    binding.navView.selectedItemId = R.id.nav_music
                    binding.topTitle.setText(R.string.local_music_title)
                }
            }
        }
    }

    private fun switchTab(itemId: Int, target: Fragment) {
        val fromView = binding.navView.findViewById<View>(binding.navView.selectedItemId)
        val toView = binding.navView.findViewById<View>(itemId)

        val swap = Runnable {
            if (isFinishing || isDestroyed) return@Runnable
            when (itemId) {
                R.id.nav_music -> binding.topTitle.setText(R.string.local_music_title)
                R.id.nav_cloud -> binding.topTitle.setText(R.string.cloud_nav_title)
                R.id.nav_settings -> binding.topTitle.setText(R.string.settings_title)
            }
            val current = currentFragment
            if (current == target) return@Runnable
            supportFragmentManager.beginTransaction()
                .apply {
                    if (current != null) hide(current)
                    show(target)
                    commit()
                }
            currentFragment = target
            navFold.showSlide()
            target.view?.let { MotionTokens.frostIn(it) }
        }

        if (NavLens.supported(this) && toView != null && fromView != null && toView.width > 0) {
            // 置空（而非 ColorDrawable）让 GlassView 在透镜滑行期间隐藏静止的选中玻璃胶囊
            binding.navView.itemBackground = null
            val fromX = NavLens.centreInBar(fromView, binding.navGlass)
            val toX = NavLens.centreInBar(toView, binding.navGlass)
            NavLens.jiggle(binding.navGlass, if (toX >= fromX) 1 else -1)
            binding.navLens.play(binding.navGlass, fromX, toView) {
                binding.navGlass.post {
                    if (isFinishing || isDestroyed) return@post
                    binding.navView.itemBackground = navPillDrawable
                    binding.navGlass.invalidate()
                    swap.run()
                }
            }
        } else {
            swap.run()
        }
    }

    override fun onResume() {
        super.onResume()
        applyStatusBarPreference()
        binding.homeEffect.setHome(true)
        binding.homeEffect.setPaused(false)
        navFold.onResume()
        navCoverKey = null // 重新检查云端封面是否已在后台缓存完成
        playerViewModel.uiState.value?.let { renderNavCover(it) }
    }

    /** 按设置隐藏或恢复顶部状态栏；隐藏时支持顶部下滑临时呼出。 */
    fun applyStatusBarPreference() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (com.ran.kk_music_player.ui.glass.NavPrefs.statusBarHidden(this)) {
            controller.hide(WindowInsetsCompat.Type.statusBars())
        } else {
            controller.show(WindowInsetsCompat.Type.statusBars())
        }
        binding.root.post { ViewCompat.requestApplyInsets(binding.root) }
    }

    override fun onPause() {
        navFold.onPause()
        binding.homeEffect.setPaused(true)
        super.onPause()
    }

    override fun onDestroy() {
        supportFragmentManager.unregisterFragmentLifecycleCallbacks(navScrollCallbacks)
        navScrollListeners.clear()
        if (::navFold.isInitialized) navFold.onDestroy()
        super.onDestroy()
    }

    private val navScrollCallbacks = object : FragmentManager.FragmentLifecycleCallbacks() {
        override fun onFragmentViewCreated(fm: FragmentManager, f: Fragment, v: View, savedInstanceState: Bundle?) {
            super.onFragmentViewCreated(fm, f, v, savedInstanceState)
            if (f !is com.ran.kk_music_player.ui.music.MusicFragment &&
                f !is com.ran.kk_music_player.ui.cloud.CloudFragment
            ) return
            (v as? ViewGroup)?.let {
                navScrollRoots[f] = it
                attachListScroll(it)
            }
        }

        override fun onFragmentViewDestroyed(fm: FragmentManager, f: Fragment) {
            navScrollRoots.remove(f)?.let { detachListScroll(it) }
            super.onFragmentViewDestroyed(fm, f)
        }
    }

    private fun attachListScroll(root: ViewGroup) {
        val stack = ArrayDeque<View>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val v = stack.removeLast()
            if (v is RecyclerView) {
                if (navScrollListeners.containsKey(v)) {
                    continue
                }
                val listener = object : RecyclerView.OnScrollListener() {
                    override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                        super.onScrollStateChanged(recyclerView, newState)
                        if (!::navFold.isInitialized) return
                        if (newState == RecyclerView.SCROLL_STATE_IDLE) navFold.onScrollEnd()
                    }

                    override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                        super.onScrolled(recyclerView, dx, dy)
                        if (!::navFold.isInitialized) return
                        val lm = recyclerView.layoutManager
                        if (lm != null && !lm.canScrollVertically()) return
                        val atTop = !recyclerView.canScrollVertically(-1)
                        navFold.onScroll(dy, atTop)
                    }
                }
                navScrollListeners[v] = listener
                v.addOnScrollListener(listener)
            } else if (v is ViewGroup) {
                for (i in 0 until v.childCount) stack.add(v.getChildAt(i))
            }
        }
    }

    private fun detachListScroll(root: ViewGroup) {
        val stack = ArrayDeque<View>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val v = stack.removeLast()
            if (v is RecyclerView) {
                navScrollListeners.remove(v)?.let { v.removeOnScrollListener(it) }
            } else if (v is ViewGroup) {
                for (i in 0 until v.childCount) stack.add(v.getChildAt(i))
            }
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (expandTapConsumed) {
            if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
                expandTapConsumed = false
            }
            return true
        }
        if (::navFold.isInitialized) {
            if (ev.actionMasked == MotionEvent.ACTION_DOWN &&
                navFold.isCollapsed() && !navFold.isSlideHidden() &&
                navFold.containsFullBarPoint(ev.rawX, ev.rawY)
            ) {
                navFold.poke()
                navFold.showSlide()
                expandTapConsumed = true
                return true
            }
            navFold.poke()
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    swipeStartX = ev.rawX
                    swipeStartY = ev.rawY
                    swipeDownOnBar = navFold.containsRawPoint(ev.rawX, ev.rawY)
                    swipeHandled = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!swipeHandled) {
                        val dx = ev.rawX - swipeStartX
                        val dy = ev.rawY - swipeStartY
                        if (kotlin.math.abs(dy) > swipeSlop && kotlin.math.abs(dy) > kotlin.math.abs(dx) * 1.2f) {
                            val gestureAction: (() -> Unit)? = when {
                                swipeDownOnBar && dy > 0f -> { { navFold.onDownSwipe() } }
                                swipeDownOnBar -> { { navFold.beginGestureShow() } }
                                else -> null
                            }
                            if (gestureAction != null) {
                                gestureAction.invoke()
                                swipeHandled = true
                                val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                                super.dispatchTouchEvent(cancel)
                                cancel.recycle()
                            }
                        }
                    }
                    if (swipeHandled) return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    navFold.endGestureHold()
                    if (swipeHandled) {
                        swipeHandled = false
                        return true
                    }
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (::navFold.isInitialized) navFold.poke()
        return super.dispatchKeyEvent(event)
    }

    private fun renderNavCover(state: PlayerUiState) {
        val iconView = navCoverIconView() ?: return
        val hasSong = state.hasSong && state.mediaUrl != null
        val coverKey = if (hasSong) {
            "${state.mediaUrl}|${state.artUri}|${cloudCoverFile(state)?.lastModified() ?: 0L}"
        } else {
            "placeholder"
        }
        if (coverKey == navCoverKey) return
        navCoverKey = coverKey
        loadNavCover(state, iconView, hasSong)
    }

    private fun cloudCoverFile(state: PlayerUiState): File? {
        val url = state.mediaUrl ?: return null
        if (!state.isCloud) return null
        val file = CoverCache.coverFile(this, url)
        return if (file.exists()) file else null
    }

    private fun placeholderNoteDrawable(): Drawable? =
        ContextCompat.getDrawable(this, R.drawable.ic_music_note_24)?.mutate()?.apply {
            setTint(ContextCompat.getColor(this@MainActivity, R.color.glass_on_surface_secondary))
        }

    private fun loadNavCover(state: PlayerUiState, iconView: ImageView, hasSong: Boolean) {
        val source: Any? = if (!hasSong) {
            null
        } else if (state.isCloud) {
            cloudCoverFile(state) ?: state.artUri
        } else if (state.albumId > 0L) {
            MediaItemFactory.albumArtUri(state.albumId)
        } else {
            state.artUri
        }

        if (::navFold.isInitialized) navFold.setCover(source)
        iconView.imageTintList = null
        iconView.colorFilter = null

        if (source == null) {
            iconView.imageTintList = ColorStateList.valueOf(
                ContextCompat.getColor(this, R.color.glass_on_surface_secondary)
            )
            iconView.setImageResource(R.drawable.ic_music_note_24)
            return
        }
        val dp = resources.displayMetrics.density
        val radiusPx = (7 * dp).toInt()
        Glide.with(this)
            .load(source)
            .transform(CenterCrop(), RoundedCorners(radiusPx))
            .placeholder(placeholderNoteDrawable())
            .error(placeholderNoteDrawable())
            .into(iconView)
    }

    private fun openPlayerActivity() {
        if (playerViewModel.uiState.value?.hasSong != true) {
            Toast.makeText(this, "暂无播放歌曲", Toast.LENGTH_SHORT).show()
            return
        }
        val intent = Intent(this, PlayerActivity::class.java).apply {
            putExtra("open_only", true)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
        }
        startActivity(intent)
        overridePendingTransition(0, 0)
    }

    companion object {
        private const val TAG_MUSIC = "music"
        private const val TAG_CLOUD = "cloud"
        private const val TAG_SETTINGS = "settings"
    }
}
