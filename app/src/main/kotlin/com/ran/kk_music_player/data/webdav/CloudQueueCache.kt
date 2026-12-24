package com.ran.kk_music_player.data.webdav

object CloudQueueCache {
    private data class Entry(val serverBaseUrl: String, val folderPath: String, val files: List<CloudFile>)

    @Volatile
    private var entry: Entry? = null

    fun update(serverBaseUrl: String, folderPath: String, files: List<CloudFile>) {
        val audio = files.filter { !it.isDirectory && it.isAudioFile() }.map { it.copy() }
        entry = if (audio.isEmpty()) null else Entry(serverBaseUrl, folderPath, audio)
    }

    fun get(serverBaseUrl: String, folderPath: String): List<CloudFile>? {
        val current = entry ?: return null
        if (current.serverBaseUrl != serverBaseUrl || current.folderPath != folderPath) return null
        return current.files.map { it.copy() }
    }

    fun clear() {
        entry = null
    }
}
