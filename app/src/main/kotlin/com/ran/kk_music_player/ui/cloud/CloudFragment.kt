package com.ran.kk_music_player.ui.cloud

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.ran.kk_music_player.PlayerActivity
import com.ran.kk_music_player.data.cover.CloudCoverRepository
import com.ran.kk_music_player.data.cover.CoverCache
import com.ran.kk_music_player.data.webdav.CloudFile
import com.ran.kk_music_player.data.webdav.CloudQueueCache
import com.ran.kk_music_player.data.webdav.CredentialStore
import com.ran.kk_music_player.data.webdav.WebDavClient
import com.ran.kk_music_player.data.webdav.WebDavSession
import com.ran.kk_music_player.databinding.FragmentCloudBinding
import com.ran.kk_music_player.playback.PlayerViewModel
import com.ran.kk_music_player.ui.adapter.CloudSongAdapter
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class CloudFragment : Fragment(), CloudSongAdapter.OnItemClickListener {

    private var _binding: FragmentCloudBinding? = null
    private val binding get() = _binding!!

    private var webDavClient: WebDavClient? = null
    private var credentialStore: CredentialStore? = null
    private var coverRepository: CloudCoverRepository? = null

    private lateinit var adapter: CloudSongAdapter
    private val playerViewModel: PlayerViewModel by lazy {
        ViewModelProvider(requireActivity())[PlayerViewModel::class.java]
    }
    private var currentFiles: MutableList<CloudFile> = mutableListOf()
    private var currentPath = "/"
    private var browserShown = false

    private val fileMetadata = ConcurrentHashMap<String, Array<String>>()
    @Volatile private var sortGeneration = 0

    private var loadJob: Job? = null
    private var preloadSortJob: Job? = null

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentCloudBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        com.ran.kk_music_player.ui.theme.ThemeColor.applyToViewTree(view)
        credentialStore = CredentialStore(requireContext())
        coverRepository = CloudCoverRepository(requireContext())

        adapter = CloudSongAdapter(currentFiles, this)
        binding.recyclerViewCloud.layoutManager = LinearLayoutManager(requireContext())
        binding.recyclerViewCloud.adapter = adapter

        playerViewModel.uiState.observe(viewLifecycleOwner) { state ->
            adapter.setNowPlayingMedia(if (state.hasSong) state.mediaUrl else null)
        }

        ViewCompat.setOnApplyWindowInsetsListener(view) { _, insets ->
            val top = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            val dp = resources.displayMetrics.density
            _binding?.let { b ->
                b.loginPanel.setPadding(0, top, 0, 0)
                b.browserPanel.setPadding(0, top + (68 * dp).toInt(), 0, 0)
            }
            insets
        }

        setupClickListeners()
        if (browserShown && webDavClient != null) {
            showBrowser()
            binding.tvCurrentPath.text = currentPath
            applyMetadataToFiles(currentFiles)
            adapter.updateFiles(currentFiles)
            bUpdateEmpty()
        } else {
            loadSavedCredentials()
        }
    }

    override fun onResume() {
        super.onResume()
        _binding?.let { com.ran.kk_music_player.ui.theme.ThemeColor.applyToViewTree(it.root) }
    }

    private fun loadSavedCredentials() {
        val store = credentialStore ?: return
        val saved = store.load()
        val b = _binding ?: return
        b.cbTrustSelfSigned.isChecked = saved.trustSelfSigned
        if (saved.url.isNotEmpty()) {
            b.etServerUrl.setText(saved.url)
            b.etUsername.setText(saved.username)
            b.etPassword.setText(saved.password)
            connect(saved.url, saved.username, saved.password, saved.trustSelfSigned)
        }
    }

    private fun getConnectionError(httpCode: Int): String = when (httpCode) {
        401 -> "认证失败，请检查用户名和密码（使用 Alist 登录账号）"
        403 -> "服务器拒绝访问，请检查路径权限"
        404 -> "WebDAV 地址不正确，注意 Alist 需要使用 /dav 路径"
        500 -> "服务器内部错误，请检查 Alist 服务状态"
        else -> "连接失败 (HTTP $httpCode)，请检查地址"
    }

    private fun setupClickListeners() {
        binding.btnConnect.setOnClickListener {
            val b = _binding ?: return@setOnClickListener
            val url = b.etServerUrl.text?.toString()?.trim().orEmpty()
            val user = b.etUsername.text?.toString()?.trim().orEmpty()
            val pass = b.etPassword.text?.toString().orEmpty()
            if (url.isEmpty()) {
                showLoginError("请输入服务器地址")
                return@setOnClickListener
            }
            connect(url, user, pass, b.cbTrustSelfSigned.isChecked)
        }
        binding.btnDisconnect.setOnClickListener { disconnect() }
        binding.btnBack.setOnClickListener { navigateUp() }
    }

    private fun connect(url: String, user: String, pass: String, trustSelfSigned: Boolean) {
        showLoading(true)
        showLoginError(null)
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val client = WebDavClient(url, user, pass, trustSelfSigned)
                val httpCode = client.testConnection()
                if (_binding == null) return@launch
                if (httpCode == 207) {
                    webDavClient = WebDavSession.onLoggedIn(url, user, pass, trustSelfSigned)
                    credentialStore?.save(
                        CredentialStore.SavedCredentials(url, user, pass, trustSelfSigned)
                    )
                    showBrowser()
                    loadFileList("/")
                } else {
                    showLoading(false)
                    showLoginError(getConnectionError(httpCode))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (_binding == null) return@launch
                showLoading(false)
                showLoginError("无法连接到服务器:\n${e.localizedMessage.orEmpty()}")
            }
        }
    }

    private fun disconnect() {
        preloadSortJob?.cancel()
        loadJob?.cancel()
        CoverCache.clear()
        fileMetadata.clear()
        context?.let { clearLocalMetadataCache(it.cacheDir) }
        webDavClient = null
        credentialStore?.clear()
        WebDavSession.clear()
        currentPath = "/"
        currentFiles = mutableListOf()
        adapter.updateFiles(currentFiles)
        showLogin()
    }

    private fun showLogin() {
        browserShown = false
        _binding?.let { b ->
            b.loginPanel.visibility = View.VISIBLE
            b.browserPanel.visibility = View.GONE
            b.loadingOverlay.visibility = View.GONE
        }
    }

    private fun showBrowser() {
        browserShown = true
        _binding?.let { b ->
            b.loginPanel.visibility = View.GONE
            b.browserPanel.visibility = View.VISIBLE
            b.loadingOverlay.visibility = View.GONE
        }
    }

    private fun showLoading(show: Boolean) {
        _binding?.loadingOverlay?.visibility = if (show) View.VISIBLE else View.GONE
    }

    private fun showLoginError(msg: String?) {
        _binding?.let { b ->
            if (msg != null) {
                b.tvLoginError.text = msg
                b.tvLoginError.visibility = View.VISIBLE
            } else {
                b.tvLoginError.visibility = View.GONE
            }
        }
    }

    private fun loadFileList(path: String) {
        val client = webDavClient ?: return
        val b = _binding ?: return

        preloadSortJob?.cancel()
        loadJob?.cancel()
        fileMetadata.clear()
        sortGeneration++
        val gen = sortGeneration

        showLoading(true)
        b.tvEmpty.visibility = View.GONE

        loadJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val merged = withContext(Dispatchers.IO) {
                    val files = client.listFiles(path)
                    val dirs = files
                        .filter { it.isDirectory && !client.isSamePath(path, it.href) }
                        .sortedBy { it.name.lowercase(Locale.ROOT) }
                    val musicFiles = files
                        .filter { !it.isDirectory && it.isAudioFile() }
                        .sortedBy { it.name.lowercase(Locale.ROOT) }

                    buildList {
                        if (path != "/") {
                            add(CloudFile(name = "..", href = getParentPath(path), isDirectory = true))
                        }
                        addAll(dirs)
                        addAll(musicFiles)
                    }
                }
                if (_binding == null || gen != sortGeneration) return@launch

                currentPath = path
                currentFiles = merged.toMutableList()
                adapter.updateFiles(currentFiles)
                b.tvCurrentPath.text = path
                bUpdateEmpty()
                showLoading(false)

                val cacheDir = requireContext().cacheDir
                withContext(Dispatchers.IO) { loadMetadataCache(path, cacheDir) }
                if (gen != sortGeneration || _binding == null) return@launch
                applyMetadataToFiles(currentFiles)
                if (fileMetadata.isNotEmpty()) {
                    currentFiles = sortFiles(currentFiles).toMutableList()
                    adapter.updateFiles(currentFiles)
                }
                publishQueueSnapshot(client, path, currentFiles)
                startPreloadAndSort(gen, path, cacheDir)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (_binding == null || gen != sortGeneration) return@launch
                showLoading(false)
                Toast.makeText(activity, "加载失败: ${e.localizedMessage.orEmpty()}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun startPreloadAndSort(gen: Int, path: String, cacheDir: File) {
        val client = webDavClient ?: return
        val repo = coverRepository ?: return
        val appContext = requireContext().applicationContext

        preloadSortJob = viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            val snapshot = currentFiles.toList()

            // 阶段 1：缓存封面并提取已下载文件的元数据
            for (f in snapshot) {
                ensureActive()
                if (gen != sortGeneration) return@launch
                if (f.isDirectory) continue
                val directUrl = f.directUrl ?: continue
                val urlHash = directUrl.hashCode().toString()
                val cachedCover = CoverCache.coverFile(appContext, directUrl)
                if (cachedCover.exists() && fileMetadata.containsKey(urlHash)) continue

                val result = runCatching {
                    repo.extractHeaderAndCacheCover(client, f.href, directUrl, 2 * 1024 * 1024)
                }.getOrNull()
                if (result != null) {
                    fileMetadata[urlHash] = arrayOf(result.artist, result.album, result.title)
                    applyMetadataToFile(f)
                    withContext(Dispatchers.Main.immediate) {
                        if (gen == sortGeneration && _binding != null) {
                            val idx = currentFiles.indexOfFirst { it.href == f.href }
                            if (idx >= 0) adapter.notifyItemChanged(idx)
                        }
                    }
                }
            }

            // 阶段 2：补齐缺失元数据（例如封面此前已缓存但元数据未知）
            for (f in snapshot) {
                ensureActive()
                if (gen != sortGeneration) return@launch
                if (f.isDirectory) continue
                val directUrl = f.directUrl ?: continue
                val hash = directUrl.hashCode().toString()
                if (fileMetadata.containsKey(hash)) continue

                val result = runCatching {
                    repo.extractHeaderAndCacheCover(client, f.href, directUrl, 256 * 1024)
                }.getOrNull()
                if (result != null) {
                    fileMetadata[hash] = arrayOf(result.artist, result.album, result.title)
                    applyMetadataToFile(f)
                }
            }

            if (gen != sortGeneration) return@launch
            val sorted = sortFiles(currentFiles.toList())
            publishQueueSnapshot(client, path, sorted)
            withContext(Dispatchers.IO) { saveMetadataCache(path, cacheDir) }
            withContext(Dispatchers.Main.immediate) {
                if (gen != sortGeneration || _binding == null) return@withContext
                currentFiles = sorted.toMutableList()
                adapter.updateFiles(currentFiles)
                bUpdateEmpty()
            }
        }
    }

    private fun sortFiles(files: List<CloudFile>): List<CloudFile> {
        return files.sortedWith { a, b ->
            if (a.name == "..") -1
            else if (b.name == "..") 1
            else if (a.isDirectory && !b.isDirectory) -1
            else if (!a.isDirectory && b.isDirectory) 1
            else if (a.isDirectory) a.name.compareTo(b.name, ignoreCase = true)
            else compareMusicByMetadata(a, b)
        }
    }

    private fun compareMusicByMetadata(a: CloudFile, b: CloudFile): Int {
        val metaA = a.directUrl?.let { fileMetadata[it.hashCode().toString()] }
        val metaB = b.directUrl?.let { fileMetadata[it.hashCode().toString()] }
        val artistA = metaA?.getOrNull(0).orEmpty().ifEmpty { a.artist }
        val artistB = metaB?.getOrNull(0).orEmpty().ifEmpty { b.artist }

        var cmp = when {
            artistA.isEmpty() && artistB.isNotEmpty() -> 1
            artistA.isNotEmpty() && artistB.isEmpty() -> -1
            else -> artistA.compareTo(artistB, ignoreCase = true)
        }
        if (cmp != 0) return cmp

        val albumA = metaA?.getOrNull(1).orEmpty()
        val albumB = metaB?.getOrNull(1).orEmpty()
        cmp = when {
            albumA.isEmpty() && albumB.isNotEmpty() -> 1
            albumA.isNotEmpty() && albumB.isEmpty() -> -1
            else -> albumA.compareTo(albumB, ignoreCase = true)
        }
        if (cmp != 0) return cmp
        return a.name.compareTo(b.name, ignoreCase = true)
    }

    // ---- 元数据本地缓存（Tab 分隔行格式：urlHash\tartist\talbum） ----

    private fun getMetaCacheFile(path: String, cacheDir: File): File {
        val hash = "cloud_meta_$path".hashCode().toString()
        return File(cacheDir, "cloud_meta/$hash.txt")
    }

    private fun loadMetadataCache(path: String, cacheDir: File) {
        val file = getMetaCacheFile(path, cacheDir)
        if (!file.exists()) return
        try {
            file.forEachLine(Charsets.UTF_8) { line ->
                val parts = line.split("\t", limit = 4)
                if (parts.size >= 3) {
                    fileMetadata[parts[0]] = arrayOf(parts[1], parts[2], parts.getOrElse(3) { "" })
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun saveMetadataCache(path: String, cacheDir: File) {
        if (fileMetadata.isEmpty()) return
        val file = getMetaCacheFile(path, cacheDir)
        try {
            file.parentFile?.mkdirs()
            file.bufferedWriter(Charsets.UTF_8).use { writer ->
                for ((key, value) in fileMetadata) {
                    fun clean(index: Int) = value.getOrElse(index) { "" }.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')
                    writer.write("$key\t${clean(0)}\t${clean(1)}\t${clean(2)}\n")
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun clearLocalMetadataCache(cacheDir: File) {
        val dir = File(cacheDir, "cloud_meta")
        dir.listFiles()?.forEach { it.delete() }
    }

    private fun applyMetadataToFile(file: CloudFile) {
        val directUrl = file.directUrl ?: return
        val meta = fileMetadata[directUrl.hashCode().toString()] ?: return
        file.artist = meta.getOrElse(0) { "" }
        file.album = meta.getOrElse(1) { "" }
        file.titleTag = meta.getOrElse(2) { "" }
    }

    private fun applyMetadataToFiles(files: List<CloudFile>) {
        files.forEach(::applyMetadataToFile)
    }

    private fun publishQueueSnapshot(client: WebDavClient, path: String, files: List<CloudFile>) {
        CloudQueueCache.update(client.baseUrl, path, files)
    }

    private fun bUpdateEmpty() {
        val b = _binding ?: return
        b.tvEmpty.visibility = if (currentFiles.none { it.name != ".." }) View.VISIBLE else View.GONE
    }

    private fun getParentPath(path: String): String {
        if (path == "/") return "/"
        val trimmed = path.trimEnd('/')
        val lastSlash = trimmed.lastIndexOf('/')
        return if (lastSlash <= 0) "/" else trimmed.substring(0, lastSlash)
    }

    private fun navigateUp() {
        if (currentFiles.isEmpty() || currentPath == "/") return
        loadFileList(getParentPath(currentPath))
    }

    override fun onFileClick(position: Int) {
        val file = currentFiles.getOrNull(position) ?: return
        if (file.directUrl == null) return
        val context = context ?: return
        // 只传目录与当前文件 URL，由播放层组装队列，避免 Intent 传输超大列表
        val intent = Intent(context, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_SOURCE_TYPE, PlayerActivity.SOURCE_WEBDAV)
            putExtra(PlayerActivity.EXTRA_FOLDER_PATH, currentPath)
            putExtra(PlayerActivity.EXTRA_START_URL, file.directUrl)
        }
        startActivity(intent)
    }

    override fun onFolderClick(position: Int) {
        val folder = currentFiles.getOrNull(position) ?: return
        if (folder.name == "..") {
            navigateUp()
        } else {
            val client = webDavClient ?: return
            val path = client.relativizePath(folder.href).let {
                if (it.endsWith("/")) it else "$it/"
            }
            loadFileList(path)
        }
    }

    override fun onDestroyView() {
        preloadSortJob?.cancel()
        loadJob?.cancel()
        _binding = null
        super.onDestroyView()
    }
}
