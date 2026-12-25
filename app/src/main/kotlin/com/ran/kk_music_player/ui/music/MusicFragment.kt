package com.ran.kk_music_player.ui.music

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.ran.kk_music_player.PlayerActivity
import com.ran.kk_music_player.data.local.LocalMusicRepository
import com.ran.kk_music_player.data.model.Song
import com.ran.kk_music_player.databinding.FragmentMusicBinding
import com.ran.kk_music_player.playback.PlayerViewModel
import com.ran.kk_music_player.ui.adapter.SongAdapter
import kotlinx.coroutines.launch

class MusicFragment : Fragment(), SongAdapter.OnItemClickListener {

    private var _binding: FragmentMusicBinding? = null
    private val binding get() = _binding!!

    private var songList: List<Song> = emptyList()
    private lateinit var adapter: SongAdapter
    private val playerViewModel: PlayerViewModel by lazy {
        ViewModelProvider(requireActivity())[PlayerViewModel::class.java]
    }

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
            if (isGranted) loadSongs()
            else Toast.makeText(activity, "需要读取音频文件的权限", Toast.LENGTH_SHORT).show()
            (activity as? com.ran.kk_music_player.MainActivity)?.requestNotificationPermissionIfNeeded()
        }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentMusicBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        adapter = SongAdapter(emptyList(), this)
        binding.recyclerViewSongs.layoutManager = LinearLayoutManager(requireContext())
        binding.recyclerViewSongs.adapter = adapter

        playerViewModel.uiState.observe(viewLifecycleOwner) { state ->
            adapter.setNowPlayingMedia(if (state.hasSong) state.mediaUrl else null)
        }

        val dp = resources.displayMetrics.density
        ViewCompat.setOnApplyWindowInsetsListener(view) { v, insets ->
            val top = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            _binding?.let { b ->
                b.recyclerViewSongs.updatePadding(top = top + (68 * dp).toInt())
            }
            insets
        }
        checkPermissionAndLoadSongs()
        com.ran.kk_music_player.ui.theme.ThemeColor.applyToViewTree(view)
    }

    override fun onResume() {
        super.onResume()
        _binding?.let { com.ran.kk_music_player.ui.theme.ThemeColor.applyToViewTree(it.root) }
    }

    private fun checkPermissionAndLoadSongs() {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

        if (ContextCompat.checkSelfPermission(requireContext(), permission) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            loadSongs()
            (activity as? com.ran.kk_music_player.MainActivity)?.requestNotificationPermissionIfNeeded()
        } else {
            permissionLauncher.launch(permission)
        }
    }

    private fun loadSongs() {
        _binding?.loadingIndicator?.visibility = View.VISIBLE
        viewLifecycleOwner.lifecycleScope.launch {
            val songs = LocalMusicRepository.getInstance(requireContext()).loadSongs(forceRefresh = true)
            _binding?.let { b ->
                songList = songs
                adapter.updateSongs(songs)
                b.loadingIndicator.visibility = View.GONE
            }
        }
    }

    override fun onItemClick(position: Int) {
        val song = songList.getOrNull(position) ?: return
        val context = context ?: return
        val intent = Intent(context, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_SOURCE_TYPE, PlayerActivity.SOURCE_LOCAL)
            putExtra(PlayerActivity.EXTRA_START_SONG_ID, song.id)
            putExtra(PlayerActivity.EXTRA_START_INDEX, position)
        }
        startActivity(intent)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
